package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MenuDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AccessibleControlsDefaults
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedDropdownMenu
import app.linkpoint.viewer.ui.components.ThemedDropdownMenuItem
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

enum class OutfitFolderActionBarLayout {
    /**
     * Single non-wrapping row for half-width 2-column grid cards: one primary `Wear` / `Current`
     * control paired with a 48dp overflow menu containing `Add`, `Remove`, optional `Rename`, and
     * any extra card actions.
     */
    COMPACT_WITH_OVERFLOW,

    /**
     * Inline action bar displaying `Wear` / `Current`, `Add`, `Remove`, and optional `Rename`
     * directly, plus an optional 48dp overflow menu for secondary card actions
     * (`Refresh Thumbnail`, `Delete`).
     */
    INLINE_CHIPS,
}

data class OutfitFolderOverflowAction(
    val label: String,
    val icon: ImageVector,
    val testTag: String,
    val enabled: Boolean = true,
    val isDestructive: Boolean = false,
    val onClick: () -> Unit,
)

/**
 * Shared outfit folder action bar used across the Outfits tab ([SavedOutfitLookbookCard]),
 * the docked 3D lookbook ([OutfitLookbookSheet]), and Inventory folder outfit controls
 * ([InventoryScreen]).
 *
 * Keeps `Wear` / `Current`, `Add`, `Remove`, and optional `Rename` terminology and >= 48dp touch
 * targets consistent across all three surfaces.
 */
