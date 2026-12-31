package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.data.HudToolbarDisplayMode
import app.linkpoint.viewer.data.HudToolbarDockEdge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

/**
 * Long-press context menu for any HUD toolbar button, matching Second Life Viewer's
 * `menu_toolbars.xml` (Remove this button, Toolbar buttons..., Icons and labels, Icons only).
 */
@Composable
fun HudToolbarButtonContextMenu(
    expanded: Boolean,
    edge: HudToolbarDockEdge,
    actionId: String,
    currentDisplayMode: HudToolbarDisplayMode,
    onDismiss: () -> Unit,
    onRemoveButton: () -> Unit,
    onOpenToolbarButtons: () -> Unit,
    onSelectDisplayMode: (HudToolbarDisplayMode) -> Unit,
) {
    ThemedDropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismiss,
        modifier = Modifier.testTag("hud_toolbar_context_menu_${edge.key}_$actionId"),
    ) {
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureWorldToolsR.string.hud_toolbar_menu_remove_button)) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onRemoveButton()
            },
            modifier = Modifier.testTag("hud_toolbar_menu_remove_${edge.key}_$actionId"),
        )
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureWorldToolsR.string.hud_toolbar_menu_toolbar_buttons)) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Nav.TilesGrid,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            onClick = {
                onDismiss()
                onOpenToolbarButtons()
            },
            modifier = Modifier.testTag("hud_toolbar_menu_customize_${edge.key}_$actionId"),
        )
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureWorldToolsR.string.hud_toolbar_menu_icons_and_labels)) },
            leadingIcon = {
                if (currentDisplayMode == HudToolbarDisplayMode.ICONS_AND_LABELS) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
            selected = currentDisplayMode == HudToolbarDisplayMode.ICONS_AND_LABELS,
            onClick = {
                onDismiss()
                onSelectDisplayMode(HudToolbarDisplayMode.ICONS_AND_LABELS)
            },
            modifier = Modifier.testTag("hud_toolbar_menu_icons_and_labels_${edge.key}_$actionId"),
        )
        ThemedDropdownMenuItem(
            text = { Text(stringResource(FeatureWorldToolsR.string.hud_toolbar_menu_icons_only)) },
            leadingIcon = {
                if (currentDisplayMode == HudToolbarDisplayMode.ICONS_ONLY) {
                    Icon(
                        imageVector = LinkpointIcons.Status.Confirm,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
            },
            selected = currentDisplayMode == HudToolbarDisplayMode.ICONS_ONLY,
            onClick = {
                onDismiss()
                onSelectDisplayMode(HudToolbarDisplayMode.ICONS_ONLY)
            },
            modifier = Modifier.testTag("hud_toolbar_menu_icons_only_${edge.key}_$actionId"),
        )
    }
}
