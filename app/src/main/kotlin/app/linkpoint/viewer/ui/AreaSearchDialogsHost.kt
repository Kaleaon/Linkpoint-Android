package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import app.linkpoint.core.model.BuyObjectResult
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AreaSearchDialogsHost(
    host: ViewerHost,
    resolvedActions: AreaSearchActionCallbacks,
    showFilterSheet: Boolean,
    filterDraft: AreaSearchFilterDraft,
    includeObjects: Boolean,
    effectiveIncludeAvatars: Boolean,
    onlyHoverText: Boolean,
    onlyLights: Boolean,
    freezeOrder: Boolean,
    selectedRange: AreaSearchRange,
    canShowNearby: Boolean,
    canShowWorldHoverText: Boolean,
    pendingBulkAction: PendingAreaSearchBulkAction?,
    editStudioLocalIds: List<Long>?,
    showInlineInspect: Boolean,
    detailsHit: PickHit?,
    commerceRlva: WorldCommerceRlvaUiState,
    disconnectedMsg: String,
    onToggleIncludeObjects: () -> Unit,
    onToggleIncludeAvatars: () -> Unit,
    onToggleOnlyHoverText: () -> Unit,
    onToggleOnlyLights: () -> Unit,
    onToggleFreezeOrder: () -> Unit,
    onSelectRange: (AreaSearchRange) -> Unit,
    onApplyFilterDraft: (AreaSearchFilterDraft) -> Unit,
    onResetAllFilters: () -> Unit,
    onDismissFilterSheet: () -> Unit,
    onClearPendingBulkAction: () -> Unit,
    onPruneSelectedIds: (Set<Long>) -> Unit,
    onBulkActionStatus: (String?) -> Unit,
    onEditStudioLocalIdsChange: (List<Long>?) -> Unit,
    onDismissDetailsHit: () -> Unit,
) {
    val session = host.session
    val scope = rememberCoroutineScope()
    val context = LocalContext.current
    val resources = context.resources

    if (showFilterSheet) {
        AreaSearchFilterSheet(
            host = host,
            initialDraft = filterDraft,
            includeObjects = includeObjects,
            includeAvatars = effectiveIncludeAvatars,
            onlyHoverText = canShowWorldHoverText && onlyHoverText,
            onlyLights = onlyLights,
            freezeOrder = freezeOrder,
            selectedRange = selectedRange,
            canShowNearby = canShowNearby,
            canShowHoverText = canShowWorldHoverText,
            onToggleIncludeObjects = onToggleIncludeObjects,
            onToggleIncludeAvatars = onToggleIncludeAvatars,
            onToggleOnlyHoverText = onToggleOnlyHoverText,
            onToggleOnlyLights = onToggleOnlyLights,
            onToggleFreezeOrder = onToggleFreezeOrder,
            onSelectRange = onSelectRange,
            onApply = onApplyFilterDraft,
            onReset = onResetAllFilters,
            onDismiss = onDismissFilterSheet,
        )
    }

    pendingBulkAction?.let { pending ->
        AreaSearchBulkConfirmDialog(
            pending = pending,
            onConfirm = {
                val targets = filterActionableAreaSearchTargets(pending.targets, session.selfId)
                onClearPendingBulkAction()
                if (!resolvedActions.isConnected()) {
                    onBulkActionStatus(disconnectedMsg)
                    return@AreaSearchBulkConfirmDialog
                }
                if (targets.isEmpty()) return@AreaSearchBulkConfirmDialog
                fun executeConnectedPerTarget(
                    action: (AreaSearchItem) -> Boolean,
                ): Pair<Set<Long>, Boolean> {
                    val completedIds = mutableSetOf<Long>()
                    for (target in targets) {
                        if (!resolvedActions.isConnected()) {
                            return completedIds to true
                        }
                        try {
                            if (action(target)) {
                                val _ = completedIds.add(target.localId)
                            }
                        } catch (_: IllegalStateException) {
                            return completedIds to true
                        }
                    }
                    return completedIds to false
                }
                when (pending.action) {
                    AreaSearchBulkAction.RETURN -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onReturnObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_returned,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }

                    AreaSearchBulkAction.DELETE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onDeleteObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_deleted,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }

                    AreaSearchBulkAction.TAKE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            resolvedActions.onTakeObject(target.localId)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_took,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }

                    AreaSearchBulkAction.BUY -> {
                        if (commerceRlva.buyBlockedByRlva) {
                            onBulkActionStatus(commerceRlva.buyBlockedMessage)
                            return@AreaSearchBulkConfirmDialog
                        }
                        val item = targets.first()
                        val _ = scope.launch {
                            if (!resolvedActions.isConnected()) {
                                onBulkActionStatus(disconnectedMsg)
                                return@launch
                            }
                            onBulkActionStatus(
                                try {
                                    when (val result = resolvedActions.onBuyObject(item)) {
                                        is BuyObjectResult.Sent -> resources.getString(
                                            R.string.commerce_area_search_bulk_status_purchased,
                                            item.name,
                                            LocaleFormatters.formatLinden(item.salePrice),
                                        )

                                        is BuyObjectResult.InsufficientBalance -> resources.getString(
                                            R.string.commerce_object_buy_insufficient_balance,
                                            LocaleFormatters.formatLinden(result.price),
                                            LocaleFormatters.formatLinden(result.balance),
                                        )

                                        is BuyObjectResult.InvalidSale -> result.formatLocalized(context)

                                        is BuyObjectResult.BlockedByRlva -> result.typedReason.formatLocalized(context)

                                        BuyObjectResult.Disconnected -> disconnectedMsg
                                    }
                                } catch (_: IllegalStateException) {
                                    disconnectedMsg
                                },
                            )
                        }
                    }

                    AreaSearchBulkAction.BLACKLIST -> {
                        var count = 0
                        for (target in targets) {
                            val fid = target.fullId ?: continue
                            if (resolvedActions.onBlacklistObject(fid, target.name)) {
                                count++
                            }
                        }
                        onPruneSelectedIds(targets.map { it.localId }.toSet())
                        onBulkActionStatus(
                            resources.getQuantityString(
                                R.plurals.world_area_search_bulk_status_blacklisted,
                                count,
                                count,
                            ),
                        )
                    }

                    AreaSearchBulkAction.MUTE -> {
                        val (completedIds, disconnected) = executeConnectedPerTarget { target ->
                            val fid = target.fullId ?: return@executeConnectedPerTarget false
                            resolvedActions.onMuteObject(fid, target.name)
                            true
                        }
                        if (completedIds.isNotEmpty()) {
                            onPruneSelectedIds(completedIds)
                        }
                        onBulkActionStatus(
                            if (disconnected) {
                                disconnectedMsg
                            } else {
                                resources.getQuantityString(
                                    R.plurals.world_area_search_bulk_status_muted,
                                    completedIds.size,
                                    completedIds.size,
                                )
                            },
                        )
                    }
                }
            },
            onDismiss = onClearPendingBulkAction,
        )
    }

    editStudioLocalIds?.let { ids ->
        val primaryObj = ids.firstOrNull()?.let { session.scene.get(it) }
        ThemedBottomSheet(
            onDismissRequest = { onEditStudioLocalIdsChange(null) },
            title = stringResource(R.string.world_area_search_build_studio_title),
            onClose = { onEditStudioLocalIdsChange(null) },
            scrollableBody = false,
            compactHeightScrollAdaptive = false,
            modifier = Modifier.testTag("area_search_build_studio_sheet"),
            archetype = AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE,
        ) {
            BuildStudioSheet(
                host = host,
                selectedObject = primaryObj,
                initialTab = BuildStudioTab.OBJECT,
                multiSelectEnabled = ids.size > 1,
                selectedLocalIds = ids,
                onLinkSelected = {
                    val distinct = ids.distinct()
                    if (distinct.size >= 2) {
                        onEditStudioLocalIdsChange(listOf(distinct.last()))
                    }
                },
                onClearMultiSelect = { onEditStudioLocalIdsChange(ids.take(1)) },
                onClose = { onEditStudioLocalIdsChange(null) },
                embeddedInSheet = true,
                includePanelChrome = false,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("area_search_build_studio_content"),
            )
        }
    }

    if (!showInlineInspect) {
        detailsHit?.let { hit ->
            ObjectDetailsDialog(host = host, hit = hit, onDismiss = onDismissDetailsHit)
        }
    }
}