@Composable
fun OutfitFolderActionBar(
    entityName: String,
    enabled: Boolean,
    onWear: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    wearTestTag: String,
    addTestTag: String,
    removeTestTag: String,
    modifier: Modifier = Modifier,
    layout: OutfitFolderActionBarLayout = OutfitFolderActionBarLayout.INLINE_CHIPS,
    isActiveOutfit: Boolean = false,
    itemCount: Int? = null,
    onRename: (() -> Unit)? = null,
    renameTestTag: String? = null,
    wearAccessibilityLabel: String? = null,
    addAccessibilityLabel: String? = null,
    removeAccessibilityLabel: String? = null,
    renameAccessibilityLabel: String? = null,
    overflowButtonTestTag: String? = null,
    extraOverflowActions: List<OutfitFolderOverflowAction> = emptyList(),
    trailingContent: (@Composable () -> Unit)? = null,
) {
    val wearBaseLabel = stringResource(UiComponentsR.string.world_outfit_lookbook_wear)
    val currentLabel = stringResource(UiComponentsR.string.world_outfit_lookbook_current)
    val addBaseLabel = stringResource(UiComponentsR.string.world_outfit_lookbook_add)
    val removeLabel = stringResource(UiComponentsR.string.world_outfit_lookbook_remove)
    val renameLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_action_rename", "Rename"))
    val moreLabel = stringResource(UiComponentsR.string.outfits_action_more)

    val wearLabel = if (itemCount != null) {
        stringResource(UiComponentsR.string.outfits_action_wear_count, itemCount)
    } else {
        wearBaseLabel
    }
    val primaryLabel = if (isActiveOutfit) currentLabel else wearLabel
    val primaryIcon = if (isActiveOutfit) LinkpointIcons.Status.Confirm else LinkpointIcons.Avatar.Outfit
    val primaryChecked = if (isActiveOutfit) true else null
    val addLabel = if (itemCount != null) {
        stringResource(UiComponentsR.string.outfits_action_add_count, itemCount)
    } else {
        addBaseLabel
    }

    val resolvedWearA11y = wearAccessibilityLabel
        ?: if (isActiveOutfit) {
            stringResource(ViewerResourceBridge.stringResByName("world_outfit_lookbook_current_cd", "Current outfit, %1\$s"), entityName)
        } else {
            AccessibleControlsDefaults.formatEntityActionLabel(wearLabel, entityName)
        }
    val resolvedAddA11y = addAccessibilityLabel
        ?: AccessibleControlsDefaults.formatEntityActionLabel(addLabel, entityName)
    val resolvedRemoveA11y = removeAccessibilityLabel
        ?: AccessibleControlsDefaults.formatEntityActionLabel(removeLabel, entityName)
    val resolvedRenameA11y = renameAccessibilityLabel
        ?: AccessibleControlsDefaults.formatEntityActionLabel(renameLabel, entityName)

    var overflowExpanded by remember { mutableStateOf(false) }

    when (layout) {
        OutfitFolderActionBarLayout.COMPACT_WITH_OVERFLOW -> {
            Row(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    label = primaryLabel,
                    icon = primaryIcon,
                    active = true,
                    checked = primaryChecked,
                    enabled = enabled,
                    accessibilityLabel = resolvedWearA11y,
                    onClick = onWear,
                    modifier = Modifier
                        .weight(1f)
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(wearTestTag),
                )
                trailingContent?.invoke()
                Box {
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = moreLabel,
                        entityName = entityName,
                        iconSize = 18.dp,
                        onClick = { overflowExpanded = true },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .then(
                                if (overflowButtonTestTag != null) {
                                    Modifier.testTag(overflowButtonTestTag)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                    ThemedDropdownMenu(
                        expanded = overflowExpanded,
                        onDismissRequest = { overflowExpanded = false },
                    ) {
                        val contentCs = MaterialTheme.colorScheme
                        ThemedDropdownMenuItem(
                            text = { Text(addLabel) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Layout.Layers,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            enabled = enabled,
                            onClick = {
                                overflowExpanded = false
                                onAdd()
                            },
                            modifier = Modifier.testTag(addTestTag),
                        )
                        ThemedDropdownMenuItem(
                            text = { Text(removeLabel) },
                            leadingIcon = {
                                Icon(
                                    imageVector = LinkpointIcons.Action.RemoveCircle,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp),
                                )
                            },
                            enabled = enabled,
                            onClick = {
                                overflowExpanded = false
                                onRemove()
                            },
                            modifier = Modifier.testTag(removeTestTag),
                        )
                        if (onRename != null) {
                            ThemedDropdownMenuItem(
                                text = { Text(renameLabel) },
                                leadingIcon = {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Edit,
                                        contentDescription = null,
                                        modifier = Modifier.size(18.dp),
                                    )
                                },
                                enabled = enabled,
                                onClick = {
                                    overflowExpanded = false
                                    onRename()
                                },
                                modifier = Modifier.then(
                                    if (renameTestTag != null) {
                                        Modifier.testTag(renameTestTag)
                                    } else {
                                        Modifier
                                    },
                                ),
                            )
                        }
                        if (extraOverflowActions.isNotEmpty()) {
                            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)
                            extraOverflowActions.forEach { action ->
                                ThemedDropdownMenuItem(
                                    text = { Text(action.label) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = action.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    enabled = action.enabled,
                                    colors = if (action.isDestructive) {
                                        MenuDefaults.itemColors(
                                            textColor = contentCs.error,
                                            leadingIconColor = contentCs.error,
                                        )
                                    } else {
                                        MenuDefaults.itemColors()
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        action.onClick()
                                    },
                                    modifier = Modifier.testTag(action.testTag),
                                )
                            }
                        }
                    }
                }
            }
        }

        OutfitFolderActionBarLayout.INLINE_CHIPS -> {
            FlowRow(
                modifier = modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                itemVerticalAlignment = Alignment.CenterVertically,
            ) {
                ThemedChip(
                    label = primaryLabel,
                    icon = primaryIcon,
                    active = true,
                    checked = primaryChecked,
                    enabled = enabled,
                    accessibilityLabel = resolvedWearA11y,
                    onClick = onWear,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(wearTestTag),
                )
                ThemedChip(
                    label = addLabel,
                    icon = LinkpointIcons.Layout.Layers,
                    enabled = enabled,
                    accessibilityLabel = resolvedAddA11y,
                    onClick = onAdd,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(addTestTag),
                )
                ThemedChip(
                    label = removeLabel,
                    icon = LinkpointIcons.Action.RemoveCircle,
                    enabled = enabled,
                    accessibilityLabel = resolvedRemoveA11y,
                    onClick = onRemove,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag(removeTestTag),
                )
                if (onRename != null) {
                    ThemedChip(
                        label = renameLabel,
                        icon = LinkpointIcons.Action.Edit,
                        enabled = enabled,
                        accessibilityLabel = resolvedRenameA11y,
                        onClick = onRename,
                        modifier = Modifier
                            .defaultMinSize(minHeight = 48.dp)
                            .then(
                                if (renameTestTag != null) {
                                    Modifier.testTag(renameTestTag)
                                } else {
                                    Modifier
                                },
                            ),
                    )
                }
                trailingContent?.invoke()
                if (extraOverflowActions.isNotEmpty()) {
                    Box {
                        ThemedEntityIconButton(
                            icon = LinkpointIcons.Action.MoreVertical,
                            actionLabel = moreLabel,
                            entityName = entityName,
                            iconSize = 18.dp,
                            onClick = { overflowExpanded = true },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .then(
                                    if (overflowButtonTestTag != null) {
                                        Modifier.testTag(overflowButtonTestTag)
                                    } else {
                                        Modifier
                                    },
                                ),
                        )
                        ThemedDropdownMenu(
                            expanded = overflowExpanded,
                            onDismissRequest = { overflowExpanded = false },
                        ) {
                            val frostedCs = MaterialTheme.colorScheme
                            extraOverflowActions.forEach { action ->
                                ThemedDropdownMenuItem(
                                    text = { Text(action.label) },
                                    leadingIcon = {
                                        Icon(
                                            imageVector = action.icon,
                                            contentDescription = null,
                                            modifier = Modifier.size(18.dp),
                                        )
                                    },
                                    enabled = action.enabled,
                                    colors = if (action.isDestructive) {
                                        MenuDefaults.itemColors(
                                            textColor = frostedCs.error,
                                            leadingIconColor = frostedCs.error,
                                        )
                                    } else {
                                        MenuDefaults.itemColors()
                                    },
                                    onClick = {
                                        overflowExpanded = false
                                        action.onClick()
                                    },
                                    modifier = Modifier.testTag(action.testTag),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
