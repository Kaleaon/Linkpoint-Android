package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
fun InventorySearchAndStatusSection(
    host: ViewerHost,
    ctx: android.content.Context,
    uiState: InventoryUiState,
    inv: InventoryState,
    activeOutfitOperationFolderId: UUID?,
    isOutfitSwapBusy: Boolean,
    isConnected: Boolean,
    crawlProgress: InventoryCrawlProgress,
    uiScope: CoroutineScope,
    filterQuery: String,
    onFilterQueryChange: (String) -> Unit,
    filterState: InventoryFilterState,
    clearActiveSelection: () -> Unit,
    clearSearchAndFilters: () -> Unit,
    visible: InventoryVisibleEntries,
    tabContext: InventoryTabFolderContext,
    items: List<InventoryItem>,
    inventoryClipboard: List<InventoryClipboardItem>,
    onPasteClipboard: (InventoryFolder) -> Unit,
    onPasteClipboardAsLink: (InventoryFolder) -> Unit,
    onClearClipboard: () -> Unit,
    onRetryInventoryLoad: () -> Unit,
    triggerUnloadedFoldersRefresh: (List<UUID>) -> Unit,
    wornWearables: Map<WearableType, List<WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
    showSearchAndUtility: Boolean = true,
    showDivider: Boolean = true,
) {
    with(uiState) {
        if (showSearchAndUtility) {
            InventorySearchInputAndUtilityRow(
                host = host,
                uiState = uiState,
                inv = inv,
                isConnected = isConnected,
                crawlProgress = crawlProgress,
                filterQuery = filterQuery,
                onFilterQueryChange = onFilterQueryChange,
                filterState = filterState,
                clearActiveSelection = clearActiveSelection,
                clearSearchAndFilters = clearSearchAndFilters,
                visible = visible,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
            )
        }
        val sectionLabelRes = when (filterState.tab) {
            InventoryTab.INBOX -> FeatureInventoryR.string.inventory_section_received_items
            InventoryTab.RECENT -> FeatureInventoryR.string.inventory_section_recent
            InventoryTab.WORN -> FeatureInventoryR.string.inventory_section_worn
            InventoryTab.MARKETPLACE -> FeatureInventoryR.string.inventory_section_marketplace
            InventoryTab.LIBRARY -> FeatureInventoryR.string.inventory_section_library
            InventoryTab.ALL -> null
        }
        if (sectionLabelRes != null && showSearchAndUtility) {
            Text(
                text = stringResource(sectionLabelRes),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            )
        }
        if (visible.unloadedFolderCount > 0 && (visible.isRecentView || visible.isGlobalSearch || selectedAssetTypes.isNotEmpty())) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Text(
                    text = pluralStringResource(
                        FeatureInventoryR.plurals.social_info_inventory_loaded_only,
                        visible.unloadedFolderCount,
                        visible.unloadedFolderCount,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                val unloadedRefreshFolderIds = tabContext.unloadedRefreshFolderIds
                val isPersonalCrawlActive = filterState.tab != InventoryTab.LIBRARY && crawlProgress.isCrawling
                ThemedButton(
                    onClick = {
                        if (unloadedRefreshFolderIds.isNotEmpty()) {
                            triggerUnloadedFoldersRefresh(unloadedRefreshFolderIds)
                        }
                    },
                    enabled = !loading && !mutationBusy && unloadedRefreshFolderIds.isNotEmpty() && !isPersonalCrawlActive,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("inventory_unloaded_refresh"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.commerce_linden_payment_modal_refresh))
                }
            }
        }
        InventoryUnpackStatusBanner(host = host)
        if (tabContext.canEmptyTrash) {
            InventoryTrashStatusBanner(
                trashDescendantCount = tabContext.trashDescendantCount,
                mutationBusy = mutationBusy,
                onEmptyTrash = { confirmEmptyTrash = true },
            )
        }
        val wearableCountInFolder = remember(inv, items, tabContext.canWearFolderOutfit) {
            if (!tabContext.canWearFolderOutfit) {
                0
            } else {
                items.count { InventoryActionLogic.isWearableOrAttachable(inv, it) }
            }
        }
        val outfitFolderId = tabContext.actionFolderId
        if (wearableCountInFolder > 0 && tabContext.canWearFolderOutfit && outfitFolderId != null) {
            val folderFallbackName = stringResource(FeatureInventoryR.string.social_info_folder_fallback)
            val removeFolderActionLabel = stringResource(FeatureInventoryR.string.social_info_remove_from_current_outfit)
            val activeFolderName = tabContext.actionFolder?.name ?: folderFallbackName
            OutfitFolderActionBar(
                entityName = activeFolderName,
                enabled = InventoryActionLogic.canMutateOutfit(isConnected = isConnected, isOutfitMutationBusy = isOutfitSwapBusy),
                itemCount = wearableCountInFolder,
                layout = OutfitFolderActionBarLayout.INLINE_CHIPS,
                wearTestTag = "inventory_wear_current_folder",
                addTestTag = "inventory_add_current_folder",
                removeTestTag = "inventory_remove_current_folder",
                removeAccessibilityLabel = AccessibleControlsDefaults.formatEntityActionLabel(
                    removeFolderActionLabel,
                    tabContext.actionFolder?.name,
                    fallbackEntity = folderFallbackName,
                ),
                onWear = {
                    if (!InventoryActionLogic.canMutateOutfit(isConnected = isConnected, isOutfitMutationBusy = isOutfitSwapBusy)) {
                        return@OutfitFolderActionBar
                    }
                    val folderName = tabContext.actionFolder?.name ?: folderFallbackName
                    val isLibraryFolder = inv.isLibraryFolder(outfitFolderId)
                    uiScope.launch {
                        val result = host.session.wearOutfitFolderResult(outfitFolderId, replace = true)
                        if (result.isSuccess) {
                            host.recordOutfitWear(outfitFolderId, fallbackName = folderName)
                        }
                        val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                            val libraryDetail = if (isLibraryFolder) ok.detail?.takeIf { it.isNotBlank() } else null
                            when {
                                libraryDetail != null -> libraryDetail

                                ok.itemCount > 0 ->
                                    ctx.resources.getQuantityString(
                                        FeatureInventoryR.plurals.social_info_outfit_wearing_items,
                                        ok.itemCount,
                                        ok.itemCount,
                                        folderName,
                                    )

                                else -> ctx.getString(FeatureInventoryR.string.social_info_outfit_no_wearables, folderName)
                            }
                        }
                        InventoryActionLogic.dispatchOutfitActionOutcome(
                            outcome = outcome,
                            onNotice = ::showOutfitNotice,
                            onError = ::showOutfitError,
                        )
                    }
                },
                onAdd = {
                    if (!InventoryActionLogic.canMutateOutfit(isConnected = isConnected, isOutfitMutationBusy = isOutfitSwapBusy)) {
                        return@OutfitFolderActionBar
                    }
                    val folderName = tabContext.actionFolder?.name ?: folderFallbackName
                    val isLibraryFolder = inv.isLibraryFolder(outfitFolderId)
                    uiScope.launch {
                        val result = host.session.wearOutfitFolderResult(outfitFolderId, replace = false)
                        if (result.isSuccess) {
                            host.recordOutfitWear(outfitFolderId, fallbackName = folderName)
                        }
                        val outcome = InventoryActionLogic.formatOutfitActionOutcome(ctx, result) { ok ->
                            val libraryDetail = if (isLibraryFolder) ok.detail?.takeIf { it.isNotBlank() } else null
                            when {
                                libraryDetail != null -> libraryDetail

                                ok.itemCount > 0 ->
                                    ctx.resources.getQuantityString(
                                        FeatureInventoryR.plurals.social_info_outfit_added_items,
                                        ok.itemCount,
                                        ok.itemCount,
                                        folderName,
                                    )

                                else -> ctx.getString(FeatureInventoryR.string.social_info_outfit_no_wearables, folderName)
                            }
                        }
                        InventoryActionLogic.dispatchOutfitActionOutcome(
                            outcome = outcome,
                            onNotice = ::showOutfitNotice,
                            onError = ::showOutfitError,
                        )
                    }
                },
                onRemove = {
                    if (!InventoryActionLogic.canMutateOutfit(isConnected = isConnected, isOutfitMutationBusy = isOutfitSwapBusy)) {
                        return@OutfitFolderActionBar
                    }
                    val folderName = tabContext.actionFolder?.name ?: folderFallbackName
                    val removeFailedFallback = ctx.getString(
                        FeatureInventoryR.string.social_info_remove_folder_failed_fallback,
                        LocaleFormatters.isolateBidi(folderName),
                    )
                    uiScope.launch {
                        try {
                            val result = host.session.removeOutfitFolderResult(outfitFolderId)
                            val outcome = InventoryActionLogic.formatOutfitActionOutcome(
                                context = ctx,
                                result = result,
                                fallbackErrorMessage = removeFailedFallback,
                            ) { ok ->
                                ok.detail?.takeIf { it.isNotBlank() }
                                    ?: ctx.resources.getQuantityString(
                                        FeatureInventoryR.plurals.social_info_remove_folder_success_fallback,
                                        ok.itemCount,
                                        ok.itemCount,
                                        LocaleFormatters.isolateBidi(folderName),
                                    )
                            }
                            InventoryActionLogic.dispatchOutfitActionOutcome(
                                outcome = outcome,
                                onNotice = ::showOutfitNotice,
                                onError = ::showOutfitError,
                            )
                        } catch (e: kotlinx.coroutines.CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            showOutfitError(
                                e.toUserFacingError(
                                    ctx,
                                    fallbackMessage = removeFailedFallback,
                                ),
                            )
                        }
                    }
                },
                trailingContent = if (activeOutfitOperationFolderId == outfitFolderId) {
                    {
                        val busyFolderName = tabContext.actionFolder?.name ?: folderFallbackName
                        CrystalLoader(
                            modifier = Modifier
                                .size(16.dp)
                                .linkpointPoliteStatus("Updating $busyFolderName…")
                                .testTag("inventory_folder_outfit_busy"),
                            variant = CrystalLoaderVariant.Inline,
                            contentDescription = null,
                        )
                    }
                } else {
                    null
                },
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            )
        }
        val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
        val activeAgentId = host.session.selfId
        val isWornBrowseView = filterState.tab == InventoryTab.WORN && filterQuery.isBlank()
        val clipboardTargetFolderId = tabContext.actionFolderId?.takeIf {
            isWornBrowseView || (!visible.isGlobalSearch && !visible.isRecentView)
        }
        val clipboardProjection = InventoryClipboardPolicy.project(
            state = inv,
            clipboard = inventoryClipboard,
            targetFolderId = clipboardTargetFolderId,
            activeGridCacheKey = activeGridCacheKey,
            activeAgentId = activeAgentId,
        )
        if (clipboardProjection.isVisible) {
            val clipboardTargetFolder = clipboardProjection.targetFolder
            InventoryClipboardBar(
                projection = clipboardProjection,
                pasteEnabled = isConnected && !mutationBusy,
                clearEnabled = !mutationBusy,
                onPaste = {
                    if (isConnected && !mutationBusy && clipboardTargetFolder != null) {
                        onPasteClipboard(clipboardTargetFolder)
                    }
                },
                onPasteAsLink = {
                    if (isConnected && !mutationBusy && clipboardTargetFolder != null) {
                        onPasteClipboardAsLink(clipboardTargetFolder)
                    }
                },
                onClear = {
                    if (!mutationBusy) {
                        onClearClipboard()
                    }
                },
                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
            )
        }
        if (showSearchAndUtility && showDivider) {
            ThemedHorizontalDivider(
                modifier = Modifier.padding(top = LocalLinkpointDensity.current.microSpacing),
            )
        }
        outfitNotice?.let { note ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.menuItemHorizontalPadding, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = note,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.weight(1f).linkpointPoliteStatus(),
                )
                ThemedButton(onClick = { outfitNotice = null }, variant = ThemedButtonVariant.TEXT) { Text(stringResource(FeatureInventoryR.string.social_info_dismiss)) }
            }
        }
        if (visible.folders.isNotEmpty() || items.isNotEmpty() || loading) {
            error?.let { errText ->
                Column(Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing)) {
                    Text(
                        text = errText,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    if (canRetryInventoryLoad) {
                        ThemedButton(
                            onClick = onRetryInventoryLoad,
                            modifier = Modifier.align(Alignment.End).testTag("inventory_retry_load"),
                            variant = ThemedButtonVariant.TEXT,
                        ) { Text(stringResource(UiComponentsR.string.action_retry)) }
                    }
                }
            }
        }
        if (bulkFailureDetails.isNotEmpty()) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.microSpacing)
                    .testTag("inventory_bulk_error_banner"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_bulk_errors_heading),
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.labelMedium,
                        modifier = Modifier
                            .weight(1f)
                            .semantics { liveRegion = LiveRegionMode.Polite },
                    )
                    ThemedButton(
                        onClick = { bulkFailureDetails = emptyList() },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("inventory_bulk_error_dismiss"),
                    ) {
                        Text(stringResource(FeatureInventoryR.string.social_info_dismiss))
                    }
                }
                bulkFailureDetails.take(5).forEach { reason ->
                    Text(
                        text = reason,
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
        }
    }
}

