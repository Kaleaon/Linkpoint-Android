package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.scene.AreaSearchItem
import app.linkpoint.core.scene.PickHit
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import kotlinx.coroutines.delay
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AreaSearchDialogsHost(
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
        if (pending.action == AreaSearchBulkAction.BUY) {
            AreaSearchObjectBuyHost(
                host = host,
                pending = pending,
                resolvedActions = resolvedActions,
                commerceRlva = commerceRlva,
                disconnectedMsg = disconnectedMsg,
                onDismiss = onClearPendingBulkAction,
                onBulkActionStatus = onBulkActionStatus,
            )
        } else {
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
                                        FeatureWorldToolsR.plurals.world_area_search_bulk_status_returned,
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
                                        FeatureWorldToolsR.plurals.world_area_search_bulk_status_deleted,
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
                                        FeatureWorldToolsR.plurals.world_area_search_bulk_status_took,
                                        completedIds.size,
                                        completedIds.size,
                                    )
                                },
                            )
                        }

                        AreaSearchBulkAction.BUY -> Unit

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
                                    FeatureWorldToolsR.plurals.world_area_search_bulk_status_blacklisted,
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
                                        FeatureWorldToolsR.plurals.world_area_search_bulk_status_muted,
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
    }

    editStudioLocalIds?.let { ids ->
        val primaryObj = ids.firstOrNull()?.let { session.scene.get(it) }
        ThemedBottomSheet(
            onDismissRequest = { onEditStudioLocalIdsChange(null) },
            title = stringResource(FeatureWorldToolsR.string.world_area_search_build_studio_title),
            onClose = { onEditStudioLocalIdsChange(null) },
            scrollableBody = false,
            compactHeightScrollAdaptive = true,
            modifier = Modifier.testTag("area_search_build_studio_sheet"),
            archetype = AREA_SEARCH_BUILD_STUDIO_SHEET_ARCHETYPE,
        ) {
            FeatureWorldToolsHostBridge.modals.BuildStudioSheet(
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

@Composable
private fun AreaSearchObjectBuyHost(
    host: ViewerHost,
    pending: PendingAreaSearchBulkAction,
    resolvedActions: AreaSearchActionCallbacks,
    commerceRlva: WorldCommerceRlvaUiState,
    disconnectedMsg: String,
    onDismiss: () -> Unit,
    onBulkActionStatus: (String?) -> Unit,
) {
    val session = host.session
    val item = remember(pending, session.selfId) {
        filterActionableAreaSearchTargets(pending.targets, session.selfId).firstOrNull()
    }
    val objectProperties by session.objectProperties.collectAsStateWithLifecycle()
    val buyProps = item?.let { target ->
        resolvedActions.inspectLookupOverride?.invoke(target.localId, target.fullId)
            ?: target.fullId?.let { objectProperties[it] }
            ?: session.objectPropertiesFor(target.localId, target.fullId)
    }
    val saleDetailsFailedMsg = item?.let {
        stringResource(FeatureWorldToolsR.string.world_quick_buy_sale_details_failed, it.name)
    }
    val notForSaleMsg = item?.let {
        stringResource(FeatureWorldToolsR.string.world_quick_buy_not_for_sale, it.name)
    }
    val rlvaBuyBlockedFallback = stringResource(FeatureWorldToolsR.string.core_notice_rlva_buy_restricted)

    LaunchedEffect(pending, item, buyProps, commerceRlva.buyBlockedByRlva) {
        if (item == null) {
            onDismiss()
            return@LaunchedEffect
        }
        if (!resolvedActions.isConnected()) {
            onBulkActionStatus(disconnectedMsg)
            onDismiss()
            return@LaunchedEffect
        }
        if (commerceRlva.buyBlockedByRlva) {
            onBulkActionStatus(commerceRlva.buyBlockedMessage ?: rlvaBuyBlockedFallback)
            onDismiss()
            return@LaunchedEffect
        }
        if (buyProps == null) {
            resolvedActions.onRequestObjectProperties(item.localId, item.fullId, true)
            delay(5_000L)
            onBulkActionStatus(saleDetailsFailedMsg)
            onDismiss()
        } else if (!buyProps.isForSale) {
            onBulkActionStatus(notForSaleMsg)
            onDismiss()
        }
    }

    if (item != null && resolvedActions.isConnected() && !commerceRlva.buyBlockedByRlva && buyProps != null && buyProps.isForSale) {
        ObjectBuySheet(
            host = host,
            localId = item.localId,
            props = buyProps,
            displayName = item.name,
            onDismiss = onDismiss,
            onPurchased = { message ->
                val hopState = host.hopItineraryController.state.value
                val activeItinerary = hopState.activeItinerary
                val activeStop = hopState.activeDisplayStop
                if (activeItinerary != null &&
                    activeStop != null &&
                    matchesActiveHuntStop(item.name, buyProps.salePrice, activeStop)
                ) {
                    host.hopItineraryController.markStopPrizeClaimed(
                        itineraryId = activeItinerary.id,
                        stopId = activeStop.id,
                        claimed = true,
                    )
                }
                onBulkActionStatus(message)
            },
        )
    }
}
