package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.inventory.BrokenLinkEntry
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.viewer.data.WardrobeHygieneReport
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.LocalLinkpointMotion
import app.linkpoint.viewer.ui.components.AudioPredictiveBackHandler
import app.linkpoint.viewer.ui.components.HingeSafeModalFrame
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedToolPanel
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.predictiveBackSheetPreview
import app.linkpoint.viewer.ui.components.rememberPredictiveBackPreviewState
import app.linkpoint.viewer.ui.components.rememberReducedMotionEnabled
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class HygieneCategory {
    BROKEN_LINKS,
    EMPTY_FOLDERS,
    DUPLICATES,
    UNWORN,
}

sealed interface PendingHygieneCleanup {
    data class BrokenLinks(val entries: List<BrokenLinkEntry>) : PendingHygieneCleanup
    data class EmptyFolders(val folders: List<InventoryFolder>) : PendingHygieneCleanup
    data class Combined(
        val entries: List<BrokenLinkEntry>,
        val folders: List<InventoryFolder>,
    ) : PendingHygieneCleanup
}

/**
 * Elevated Wardrobe Hygiene drawer rendered inside the Outfit Lookbook sheet, surfacing grouped
 * counts for broken links, empty folders, duplicate outfits, and unworn 90d+ looks with confirmed
 * safe cleanup actions.
 */
