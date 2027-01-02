package app.linkpoint.viewer.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import app.linkpoint.core.model.ObjectInspectInfo
import app.linkpoint.core.scene.PickHit
import app.linkpoint.core.scene.SimObject
import app.linkpoint.viewer.UnpackProgressState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import java.util.UUID

@Composable
fun WorldActionSheetInlineDrawersAndStatus(
    host: ViewerHost,
    hit: PickHit,
    buyHit: PickHit,
    buyProps: ObjectInspectInfo?,
    worldActionRoot: SimObject,
    knownNames: Map<UUID, String>,
    displayName: String,
    unnamedObjectLabel: String,
    commerceRlva: WorldCommerceRlvaUiState,
    rlvaAllowsEdit: Boolean,
    showWorldInventoryActions: Boolean,
    disconnectedMsg: String,
    unpackProgress: UnpackProgressState,
    uiState: WorldActionSheetUiState,
    onDismiss: () -> Unit,
) {
    val session = host.session
    val cs = MaterialTheme.colorScheme
    val obj = hit.obj

    // Dedicated purchase preview modal
    if (uiState.showBuyConfirm && buyProps != null && !hit.isAvatar && commerceRlva.canBuy) {
        val buyDisplayName = if (buyHit.obj.localId == hit.obj.localId) {
            displayName
        } else {
            resolveObjectDisplayName(buyHit.obj, buyProps, knownNames, fallbackLabel = unnamedObjectLabel)
        }
        ObjectBuySheet(
            host = host,
            hit = buyHit,
            props = buyProps,
            displayName = buyDisplayName,
            onDismiss = { uiState.showBuyConfirm = false },
            onPurchased = { msg ->
                uiState.statusMsg = msg
                uiState.showBuyConfirm = false
            },
        )
    }

    if (uiState.showBackupObjectDialog && !hit.isAvatar) {
        FeatureWorldToolsHostBridge.modals.ObjectBackupExportDialog(
            session = session,
            targetLocalId = worldActionRoot.localId,
            fallbackName = displayName,
            onDismiss = { uiState.showBackupObjectDialog = false },
            onStatus = { msg, _ ->
                uiState.statusMsg = msg
            },
            deviceTierDefaults = host.prefs.deviceTierDefaults,
            legacyMaterialFetcher = host.legacyMaterials,
        )
    }

    // Inline Delete confirmation drawer
    if (uiState.showDeleteConfirm && !hit.isAvatar && showWorldInventoryActions) {
        WorldActionInlineDeleteConfirmDrawer(
            session = session,
            worldActionRoot = worldActionRoot,
            displayName = displayName,
            rlvaAllowsEdit = rlvaAllowsEdit,
            disconnectedMsg = disconnectedMsg,
            onStatus = { uiState.statusMsg = it },
            onCancel = { uiState.showDeleteConfirm = false },
            onRequestPermanentDelete = { uiState.showPermanentDeleteDialog = true },
            onDismissSheet = onDismiss,
        )
    }

    // Inline Object Name & Description edit section
    if (uiState.showEdit && !hit.isAvatar) {
        WorldActionInlineNameDescEditor(
            host = host,
            session = session,
            obj = obj,
            editName = uiState.editName,
            onEditNameChange = { uiState.editName = it },
            editDesc = uiState.editDesc,
            onEditDescChange = { uiState.editDesc = it },
            rlvaAllowsEdit = rlvaAllowsEdit,
            disconnectedMsg = disconnectedMsg,
            onStatus = { uiState.statusMsg = it },
            onSaved = { uiState.showEdit = false },
        )
    }

    uiState.statusMsg?.let {
        val isUnpackAlert = uiState.trackingUnpack && (
            it == (unpackProgress as? UnpackProgressState.Error)?.reason?.asString() ||
                it == (unpackProgress as? UnpackProgressState.Unconfirmed)?.reason?.asString() ||
                (
                    (unpackProgress as? UnpackProgressState.Done)?.wearWarning != null &&
                        it == worldActionUnpackStatusMessage(unpackProgress)?.asString()
                    )
            )
        Text(
            text = it,
            style = MaterialTheme.typography.labelMedium,
            color = if (isUnpackAlert) cs.error else cs.primary,
            modifier = Modifier.linkpointPoliteStatus().testTag("world_action_status"),
        )
    }
}
