package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.SafeListItem
import java.util.UUID

@Composable
internal fun InventoryActionGestureSection(
    resolved: InventoryItem,
    targetId: UUID,
    inv: InventoryState,
    host: ViewerHost,
    uiState: InventoryActionSheetUiState,
    onDismiss: () -> Unit,
    onEditGesture: (InventoryItem) -> Unit,
    onOutfitNotice: (String) -> Unit,
) {
    if (uiState.caps.canUseItemActions) {
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_edit_gesture"))) },
            supportingContent = {
                Text(
                    if (inv.isLibraryItem(resolved) || !resolved.canModify) {
                        stringResource(FeatureInventoryR.string.social_info_edit_gesture_readonly_desc)
                    } else {
                        stringResource(FeatureInventoryR.string.social_info_edit_gesture_desc)
                    },
                )
            },
            leadingContent = { Icon(LinkpointIcons.Action.Edit, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_edit_gesture"),
            role = Role.Button,
            onClick = { onEditGesture(resolved) },
        )
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_play_gesture"))) },
            leadingContent = { Icon(LinkpointIcons.Avatar.Animation, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            role = Role.Button,
            onClick = {
                onDismiss()
                runCatching { host.session.playGestureItem(resolved) }
                    .onFailure { onOutfitNotice(it.toUserFacingError(uiState.sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline"))) }
            },
        )
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.social_info_activate_gesture)) },
            leadingContent = { Icon(LinkpointIcons.Action.AddCircleOutline, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            role = Role.Button,
            onClick = {
                onDismiss()
                runCatching { host.session.activateGesture(resolved) }
                    .onFailure { onOutfitNotice(it.toUserFacingError(uiState.sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline"))) }
            },
        )
    }
    if (uiState.caps.canUseItemActions || uiState.isActiveGesture) {
        SafeListItem(
            headlineContent = {
                Text(
                    text = stringResource(FeatureInventoryR.string.social_info_deactivate_gesture),
                    color = if (uiState.isActiveGesture) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurface
                    },
                    fontWeight = if (uiState.isActiveGesture) FontWeight.Medium else FontWeight.Normal,
                )
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.RemoveCircle,
                    contentDescription = null,
                    tint = if (uiState.isActiveGesture) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            },
            containerColor = if (uiState.isActiveGesture) {
                MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
            } else {
                Color.Transparent
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_deactivate_gesture"),
            role = Role.Button,
            onClick = {
                onDismiss()
                runCatching { host.session.deactivateGesture(targetId) }
                    .onFailure { onOutfitNotice(it.toUserFacingError(uiState.sheetCtx, fallbackResId = ViewerResourceBridge.stringResByName("core_error_offline"))) }
            },
        )
    }
}
