package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.isCompactActionBarSpace
import app.linkpoint.feature.worldtools.R as FeatureWorldToolsR

@Composable
internal fun EepEditorPinnedFooter(
    working: Boolean,
    canApplyParcel: Boolean,
    onRequestApplyParcel: () -> Unit,
    onRequestApplyRegion: () -> Unit,
    onLoadInventory: () -> Unit,
    onOpenSaveDialog: () -> Unit,
    onRevert: () -> Unit,
) {
    var overflowExpanded by remember { mutableStateOf(false) }
    LaunchedEffect(working) {
        if (working) {
            overflowExpanded = false
        }
    }
    val spacing = LocalLinkpointLook.current.densityTokens.compactSpacing
    val overflowTrigger: @Composable () -> Unit = {
        Box {
            ThemedIconButton(
                onClick = { overflowExpanded = true },
                enabled = !working,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("eep_footer_overflow_button"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.MoreVertical,
                    contentDescription = stringResource(FeatureWorldToolsR.string.region_tracker_more_options),
                )
            }
            ThemedDropdownMenu(
                expanded = overflowExpanded,
                onDismissRequest = { overflowExpanded = false },
                modifier = Modifier.testTag("eep_footer_overflow_menu"),
            ) {
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_apply_to_parcel)) },
                    leadingIcon = { Icon(LinkpointIcons.World.LandmarkPin, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working && canApplyParcel,
                    onClick = {
                        overflowExpanded = false
                        onRequestApplyParcel()
                    },
                    modifier = Modifier.testTag("eep_apply_parcel"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_apply_to_region)) },
                    leadingIcon = { Icon(LinkpointIcons.World.PublicGlobe, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onRequestApplyRegion()
                    },
                    modifier = Modifier.testTag("eep_apply_region"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_load_from_inventory)) },
                    leadingIcon = { Icon(LinkpointIcons.Inventory.FolderOpen, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onLoadInventory()
                    },
                    modifier = Modifier.testTag("eep_load_inventory_button"),
                )
                ThemedDropdownMenuItem(
                    text = { Text(stringResource(FeatureWorldToolsR.string.world_eep_editor_revert)) },
                    leadingIcon = { Icon(LinkpointIcons.Action.ResetUndo, contentDescription = null, modifier = Modifier.size(18.dp)) },
                    enabled = !working,
                    onClick = {
                        overflowExpanded = false
                        onRevert()
                    },
                    modifier = Modifier.testTag("eep_revert_local"),
                )
            }
        }
    }
    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("eep_pinned_footer"),
    ) {
        val isCompact = isCompactActionBarSpace(
            maxWidth = maxWidth,
            fontScale = currentEffectiveFontScale(),
            compactWidthThreshold = 280.dp,
        )
        if (!isCompact) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(spacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedButton(
                    onClick = if (canApplyParcel) onRequestApplyParcel else onRequestApplyRegion,
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_apply_primary"),
                ) {
                    Icon(
                        imageVector = if (canApplyParcel) LinkpointIcons.World.LandmarkPin else LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                ThemedButton(
                    onClick = onOpenSaveDialog,
                    enabled = !working,
                    variant = ThemedButtonVariant.OUTLINED,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_open_save_dialog_button"),
                ) {
                    Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                overflowTrigger()
            }
        } else {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(spacing),
            ) {
                ThemedButton(
                    onClick = if (canApplyParcel) onRequestApplyParcel else onRequestApplyRegion,
                    enabled = !working,
                    variant = ThemedButtonVariant.PRIMARY,
                    contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("eep_apply_primary"),
                ) {
                    Icon(
                        imageVector = if (canApplyParcel) LinkpointIcons.World.LandmarkPin else LinkpointIcons.World.PublicGlobe,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(spacing))
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_eep_editor_confirm_apply", "Apply")),
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(spacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedButton(
                        onClick = onOpenSaveDialog,
                        enabled = !working,
                        variant = ThemedButtonVariant.OUTLINED,
                        contentPadding = LocalLinkpointDensity.current.textButtonContentPadding,
                        modifier = Modifier
                            .weight(1f)
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("eep_open_save_dialog_button"),
                    ) {
                        Icon(LinkpointIcons.Action.Save, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(spacing))
                        Text(
                            text = stringResource(ViewerResourceBridge.stringResByName("world_gesture_editor_action_save", "Save")),
                        )
                    }
                    overflowTrigger()
                }
            }
        }
    }
}