/**
 * Shared error-accented inline Trash status banner shown above the Trash item list in both
 * Classic and Pip-Boy Inventory views. Displays the live Trash descendant count alongside a
 * danger-styled `Empty Trash` button that disables when Trash is empty or a mutation is running.
 */
@Composable
fun InventoryTrashStatusBanner(
    trashDescendantCount: Int,
    mutationBusy: Boolean,
    onEmptyTrash: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val statusText = if (trashDescendantCount > 0) {
        pluralStringResource(
            FeatureInventoryR.plurals.inventory_trash_item_count,
            trashDescendantCount,
            trashDescendantCount,
        )
    } else {
        stringResource(FeatureInventoryR.string.inventory_trash_empty_label)
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        containerColor = cs.surfaceContainerHigh,
        borderColor = cs.error,
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("inventory_trash_status_banner"),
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
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .linkpointPoliteStatus(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Trash,
                    contentDescription = null,
                    tint = contentCs.error,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.titleSmall,
                    color = contentCs.onSurface,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("inventory_trash_count_label"),
                )
            }
            ThemedButton(
                onClick = onEmptyTrash,
                enabled = trashDescendantCount > 0 && !mutationBusy,
                colors = ButtonDefaults.buttonColors(
                    containerColor = contentCs.error,
                    contentColor = contentCs.onError,
                ),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("inventory_empty_trash"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Trash,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(LocalLinkpointDensity.current.compactSpacing))
                Text(
                    text = stringResource(FeatureInventoryR.string.social_info_empty_trash_2),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
