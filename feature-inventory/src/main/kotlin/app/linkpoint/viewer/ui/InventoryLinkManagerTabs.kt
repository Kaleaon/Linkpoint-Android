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
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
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
import app.linkpoint.viewer.host.ViewerResourceBridge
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
import app.linkpoint.viewer.ui.components.calibrateThemedButtonColors
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.viewer.ui.components.themedEnabledState
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun ColumnScope.LinkManagerReplaceTab(
    columnCount: Int,
    inv: InventoryState,
    source: LinkManagerSource?,
    replacementItem: InventoryItem?,
    deleteLinksOnly: Boolean,
    linkMatches: List<LinkMatch>,
    replaceSelectionDefaultAll: Boolean,
    replaceSelectionDeltaIds: Set<UUID>,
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
    val selectedReplaceLinks = remember(mutableMatches, replaceSelectionDefaultAll, replaceSelectionDeltaIds) {
        mutableMatches
            .filter {
                if (replaceSelectionDefaultAll) {
                    it.linkItem.id !in replaceSelectionDeltaIds
                } else {
                    it.linkItem.id in replaceSelectionDeltaIds
                }
            }
            .map { it.linkItem }
    }
    val isFolderReplaceBlocked = source?.isFolder == true ||
        (selectedReplaceLinks.isNotEmpty() && selectedReplaceLinks.all { it.assetType == InventoryActionLogic.ASSET_LINK_FOLDER })
    val validReplacement = replacementItem?.takeIf { inv.canCreateLinkTo(it) && it.id != source?.targetId }
    val canExecute = !isRunning &&
        source != null &&
        selectedReplaceLinks.isNotEmpty() &&
        (deleteLinksOnly || (!isFolderReplaceBlocked && validReplacement != null))

    val unifiedScroll = LocalCompactChromeUnifiedScroll.current
    val replaceSourceCard: @Composable () -> Unit = {
        LinkManagerItemCard(
            label = stringResource(FeatureInventoryR.string.link_manager_source_item),
            title = source?.displayName ?: stringResource(FeatureInventoryR.string.link_manager_choose_source),
            subtitle = source?.let { src ->
                if (src.isBrokenSource) {
                    pluralStringResource(FeatureInventoryR.plurals.link_manager_source_broken_summary, mutableMatches.size, mutableMatches.size)
                } else {
                    pluralStringResource(FeatureInventoryR.plurals.link_manager_source_summary, mutableMatches.size, src.folderBreadcrumb, mutableMatches.size)
                }
            } ?: stringResource(FeatureInventoryR.string.link_manager_empty_find_no_source),
            isFolder = source?.isFolder == true,
            isBroken = source?.isBrokenSource == true,
            actionLabel = stringResource(FeatureInventoryR.string.link_manager_change),
            onAction = { if (!isRunning) onPickSource() },
            cardTestTag = "link_manager_source_card",
            actionTestTag = "link_manager_change_source",
        )
    }
    val replaceTargetCard: @Composable () -> Unit = {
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
                label = stringResource(FeatureInventoryR.string.link_manager_replacement_item),
                title = replacementItem?.name ?: stringResource(FeatureInventoryR.string.link_manager_choose_replacement),
                subtitle = replacementBreadcrumb
                    ?: stringResource(FeatureInventoryR.string.link_manager_choose_replacement_subtitle),
                isFolder = false,
                isBroken = false,
                accentIcon = replacementItem != null,
                actionLabel = stringResource(FeatureInventoryR.string.link_manager_change),
                actionEnabled = !replacementDisabled && !isRunning,
                onAction = { if (!replacementDisabled && !isRunning) onPickReplacement() },
                cardTestTag = "link_manager_replacement_card",
                actionTestTag = "link_manager_change_replacement",
            )
        }
    }
    val folderReplaceBlockedNote: @Composable () -> Unit = {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            containerColor = cs.surfaceContainerHigh,
            modifier = Modifier
                .fillMaxWidth()
                .semantics(mergeDescendants = true) {}
                .testTag("link_manager_folder_replace_note"),
        ) {
            val contentCs = MaterialTheme.colorScheme
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                            look = LocalLinkpointLook.current,
                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                        ),
                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = LinkpointIcons.Status.Info,
                    contentDescription = null,
                    tint = contentCs.primary,
                    modifier = Modifier.size(18.dp),
                )
                Text(
                    text = stringResource(FeatureInventoryR.string.link_manager_folder_links_replace_blocked_note),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                )
            }
        }
    }
    val deleteOnlyToggle: @Composable () -> Unit = {
        Column(modifier = Modifier.fillMaxWidth()) {
            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .defaultMinSize(minHeight = 56.dp)
                    .themedAudioToggleable(
                        drawBorder = false,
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
                        text = stringResource(FeatureInventoryR.string.link_manager_delete_links_only),
                        style = MaterialTheme.typography.titleSmall,
                        color = cs.onSurface,
                    )
                    Text(
                        text = stringResource(FeatureInventoryR.string.link_manager_delete_links_only_subtitle),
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
    val affectedHeader: @Composable () -> Unit = {
        Text(
            text = stringResource(FeatureInventoryR.string.link_manager_affected_folders, mutableMatches.size),
            style = MaterialTheme.typography.labelMedium,
            color = cs.onSurfaceVariant,
            modifier = Modifier.linkpointHeading(),
        )
    }
    val affectedListCard: @Composable () -> Unit = {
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
                            val checked = if (replaceSelectionDefaultAll) {
                                match.linkItem.id !in replaceSelectionDeltaIds
                            } else {
                                match.linkItem.id in replaceSelectionDeltaIds
                            }
                            val preservesLayerOrder = if (deleteLinksOnly) {
                                false
                            } else if (validReplacement != null) {
                                InventoryLinkScanner.hasStackableWearableLayerOrder(
                                    link = match.linkItem,
                                    resolvedTarget = validReplacement,
                                )
                            } else {
                                match.preservesWearableLayerOrder
                            }
                            ReplaceAffectedRow(
                                match = match,
                                checked = checked,
                                enabled = !isRunning,
                                onToggle = { onToggleLinkSelection(match.linkItem.id, checked) },
                                modifier = Modifier.weight(1f),
                                preservesLayerOrder = preservesLayerOrder,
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
    val cofSkippedNote: @Composable () -> Unit = {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp),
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
                    pluralStringResource(FeatureInventoryR.plurals.link_manager_cof_skipped_note_with_count, protectedCount, protectedCount)
                } else {
                    stringResource(FeatureInventoryR.string.link_manager_cof_skipped_note)
                },
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
            )
        }
    }

    val replaceBottomSpacer: @Composable () -> Unit = {
        Spacer(modifier = Modifier.height(LocalLinkpointDensity.current.compactSpacing))
    }

    val latestReplaceSourceCard by rememberUpdatedState(replaceSourceCard)
    val movableReplaceSourceCard = remember {
        movableContentOf { latestReplaceSourceCard() }
    }
    val latestReplaceTargetCard by rememberUpdatedState(replaceTargetCard)
    val movableReplaceTargetCard = remember {
        movableContentOf { latestReplaceTargetCard() }
    }
    val latestDeleteOnlyToggle by rememberUpdatedState(deleteOnlyToggle)
    val movableDeleteOnlyToggle = remember {
        movableContentOf { latestDeleteOnlyToggle() }
    }
    val latestAffectedListCard by rememberUpdatedState(affectedListCard)
    val movableAffectedListCard = remember {
        movableContentOf { latestAffectedListCard() }
    }

    if (unifiedScroll) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .testTag("link_manager_replace_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            movableReplaceSourceCard()
            movableReplaceTargetCard()
            if (isFolderReplaceBlocked) {
                folderReplaceBlockedNote()
            }
            movableDeleteOnlyToggle()
            affectedHeader()
            if (mutableMatches.isEmpty()) {
                EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_empty_replace))
            } else {
                movableAffectedListCard()
            }
            cofSkippedNote()
            replaceBottomSpacer()
        }
    } else {
        LazyColumn(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .testTag("link_manager_replace_list"),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.cardStackSpacing),
        ) {
            // Source item card
            item(key = "replace_source_card") { movableReplaceSourceCard() }

            // Replacement item card (dimmed when Delete links only is active or folder replacement is blocked)
            item(key = "replace_target_card") { movableReplaceTargetCard() }

            if (isFolderReplaceBlocked) {
                item(key = "replace_folder_links_note") { folderReplaceBlockedNote() }
            }

            // Delete links only switch (FIRE-17695)
            item(key = "replace_delete_only_toggle") { movableDeleteOnlyToggle() }

            // Affected outfits & folders checkable preview list
            item(key = "replace_affected_header") { affectedHeader() }

            if (mutableMatches.isEmpty()) {
                item(key = "replace_empty") {
                    EmptyStateNote(text = stringResource(FeatureInventoryR.string.link_manager_empty_replace))
                }
            } else {
                item(key = "replace_affected_list") { movableAffectedListCard() }
            }

            // Subtle COF skipped info note
            item(key = "replace_cof_note") { cofSkippedNote() }

            item(key = "replace_bottom_spacer") { replaceBottomSpacer() }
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
            pluralStringResource(FeatureInventoryR.plurals.link_manager_delete_cta, count, count)
        } else {
            pluralStringResource(FeatureInventoryR.plurals.link_manager_replace_cta, count, count)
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
fun ColumnScope.LinkManagerBrokenLinksTab(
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
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val sectionSpacing = LocalLinkpointDensity.current.sectionSpacing
    val bottomSpacerHeight = LocalLinkpointDensity.current.itemSpacing
    val renderBrokenEntry: @Composable (BrokenLinkEntry, Modifier) -> Unit = { entry, rowModifier ->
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
            modifier = rowModifier,
        )
    }
    val renderBrokenChunkRow: @Composable (List<BrokenLinkEntry>) -> Unit = { rowEntries ->
        Row(
            horizontalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            rowEntries.forEach { entry ->
                renderBrokenEntry(entry, Modifier.weight(1f))
            }
            if (rowEntries.size < columnCount) {
                Spacer(modifier = Modifier.weight(1f))
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (unifiedScroll) Modifier else Modifier.weight(1f, fill = false)),
    ) {
        // Scope filter chips: My Outfits vs All Inventory
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = sectionSpacing)
                .padding(bottom = LocalLinkpointDensity.current.rowVerticalPadding)
                .selectableGroup(),
            horizontalSpacing = listSpacing,
            verticalSpacing = listSpacing,
        ) {
            ThemedChip(
                selected = brokenScope == BrokenLinkScope.MY_OUTFITS,
                onClick = { onBrokenScopeChange(BrokenLinkScope.MY_OUTFITS) },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scope_my_outfits", "My Outfits"))) },
                modifier = Modifier.testTag("link_manager_scope_my_outfits"),
            )
            ThemedChip(
                selected = brokenScope == BrokenLinkScope.ALL_INVENTORY,
                onClick = { onBrokenScopeChange(BrokenLinkScope.ALL_INVENTORY) },
                label = { Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scope_all_inventory", "All Inventory"))) },
                modifier = Modifier.testTag("link_manager_scope_all_inventory"),
            )
        }

        val renderBrokenGroupHeader: @Composable (String) -> Unit = { breadcrumb ->
            Text(
                text = breadcrumb,
                style = MaterialTheme.typography.labelMedium,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .padding(top = LocalLinkpointDensity.current.microSpacing, bottom = 2.dp)
                    .linkpointHeading(),
            )
        }

        val latestBrokenEmptyState by rememberUpdatedState<@Composable () -> Unit> {
            EmptyStateNote(
                text = if (!isCrawlComplete) {
                    stringResource(FeatureInventoryR.string.link_manager_empty_broken_partial)
                } else {
                    stringResource(FeatureInventoryR.string.link_manager_empty_broken)
                },
            )
        }
        val movableBrokenEmptyState = remember {
            movableContentOf { latestBrokenEmptyState() }
        }

        if (unifiedScroll && brokenLinks.size <= LINK_MANAGER_UNIFIED_NON_LAZY_CAP) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                if (brokenLinks.isEmpty()) {
                    movableBrokenEmptyState()
                } else {
                    groupedBroken.forEach { (breadcrumb, entries) ->
                        key("broken_group_$breadcrumb") {
                            renderBrokenGroupHeader(breadcrumb)
                        }
                        if (columnCount == 1) {
                            for (entry in entries) {
                                key(entry.linkItem.id) {
                                    renderBrokenEntry(entry, Modifier)
                                }
                            }
                        } else {
                            for (rowEntries in entries.chunked(columnCount)) {
                                key(rowEntries.first().linkItem.id) {
                                    renderBrokenChunkRow(rowEntries)
                                }
                            }
                        }
                    }
                }
                Spacer(modifier = Modifier.height(bottomSpacerHeight))
            }
        } else {
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .then(
                        if (unifiedScroll) {
                            Modifier.heightIn(
                                min = LINK_MANAGER_UNIFIED_BOUNDED_LIST_MIN_HEIGHT,
                                max = LINK_MANAGER_UNIFIED_BOUNDED_LIST_MAX_HEIGHT,
                            )
                        } else {
                            Modifier.weight(1f, fill = false)
                        },
                    )
                    .padding(horizontal = sectionSpacing),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
            ) {
                if (brokenLinks.isEmpty()) {
                    item(key = "broken_empty") {
                        movableBrokenEmptyState()
                    }
                } else {
                    groupedBroken.forEach { (breadcrumb, entries) ->
                        item(key = "broken_group_$breadcrumb") {
                            renderBrokenGroupHeader(breadcrumb)
                        }
                        if (columnCount == 1) {
                            items(items = entries, key = { it.linkItem.id }) { entry ->
                                renderBrokenEntry(entry, Modifier)
                            }
                        } else {
                            items(
                                items = entries.chunked(columnCount),
                                key = { it.first().linkItem.id },
                            ) { rowEntries ->
                                renderBrokenChunkRow(rowEntries)
                            }
                        }
                    }
                }
                item(key = "broken_bottom_spacer") { Spacer(modifier = Modifier.height(bottomSpacerHeight)) }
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
                text = stringResource(FeatureInventoryR.string.link_manager_delete_selected_cta, selectedBrokenLinks.size),
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}
