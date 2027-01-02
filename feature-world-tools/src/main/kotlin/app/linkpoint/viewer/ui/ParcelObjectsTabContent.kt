package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.model.ParcelObjectOwner
import java.util.UUID
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
fun ParcelAdminScreenState.ObjectsTabContent(
    p: ParcelInfo,
    activeDraft: ParcelEditDraft,
    canManage: Boolean,
    isConnected: Boolean,
    objectOwners: List<ParcelObjectOwner>,
    knownNames: Map<UUID, String>,
    landResourcesController: ParcelLandResourcesUiController,
) {
    val activeHighlight by host.session.parcelObjectHighlight.collectAsStateWithLifecycle()
    val ownerHighlightLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_owner_label)
    val othersHighlightLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_others_label)
    val groupHighlightLabel = stringResource(FeatureWorldToolsR.string.settings_parcel_admin_highlight_group_label)
    val highlightSelectedOwners: (Set<UUID>) -> Unit = { ownerIds ->
        if (canManage && ownerIds.isNotEmpty()) {
            val selectedList = ownerIds.toList()
            val matchingOwners = objectOwners.filter { it.ownerId in ownerIds }
            val primTotal = matchingOwners.sumOf { it.count }.takeIf { it > 0 }
            val countLabel = ctx.resources.getQuantityString(
                FeatureWorldToolsR.plurals.settings_parcel_admin_highlight_selected_label,
                selectedList.size,
                selectedList.size,
            )
            val label = if (selectedList.size == 1) {
                val onlyOwner = matchingOwners.firstOrNull()
                if (onlyOwner != null) {
                    resolveResidentDisplayName(
                        onlyOwner.name,
                        if (!onlyOwner.isGroupOwned) knownNames[onlyOwner.ownerId] else null,
                    )
                } else {
                    countLabel
                }
            } else {
                countLabel
            }
            highlightParcelObjects(
                returnType = app.linkpoint.core.model.ParcelReturnType.LIST,
                ownerIds = selectedList,
                label = label,
                primCount = primTotal,
            )
        }
    }
    ParcelObjectsSection(
        parcel = p,
        host = host,
        canManage = canManage,
        saving = saving,
        savingAutoReturn = savingAction == ParcelSaveAction.AUTO_RETURN,
        autoReturnText = activeDraft.autoReturnText,
        autoReturnError = autoReturnError,
        onAutoReturnTextChange = {
            if (canManage) {
                draft = activeDraft.withAutoReturnText(it)
                autoReturnError = null
            }
        },
        onApplyAutoReturn = { applyAutoReturnTimer() },
        objectOwners = objectOwners,
        knownNames = knownNames,
        selectedOwnerIds = selectedOwnerIds,
        onToggleOwner = { ownerId, checked ->
            if (canManage) {
                val nextSelected =
                    if (checked) {
                        selectedOwnerIds + ownerId
                    } else {
                        selectedOwnerIds - ownerId
                    }
                selectedOwnerIds = nextSelected
                if (isConnected) {
                    if (nextSelected.isNotEmpty()) {
                        highlightSelectedOwners(nextSelected)
                    } else if (activeHighlight?.returnType == app.linkpoint.core.model.ParcelReturnType.LIST) {
                        host.session.clearParcelObjectHighlight()
                    }
                }
            }
        },
        onRefreshOwners = {
            requestParcelRefresh { host.session.requestParcelObjectOwners() }
        },
        onRequestReturnSelected = {
            if (canManage && selectedOwnerIds.isNotEmpty()) {
                highlightSelectedOwners(selectedOwnerIds)
                pendingReturnSelectedIds = selectedOwnerIds.toList()
            }
        },
        onRequestReturnOthers = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.OTHER,
                    label = othersHighlightLabel,
                )
            }
            pendingReturnType = 8L
        },
        onRequestReturnGroup = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.GROUP,
                    label = groupHighlightLabel,
                )
            }
            pendingReturnType = 4L
        },
        showScriptInfo = landResourcesController.showScriptInfo,
        onToggleScriptInfo = landResourcesController::toggleScriptInfo,
        landResourcesState = landResourcesController.state,
        onRefreshScriptInfo = landResourcesController.refresh,
        onOpenBudgetInspector = { showBudgetInspector = true },
        activeHighlight = activeHighlight,
        onToggleHighlightOwner = { owner ->
            if (canManage) {
                val label = resolveResidentDisplayName(
                    owner.name,
                    if (!owner.isGroupOwned) knownNames[owner.ownerId] else null,
                )
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.LIST,
                    ownerIds = listOf(owner.ownerId),
                    label = label,
                    primCount = owner.count,
                )
            }
        },
        onHighlightSelected = { highlightSelectedOwners(selectedOwnerIds) },
        onShowOwner = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.OWNER,
                    label = ownerHighlightLabel,
                )
            }
        },
        onShowOthers = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.OTHER,
                    label = othersHighlightLabel,
                )
            }
        },
        onShowGroup = {
            if (canManage) {
                highlightParcelObjects(
                    returnType = app.linkpoint.core.model.ParcelReturnType.GROUP,
                    label = groupHighlightLabel,
                )
            }
        },
        onClearHighlight = { host.session.clearParcelObjectHighlight() },
    )
}
