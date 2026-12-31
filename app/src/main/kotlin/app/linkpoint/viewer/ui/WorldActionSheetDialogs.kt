package app.linkpoint.viewer.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun WorldActionSheetDialogs(
    host: ViewerHost,
    hit: PickHit,
    attachRoot: SimObject?,
    worldActionRoot: SimObject,
    displayName: String,
    disconnectedMsg: String,
    isConnected: Boolean,
    isOutfitMutationBusy: Boolean,
    rlvaAllowsEdit: Boolean,
    rlvaAllowsRez: Boolean,
    showWorldInventoryActions: Boolean,
    selfAttachmentRevision: Long,
    uiState: WorldActionSheetUiState,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val context = LocalContext.current

    WorldActionConfirmationDialogs(
        session = session,
        worldActionRoot = worldActionRoot,
        isAvatar = hit.isAvatar,
        showWorldInventoryActions = showWorldInventoryActions,
        rlvaAllowsEdit = rlvaAllowsEdit,
        isConnected = isConnected,
        displayName = displayName,
        disconnectedMsg = disconnectedMsg,
        pendingFreezeTarget = uiState.pendingFreezeTarget,
        onDismissFreezeTarget = { uiState.pendingFreezeTarget = null },
        pendingEjectTarget = uiState.pendingEjectTarget,
        onDismissEjectTarget = { uiState.pendingEjectTarget = null },
        showPermanentDeleteDialog = uiState.showPermanentDeleteDialog,
        onDismissPermanentDeleteDialog = { uiState.showPermanentDeleteDialog = false },
        showReturnConfirmDialog = uiState.showReturnConfirmDialog,
        onDismissReturnConfirmDialog = { uiState.showReturnConfirmDialog = false },
        onStatus = { uiState.statusMsg = it },
        onDismissSheet = onDismiss,
    )

    if (uiState.showDropHudConfirm && attachRoot != null) {
        val canConfirmDropHud = remember(
            isConnected,
            isOutfitMutationBusy,
            rlvaAllowsRez,
            attachRoot,
            selfAttachmentRevision,
        ) {
            val selfLocalId = session.selfId?.let { session.scene.findByFullId(it)?.localId }
            val liveAttachRoot = session.scene.get(attachRoot.localId)
            isConnected &&
                !isOutfitMutationBusy &&
                rlvaAllowsRez &&
                isLocalWornAttachment(liveAttachRoot, selfLocalId) &&
                liveAttachRoot?.isTemporaryOnRez != true
        }
        DropHudConfirmDialog(
            hudName = displayName,
            confirmEnabled = canConfirmDropHud,
            confirmTestTag = "world_action_drop_hud_confirm",
            cancelTestTag = "world_action_drop_hud_cancel",
            onConfirm = {
                uiState.showDropHudConfirm = false
                val result = session.dropWornObjectResult(attachRoot.localId)
                uiState.statusMsg = InventoryActionLogic.formatOutfitActionResult(context, result) {
                    context.getString(UiComponentsR.string.world_hud_status_drop_requested, displayName)
                }
            },
            onDismiss = { uiState.showDropHudConfirm = false },
        )
    }

    WorldActionDerenderConfirmDialog(
        pendingDerenderPermTarget = uiState.pendingDerenderPermTarget,
        displayName = displayName,
        onConfirm = { derenderId, blacklistType ->
            uiState.pendingDerenderPermTarget = null
            if (host.derenderPermanent(derenderId, displayName, blacklistType)) onDismiss()
        },
        onDismiss = { uiState.pendingDerenderPermTarget = null },
    )

    WorldActionTeleportPromptHost(host, uiState.pendingTeleportPrompt, disconnectedMsg, { uiState.statusMsg = it }) { uiState.pendingTeleportPrompt = null }
}
