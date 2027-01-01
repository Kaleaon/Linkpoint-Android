package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
internal fun InventoryActionSettingsSection(
    resolved: InventoryItem,
    uiState: InventoryActionSheetUiState,
    onApplySettingsLocally: (InventoryItem) -> Unit,
    onApplySettingsToParcelRequest: (InventoryItem) -> Unit,
    onOpenSettingsInEepEditor: (InventoryItem) -> Unit,
    onUseSharedEnvironment: () -> Unit,
) {
    if (!uiState.caps.canUseItemActions) return
    SafeListItem(
        headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_settings_apply_local"))) },
        supportingContent = {
            Text(
                stringResource(
                    if (uiState.envLockedByRlva) {
                        ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva")
                    } else {
                        FeatureInventoryR.string.inventory_settings_apply_local_desc
                    },
                ),
            )
        },
        leadingContent = {
            val stateTokens = rememberThemedControlStateTokens()
            Icon(
                LinkpointIcons.World.EnvironmentSun,
                contentDescription = null,
                tint = if (uiState.envLockedByRlva) {
                    stateTokens.listRowDisabledIconColor
                } else {
                    MaterialTheme.colorScheme.primary
                },
            )
        },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_settings_apply_local"),
        enabled = !uiState.envLockedByRlva,
        role = Role.Button,
        onClick = {
            onApplySettingsLocally(resolved)
        },
    )
    if (uiState.parcel != null) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_apply_parcel)) },
            supportingContent = {
                Text(
                    stringResource(
                        if (uiState.envLockedByRlva) {
                            ViewerResourceBridge.stringResByName("world_phototools_sky_env_locked_rlva")
                        } else {
                            FeatureInventoryR.string.inventory_settings_apply_parcel_desc
                        },
                    ),
                )
            },
            leadingContent = {
                val stateTokens = rememberThemedControlStateTokens()
                Icon(
                    LinkpointIcons.World.LandmarkPin,
                    contentDescription = null,
                    tint = if (uiState.envLockedByRlva) {
                        stateTokens.listRowDisabledIconColor
                    } else {
                        LocalContentColor.current
                    },
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_settings_apply_parcel"),
            enabled = !uiState.envLockedByRlva,
            role = Role.Button,
            onClick = {
                onApplySettingsToParcelRequest(resolved)
            },
        )
    }
    SafeListItem(
        headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_open_eep)) },
        supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_open_eep_desc)) },
        leadingContent = { Icon(LinkpointIcons.System.Sliders, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_settings_open_eep"),
        enabled = !uiState.envLockedByRlva,
        role = Role.Button,
        onClick = {
            onOpenSettingsInEepEditor(resolved)
        },
    )
    SafeListItem(
        headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_use_shared)) },
        supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_settings_use_shared_desc)) },
        leadingContent = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_settings_use_shared"),
        enabled = !uiState.envLockedByRlva,
        role = Role.Button,
        onClick = {
            onUseSharedEnvironment()
        },
    )
}