@Composable
fun WardrobeHygieneDrawer(
    report: WardrobeHygieneReport,
    isConnected: Boolean,
    isCleaning: Boolean,
    onClose: () -> Unit,
    onConfirmCleanBrokenLinks: (List<BrokenLinkEntry>) -> Unit,
    onConfirmDeleteEmptyFolders: (List<InventoryFolder>) -> Unit,
    onConfirmCleanAll: (List<BrokenLinkEntry>, List<InventoryFolder>) -> Unit,
    modifier: Modifier = Modifier,
    isCrawling: Boolean = false,
    onScanRemainingFolders: (() -> Unit)? = null,
    onOpenFullInventoryHygiene: (() -> Unit)? = null,
) {
    val density = LocalLinkpointLook.current.densityTokens
    var expandedCategory by remember { mutableStateOf<HygieneCategory?>(null) }
    var pendingCleanup by remember { mutableStateOf<PendingHygieneCleanup?>(null) }

    val deletableBrokenLinks = remember(report.brokenLinks) {
        report.brokenLinks.filter { it.isDeletableInBulk }
    }
    val hasActionableCleanup = deletableBrokenLinks.isNotEmpty() || report.emptyFolders.isNotEmpty()
    val selectSoftKeyLabel = stringResource(ViewerResourceBridge.stringResByName("shell_soft_key_select"))
    val backSoftKeyLabel = stringResource(ViewerResourceBridge.stringResByName("shell_soft_key_back"))

    val motion = LocalLinkpointMotion.current
    val reducedMotion = rememberReducedMotionEnabled() || motion.isMotionCollapsed
    val previewState = rememberPredictiveBackPreviewState()

    AudioPredictiveBackHandler(
        onProgress = { event ->
            previewState.onEvent(
                event = event,
                reducedMotion = reducedMotion,
            )
        },
        onCancel = {
            previewState.onCancelled(
                reducedMotion = reducedMotion,
                animationSpec = motion.settleSpec(),
            )
        },
        onCommit = {
            onClose()
            previewState.onCompleted()
        },
    )
    RegisterSoftKeys(
        left = null,
        center = SoftKeyAction(
            label = selectSoftKeyLabel,
            legendOnly = true,
        ),
        right = SoftKeyAction(
            label = backSoftKeyLabel,
            allowDuringTextInput = true,
            onInvoke = onClose,
        ),
    )

    HingeSafeModalFrame(
        modifier = modifier,
        paneContentAlignment = Alignment.BottomCenter,
        fillWindowWhenUnconstrained = false,
        paneTestTag = "hinge_safe_wardrobe_hygiene_pane",
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.VIEWPORT_OVERLAY,
            containerColor = LocalLinkpointLook.current.panelSurface,
            modifier = Modifier
                .fillMaxWidth()
                .predictiveBackSheetPreview(
                    progress = previewState.progress,
                    reducedMotion = reducedMotion,
                )
                .adaptiveViewportMaxHeight(
                    viewportFraction = 0.50f,
                    fallbackMaxHeight = 360.dp,
                )
                .testTag("wardrobe_hygiene_drawer"),
        ) {
            ThemedToolPanel(
                title = stringResource(UiComponentsR.string.outfits_hygiene_title),
                onClose = onClose,
                closeTestTag = "wardrobe_hygiene_close",
                closeContentDescription = stringResource(UiComponentsR.string.outfits_hygiene_close_cd),
                headerActions = {
                    val badgeCs = MaterialTheme.colorScheme
                    ThemedSurface( // guardrail-allow-non-overlay-surface: inner issue-count badge inside drawer header
                        shape = LocalLinkpointLook.current.badgeShape,
                        containerColor = if (report.totalIssueCount > 0) {
                            badgeCs.tertiaryContainer
                        } else {
                            badgeCs.secondaryContainer
                        },
                        modifier = Modifier.testTag("wardrobe_hygiene_issue_badge"),
                    ) {
                        Text(
                            text = if (report.totalIssueCount > 0) {
                                pluralStringResource(
                                    UiComponentsR.plurals.outfits_hygiene_issues_count,
                                    report.totalIssueCount,
                                    report.totalIssueCount,
                                )
                            } else {
                                stringResource(UiComponentsR.string.outfits_hygiene_clean_badge)
                            },
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            color = if (report.totalIssueCount > 0) {
                                badgeCs.onTertiaryContainer
                            } else {
                                badgeCs.onSecondaryContainer
                            },
                            modifier = Modifier.padding(horizontal = density.textButtonHorizontalPadding, vertical = 2.dp),
                        )
                    }
                },
                embeddedInSheet = true,
                scrollableBody = true,
                bodyPaddingOverride = PaddingValues(horizontal = density.sectionSpacing, vertical = density.cardPadding),
                bodySpacingOverride = density.listSpacing,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val contentCs = MaterialTheme.colorScheme

                if (!report.isCrawlComplete) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(density.compactSpacing),
                    ) {
                        Text(
                            text = stringResource(UiComponentsR.string.outfits_hygiene_crawl_incomplete),
                            style = MaterialTheme.typography.bodySmall,
                            color = contentCs.onSurfaceVariant,
                            modifier = Modifier.testTag("wardrobe_hygiene_crawl_notice"),
                        )
                        if (onScanRemainingFolders != null) {
                            ThemedButton(
                                onClick = onScanRemainingFolders,
                                enabled = isConnected && !isCrawling,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("wardrobe_hygiene_scan_remaining_btn"),
                            ) {
                                Text(stringResource(ViewerResourceBridge.stringResByName("link_manager_scan_remaining_folders")))
                            }
                        }
                    }
                }

                if (!isConnected) {
                    Text(
                        text = stringResource(UiComponentsR.string.outfits_hygiene_offline_hint),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                    )
                }

                Column(modifier = Modifier.fillMaxWidth()) {
                    HygieneCategoryRow(
                        label = stringResource(UiComponentsR.string.outfits_hygiene_broken_links_row, report.brokenLinks.size),
                        expanded = expandedCategory == HygieneCategory.BROKEN_LINKS,
                        testTag = "wardrobe_hygiene_row_broken",
                        onClick = {
                            expandedCategory = if (expandedCategory == HygieneCategory.BROKEN_LINKS) {
                                null
                            } else {
                                HygieneCategory.BROKEN_LINKS
                            }
                        },
                    )
                    if (expandedCategory == HygieneCategory.BROKEN_LINKS) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = density.textButtonHorizontalPadding, bottom = density.menuItemVerticalPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            if (report.brokenLinks.isEmpty()) {
                                Text(
                                    text = stringResource(UiComponentsR.string.outfits_hygiene_empty_category),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            } else {
                                for (entry in report.brokenLinks.take(8)) {
                                    Text(
                                        text = "${entry.parentFolderName}: ${entry.linkItem.name}",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                if (deletableBrokenLinks.isNotEmpty()) {
                                    ThemedButton(
                                        onClick = { pendingCleanup = PendingHygieneCleanup.BrokenLinks(deletableBrokenLinks) },
                                        enabled = isConnected && !isCleaning,
                                        variant = ThemedButtonVariant.OUTLINED,
                                        modifier = Modifier
                                            .defaultMinSize(minHeight = 48.dp)
                                            .testTag("wardrobe_hygiene_clean_broken_btn"),
                                    ) {
                                        Text(stringResource(UiComponentsR.string.outfits_hygiene_remove_broken_links))
                                    }
                                }
                            }
                        }
                    }
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    HygieneCategoryRow(
                        label = stringResource(UiComponentsR.string.outfits_hygiene_empty_folders_row, report.emptyFolders.size),
                        expanded = expandedCategory == HygieneCategory.EMPTY_FOLDERS,
                        testTag = "wardrobe_hygiene_row_empty",
                        onClick = {
                            expandedCategory = if (expandedCategory == HygieneCategory.EMPTY_FOLDERS) {
                                null
                            } else {
                                HygieneCategory.EMPTY_FOLDERS
                            }
                        },
                    )
                    if (expandedCategory == HygieneCategory.EMPTY_FOLDERS) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = density.textButtonHorizontalPadding, bottom = density.menuItemVerticalPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                        ) {
                            if (report.emptyFolders.isEmpty()) {
                                Text(
                                    text = stringResource(UiComponentsR.string.outfits_hygiene_empty_category),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            } else {
                                for (folder in report.emptyFolders.take(8)) {
                                    Text(
                                        text = report.displayLabel(folder),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                ThemedButton(
                                    onClick = { pendingCleanup = PendingHygieneCleanup.EmptyFolders(report.emptyFolders) },
                                    enabled = isConnected && !isCleaning,
                                    variant = ThemedButtonVariant.OUTLINED,
                                    modifier = Modifier
                                        .defaultMinSize(minHeight = 48.dp)
                                        .testTag("wardrobe_hygiene_clean_empty_btn"),
                                ) {
                                    Text(stringResource(UiComponentsR.string.outfits_hygiene_delete_empty_folders))
                                }
                            }
                        }
                    }
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    HygieneCategoryRow(
                        label = stringResource(UiComponentsR.string.outfits_hygiene_duplicates_row, report.duplicateGroups.size),
                        expanded = expandedCategory == HygieneCategory.DUPLICATES,
                        testTag = "wardrobe_hygiene_row_duplicates",
                        onClick = {
                            expandedCategory = if (expandedCategory == HygieneCategory.DUPLICATES) {
                                null
                            } else {
                                HygieneCategory.DUPLICATES
                            }
                        },
                    )
                    if (expandedCategory == HygieneCategory.DUPLICATES) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = density.textButtonHorizontalPadding, bottom = density.menuItemVerticalPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            if (report.duplicateGroups.isEmpty()) {
                                Text(
                                    text = stringResource(UiComponentsR.string.outfits_hygiene_empty_category),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            } else {
                                for (group in report.duplicateGroups.take(6)) {
                                    val names = group.folders.joinToString(", ") { report.displayLabel(it) }
                                    val summary = pluralStringResource(UiComponentsR.plurals.outfits_hygiene_duplicate_summary, group.targetItemCount, group.targetItemCount)
                                    Text(
                                        text = "$names ($summary)",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 2,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

                    HygieneCategoryRow(
                        label = stringResource(UiComponentsR.string.outfits_hygiene_unworn_row, report.unwornOutfits.size),
                        expanded = expandedCategory == HygieneCategory.UNWORN,
                        testTag = "wardrobe_hygiene_row_unworn",
                        onClick = {
                            expandedCategory = if (expandedCategory == HygieneCategory.UNWORN) {
                                null
                            } else {
                                HygieneCategory.UNWORN
                            }
                        },
                    )
                    if (expandedCategory == HygieneCategory.UNWORN) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(start = density.textButtonHorizontalPadding, bottom = density.menuItemVerticalPadding),
                            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            if (report.unwornOutfits.isEmpty()) {
                                Text(
                                    text = stringResource(UiComponentsR.string.outfits_hygiene_empty_category),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = contentCs.onSurfaceVariant,
                                )
                            } else {
                                for (entry in report.unwornOutfits.take(8)) {
                                    val detail = entry.daysSinceWorn?.let { days ->
                                        stringResource(UiComponentsR.string.outfits_hygiene_unworn_days, days)
                                    } ?: stringResource(UiComponentsR.string.outfits_hygiene_unworn_never)
                                    Text(
                                        text = "${report.displayLabel(entry.folder)} — $detail",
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

                ThemedButton(
                    onClick = {
                        when {
                            deletableBrokenLinks.isNotEmpty() && report.emptyFolders.isNotEmpty() -> {
                                pendingCleanup = PendingHygieneCleanup.Combined(
                                    entries = deletableBrokenLinks,
                                    folders = report.emptyFolders,
                                )
                            }

                            deletableBrokenLinks.isNotEmpty() -> {
                                pendingCleanup = PendingHygieneCleanup.BrokenLinks(deletableBrokenLinks)
                            }

                            report.emptyFolders.isNotEmpty() -> {
                                pendingCleanup = PendingHygieneCleanup.EmptyFolders(report.emptyFolders)
                            }

                            report.duplicateGroups.isNotEmpty() -> {
                                expandedCategory = HygieneCategory.DUPLICATES
                            }

                            report.unwornOutfits.isNotEmpty() -> {
                                expandedCategory = HygieneCategory.UNWORN
                            }
                        }
                    },
                    enabled = !isCleaning && (if (hasActionableCleanup) isConnected else report.totalIssueCount > 0),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = density.compactSpacing)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("wardrobe_hygiene_review_clean_btn"),
                ) {
                    if (isCleaning) {
                        CrystalLoader(
                            modifier = Modifier.size(16.dp),
                            variant = CrystalLoaderVariant.Inline,
                            contentDescription = null,
                        )
                        Text(
                            text = stringResource(UiComponentsR.string.outfits_hygiene_cleaning),
                            modifier = Modifier.padding(start = density.textButtonHorizontalPadding),
                        )
                    } else {
                        Text(stringResource(UiComponentsR.string.outfits_hygiene_review_clean))
                    }
                }
                if (onOpenFullInventoryHygiene != null) {
                    ThemedButton(
                        onClick = onOpenFullInventoryHygiene,
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("wardrobe_hygiene_open_full_inventory_btn"),
                    ) {
                        Text(stringResource(UiComponentsR.string.inventory_hygiene_open_full_inventory_action))
                    }
                }
            }
        }
    }

    pendingCleanup?.let { pending ->
        val bodyText = when (pending) {
            is PendingHygieneCleanup.BrokenLinks ->
                pluralStringResource(UiComponentsR.plurals.outfits_hygiene_confirm_broken_body, pending.entries.size, pending.entries.size)

            is PendingHygieneCleanup.EmptyFolders ->
                pluralStringResource(UiComponentsR.plurals.outfits_hygiene_confirm_empty_body, pending.folders.size, pending.folders.size)

            is PendingHygieneCleanup.Combined ->
                stringResource(
                    ViewerResourceBridge.stringResByName("outfits_hygiene_confirm_combined_body"),
                    pluralStringResource(UiComponentsR.plurals.outfits_hygiene_confirm_broken_fragment, pending.entries.size, pending.entries.size),
                    pluralStringResource(UiComponentsR.plurals.outfits_hygiene_confirm_empty_fragment, pending.folders.size, pending.folders.size),
                )
        }
        ThemedDialog(
            title = stringResource(UiComponentsR.string.outfits_hygiene_confirm_title),
            onDismissRequest = { pendingCleanup = null },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingCleanup = null },
                    variant = ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("wardrobe_hygiene_confirm_cancel"),
                ) {
                    Text(stringResource(UiComponentsR.string.outfits_hygiene_cancel))
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        pendingCleanup = null
                        when (pending) {
                            is PendingHygieneCleanup.BrokenLinks -> onConfirmCleanBrokenLinks(pending.entries)
                            is PendingHygieneCleanup.EmptyFolders -> onConfirmDeleteEmptyFolders(pending.folders)
                            is PendingHygieneCleanup.Combined -> onConfirmCleanAll(pending.entries, pending.folders)
                        }
                    },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("wardrobe_hygiene_confirm_ok"),
                ) {
                    Text(stringResource(UiComponentsR.string.outfits_hygiene_confirm_action))
                }
            },
        ) {
            val frostedCs = MaterialTheme.colorScheme
            Text(
                text = bodyText,
                style = MaterialTheme.typography.bodyMedium,
                color = frostedCs.onSurface,
                modifier = Modifier.testTag("wardrobe_hygiene_confirm_body"),
            )
        }
    }
}

@Composable
private fun HygieneCategoryRow(
    label: String,
    expanded: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded"))
    val collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed"))
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .defaultMinSize(minHeight = 48.dp)
            .themedAudioClickable(
                drawBorder = false,
                role = Role.Button,
                onClickLabel = label,
                onClick = onClick,
            )
            .linkpointExpandableState(
                expanded = expanded,
                expandedStateLabel = expandedStateLabel,
                collapsedStateLabel = collapsedStateLabel,
            )
            .testTag(testTag),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.bodyMedium,
            color = cs.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Icon(
            imageVector = if (expanded) LinkpointIcons.Nav.ChevronDown else LinkpointIcons.Nav.ChevronRight,
            contentDescription = null,
            tint = cs.onSurfaceVariant,
            modifier = Modifier.size(20.dp),
        )
    }
}
