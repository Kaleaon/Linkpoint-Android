package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventorySearchScope
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.searchHighlightColors
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.PIP_BOY_MIN_TOUCH_TARGET
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun FolderRow(
    folder: InventoryFolder,
    inv: InventoryState,
    showLocation: Boolean,
    searchQuery: String = "",
    searchScope: InventorySearchScope = InventorySearchScope.ALL,
    isOpenSimGrid: Boolean = false,
    isMultiSelectMode: Boolean = false,
    isSelected: Boolean = false,
    isHighlighted: Boolean = false,
    isFocused: Boolean = false,
    busy: Boolean = false,
    tagEntry: InventoryItemTagEntry? = null,
    onOpen: () -> Unit,
    onOpenActions: () -> Unit,
    onToggleSelect: () -> Unit = {},
    onEnterMultiSelect: () -> Unit = {},
    onFocused: (() -> Unit)? = null,
) {
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val searchHighlight = remember(
        cs.secondary,
        cs.onSecondary,
        cs.secondaryContainer,
        cs.onSecondaryContainer,
        cs.surface,
        cs.surfaceContainerLow,
        cs.surfaceContainer,
        cs.surfaceContainerHigh,
        cs.onSurface,
        cs.onSurfaceVariant,
        highContrast,
    ) {
        cs.searchHighlightColors(highContrast = highContrast)
    }
    val density = LocalLinkpointLook.current.densityTokens
    val isPipBoyInverted = isPipBoy && (isFocused || (isMultiSelectMode && isSelected) || isHighlighted)
    val highlightedFolderName = remember(folder.name, searchQuery, searchScope, searchHighlight, isPipBoyInverted) {
        if (searchQuery.isNotBlank() && (searchScope == InventorySearchScope.ALL || searchScope == InventorySearchScope.NAME)) {
            buildInventorySearchHighlightedText(
                text = folder.name,
                query = searchQuery,
                highlightColors = searchHighlight,
                useActiveStyle = isPipBoyInverted,
            )
        } else {
            AnnotatedString(folder.name)
        }
    }
    val parentPath = remember(inv, folder.parentId, showLocation) {
        if (!showLocation) null else folder.parentId?.let { inv.folderBreadcrumb(it) }
    }
    val isUserProtected = inv.isUserProtectedFolder(folder.id)
    val showSuitcaseBadge = isOpenSimGrid && folder.isSuitcase
    val highlightTagModifier = if (isHighlighted) Modifier.testTag("inventory_highlighted_row") else Modifier
    val focusModifier = if (isPipBoy && !isMultiSelectMode && !busy && onFocused != null) {
        Modifier.onFocusChanged { state -> if (state.isFocused) onFocused() }
    } else {
        Modifier
    }
    val rowInteractionModifier = focusModifier.then(
        if (isMultiSelectMode) {
            Modifier.themedAudioToggleable(
                drawBorder = false,
                value = isSelected,
                enabled = !busy,
                role = Role.Checkbox,
                hapticEffect = if (isPipBoy) {
                    { next -> if (next) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF }
                } else {
                    null
                },
                onValueChange = { onToggleSelect() },
            )
        } else {
            Modifier.themedAudioCombinedClickable(
                drawBorder = false,
                enabled = !busy,
                role = Role.Button,
                onClickLabel = stringResource(FeatureInventoryR.string.inventory_open_folder_action),
                onLongClickLabel = stringResource(FeatureInventoryR.string.inventory_multi_select_toggle),
                onClick = onOpen,
                onLongClick = onEnterMultiSelect,
            )
        },
    ).then(highlightTagModifier)
        .then(if (isPipBoyInverted) Modifier.testTag("inventory_pipboy_inverted_row") else Modifier)

    if (isPipBoy) {
        PipBoyFolderRow(
            folder = folder,
            highlightedName = highlightedFolderName,
            parentPath = parentPath,
            isUserProtected = isUserProtected,
            showSuitcaseBadge = showSuitcaseBadge,
            isMultiSelectMode = isMultiSelectMode,
            isSelected = isSelected,
            isPipBoyInverted = isPipBoyInverted,
            busy = busy,
            tagEntry = tagEntry,
            onOpenActions = onOpenActions,
            modifier = rowInteractionModifier.defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET),
        )
        return
    }
    SafeListItem(
        headlineContent = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
            ) {
                Text(
                    text = highlightedFolderName,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (showSuitcaseBadge) {
                    ThemedSurface(
                        role = ThemedSurfaceRole.BADGE,
                        containerColor = cs.primaryContainer,
                        contentColor = cs.onPrimaryContainer,
                        modifier = Modifier.testTag("inventory_suitcase_badge_${folder.id}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = density.listSpacing, vertical = 2.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(density.listSpacing * 0.5f),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.Package,
                                contentDescription = stringResource(FeatureInventoryR.string.inventory_suitcase_badge_cd),
                                modifier = Modifier.size(14.dp),
                            )
                            Text(
                                text = stringResource(FeatureInventoryR.string.inventory_suitcase_badge),
                                style = MaterialTheme.typography.labelSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        supportingContent = if (parentPath != null || (tagEntry != null && !tagEntry.isEmpty)) {
            {
                Column(verticalArrangement = Arrangement.spacedBy(density.microSpacing)) {
                    if (parentPath != null) {
                        Text(parentPath, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                    InventoryItemTagBadgesRow(entry = tagEntry)
                }
            }
        } else {
            null
        },
        leadingContent = {
            val folderIcon = if (showSuitcaseBadge) LinkpointIcons.Inventory.FolderFavorites else LinkpointIcons.Inventory.Folder
            val folderTint = if (showSuitcaseBadge) cs.primary else LocalContentColor.current
            if (isMultiSelectMode) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(density.listSpacing),
                ) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                    Icon(
                        imageVector = folderIcon,
                        contentDescription = stringResource(FeatureInventoryR.string.notecard_asset_type_folder),
                        tint = folderTint,
                    )
                }
            } else {
                Icon(
                    imageVector = folderIcon,
                    contentDescription = stringResource(FeatureInventoryR.string.notecard_asset_type_folder),
                    tint = folderTint,
                )
            }
        },
        trailingContent = if (isMultiSelectMode) {
            if (isUserProtected) {
                {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier
                            .size(18.dp)
                            .testTag("inventory_folder_protected_icon_${folder.id}"),
                    )
                }
            } else {
                null
            }
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (isUserProtected) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier
                                .size(18.dp)
                                .testTag("inventory_folder_protected_icon_${folder.id}"),
                        )
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = stringResource(FeatureInventoryR.string.social_info_folder_actions),
                        entityName = folder.name,
                        enabled = !busy,
                        onClick = onOpenActions,
                    )
                }
            }
        },
        containerColor = when {
            isMultiSelectMode && isSelected -> MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f)
            isHighlighted -> MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY)
            else -> Color.Transparent
        },
        modifier = rowInteractionModifier,
    )
}

@Composable
fun ItemRow(
    item: InventoryItem,
    inv: InventoryState,
    showLocation: Boolean,
    searchQuery: String = "",
    searchScope: InventorySearchScope = InventorySearchScope.ALL,
    knownNames: Map<UUID, String> = emptyMap(),
    relativeAge: String? = null,
    wornWearable: WornWearable? = null,
    isAttached: Boolean = false,
    callingCardFriendOnline: Boolean? = null,
    isMultiSelectMode: Boolean = false,
    isSelected: Boolean = false,
    isHighlighted: Boolean = false,
    isFocused: Boolean = false,
    busy: Boolean = false,
    enableCrossPaneDrag: Boolean = false,
    tagEntry: InventoryItemTagEntry? = null,
    onPrimaryTap: () -> Unit,
    onOpenActions: () -> Unit,
    onToggleSelect: () -> Unit = {},
    onEnterMultiSelect: () -> Unit = {},
) {
    val context = LocalContext.current
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val cs = MaterialTheme.colorScheme
    val highContrast = LocalHighContrastEnabled.current
    val searchHighlight = remember(
        cs.secondary,
        cs.onSecondary,
        cs.secondaryContainer,
        cs.onSecondaryContainer,
        cs.surface,
        cs.surfaceContainerLow,
        cs.surfaceContainer,
        cs.surfaceContainerHigh,
        cs.onSurface,
        cs.onSurfaceVariant,
        highContrast,
    ) {
        cs.searchHighlightColors(highContrast = highContrast)
    }
    val isPipBoyInverted = isPipBoy && (isFocused || (isMultiSelectMode && isSelected) || isHighlighted)
    val isWorn = wornWearable != null || isAttached
    val wornLayerLabel = wornWearable?.let { stringResource(it.wearableType.labelRes()) }
    val wornLayerSubtitle = wornLayerLabel?.let { stringResource(FeatureInventoryR.string.inventory_item_subtitle_worn_layer, it) }
    val resolvedWearableLabel = inv.resolveWearableType(item)?.let { stringResource(it.labelRes()) }
    val assetTypeLabel = remember(inv, item, context) {
        InventoryActionLogic.assetTypeLabel(inv, item, context)
    }
    val attachedSubtitle = if (isAttached) {
        stringResource(FeatureInventoryR.string.inventory_item_subtitle_attached, assetTypeLabel)
    } else {
        null
    }
    val callingCardStatusLabel = callingCardFriendOnline?.let { online ->
        stringResource(
            if (online) {
                FeatureInventoryR.string.inventory_calling_card_status_online
            } else {
                FeatureInventoryR.string.inventory_calling_card_status_offline
            },
        )
    }
    val baseSubtitle = remember(
        item,
        inv,
        showLocation,
        relativeAge,
        wornWearable,
        isAttached,
        callingCardStatusLabel,
        wornLayerSubtitle,
        attachedSubtitle,
        assetTypeLabel,
        resolvedWearableLabel,
    ) {
        if (wornWearable != null) {
            buildString {
                append(wornLayerSubtitle.orEmpty())
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
                if (relativeAge != null) {
                    append(" · ")
                    append(relativeAge)
                }
            }
        } else if (isAttached) {
            buildString {
                append(attachedSubtitle.orEmpty())
                if (!item.isLink) {
                    append(" · ")
                    append(item.permissionSummary())
                }
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
                if (relativeAge != null) {
                    append(" · ")
                    append(relativeAge)
                }
            }
        } else {
            buildString {
                append(assetTypeLabel)
                if (callingCardStatusLabel != null) {
                    append(" · ")
                    append(callingCardStatusLabel)
                }
                resolvedWearableLabel?.let { wtLabel ->
                    append(" · ")
                    append(wtLabel)
                }
                if (!item.isLink) {
                    append(" · ")
                    append(item.permissionSummary())
                }
                if (showLocation) {
                    append(" · ")
                    append(inv.folderBreadcrumb(item.parentId))
                }
                if (relativeAge != null) {
                    append(" · ")
                    append(relativeAge)
                }
            }
        }
    }
    val resolvedItem = remember(inv, item, searchQuery) {
        if (searchQuery.isNotBlank()) inv.resolveItem(item) else item
    }
    val hiddenMatchCue = remember(item, resolvedItem, searchQuery, searchScope, knownNames) {
        resolveInventoryHiddenFieldMatchCue(
            item = item,
            resolved = resolvedItem,
            query = searchQuery,
            scope = searchScope,
            knownNames = knownNames,
        )
    }
    val hiddenMatchCueText = when (hiddenMatchCue) {
        is InventoryHiddenFieldMatchCue.Creator -> stringResource(FeatureInventoryR.string.inventory_search_match_creator, hiddenMatchCue.creatorName)
        is InventoryHiddenFieldMatchCue.Uuid -> stringResource(FeatureInventoryR.string.inventory_search_match_uuid, hiddenMatchCue.matchedUuid)
        null -> null
    }
    val highlightName = searchQuery.isNotBlank() && (searchScope == InventorySearchScope.ALL || searchScope == InventorySearchScope.NAME)
    val highlightDescription = searchQuery.isNotBlank() && (searchScope == InventorySearchScope.ALL || searchScope == InventorySearchScope.DESCRIPTION)
    val subtitleDescription = remember(item.description, resolvedItem.description, wornWearable, isAttached, searchQuery, highlightDescription) {
        val candidateDesc = item.description.ifBlank {
            if (highlightDescription && resolvedItem !== item) resolvedItem.description else ""
        }
        if (candidateDesc.isBlank()) {
            null
        } else if (wornWearable != null || isAttached) {
            if (highlightDescription && candidateDesc.contains(searchQuery.trim(), ignoreCase = true)) {
                candidateDesc
            } else {
                null
            }
        } else {
            candidateDesc
        }
    }
    val highlightedItemName = remember(item.name, searchQuery, highlightName, searchHighlight, isPipBoyInverted) {
        if (highlightName) {
            buildInventorySearchHighlightedText(
                text = item.name,
                query = searchQuery,
                highlightColors = searchHighlight,
                useActiveStyle = isPipBoyInverted,
            )
        } else {
            AnnotatedString(item.name)
        }
    }
    val highlightedSubtitle = remember(
        baseSubtitle,
        subtitleDescription,
        hiddenMatchCueText,
        searchQuery,
        highlightDescription,
        searchHighlight,
        isPipBoyInverted,
    ) {
        buildInventorySubtitleWithHighlights(
            baseSubtitle = baseSubtitle,
            description = subtitleDescription,
            hiddenMatchCueText = hiddenMatchCueText,
            query = searchQuery,
            highlightDescription = highlightDescription,
            highlightColors = searchHighlight,
            useActiveStyle = isPipBoyInverted,
        )
    }
    val effectiveType = remember(inv, item) { inv.effectiveAssetType(item) }
    val leadingIcon = remember(effectiveType) { inventoryItemLeadingIcon(effectiveType) }
    val itemRowModifier = (
        if (isMultiSelectMode) {
            Modifier.themedAudioToggleable(
                drawBorder = false,
                value = isSelected,
                enabled = !busy,
                role = Role.Checkbox,
                hapticEffect = if (isPipBoy) {
                    { next -> if (next) HapticEffect.TOGGLE_ON else HapticEffect.TOGGLE_OFF }
                } else {
                    null
                },
                onValueChange = { onToggleSelect() },
            )
        } else {
            Modifier.themedAudioCombinedClickable(
                drawBorder = false,
                enabled = !busy,
                role = Role.Button,
                onClickLabel = stringResource(FeatureInventoryR.string.inventory_open_item_action),
                onLongClickLabel = if (enableCrossPaneDrag) null else stringResource(FeatureInventoryR.string.inventory_multi_select_toggle),
                onClick = onPrimaryTap,
                onLongClick = if (enableCrossPaneDrag) null else onEnterMultiSelect,
            )
        }
        ).then(
        if (enableCrossPaneDrag && !isMultiSelectMode && !busy) {
            Modifier.dragAndDropSource(
                transferData = { InventoryDragPayload.fromItem(item, inv).toTransferData() },
            )
        } else {
            Modifier
        },
    ).then(if (isHighlighted) Modifier.testTag("inventory_highlighted_row") else Modifier)
        .then(if (isPipBoyInverted) Modifier.testTag("inventory_pipboy_inverted_row") else Modifier)

    if (isPipBoy) {
        PipBoyItemRow(
            item = item,
            highlightedName = highlightedItemName,
            subtitle = highlightedSubtitle.text,
            highlightedSubtitle = highlightedSubtitle,
            leadingIcon = leadingIcon,
            isWorn = isWorn,
            isAttached = isAttached,
            hasWornWearable = wornWearable != null,
            isMultiSelectMode = isMultiSelectMode,
            isSelected = isSelected,
            isPipBoyInverted = isPipBoyInverted,
            busy = busy,
            tagEntry = tagEntry,
            onOpenActions = onOpenActions,
            modifier = itemRowModifier.defaultMinSize(minHeight = PIP_BOY_MIN_TOUCH_TARGET),
        )
        return
    }
    SafeListItem(
        headlineContent = { Text(text = highlightedItemName) },
        supportingContent = {
            val subtitleRow: @Composable () -> Unit = {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    if (callingCardFriendOnline != null) {
                        Box(
                            modifier = Modifier
                                .size(8.dp)
                                .background(
                                    color = if (callingCardFriendOnline) cs.tertiary else cs.outline,
                                    shape = LocalLinkpointLook.current.hudStatusIndicatorShape,
                                )
                                .testTag("inventory_calling_card_status_${item.id}"),
                        )
                    }
                    Text(
                        text = highlightedSubtitle,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        color = if (isWorn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            if (tagEntry != null && !tagEntry.isEmpty) {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing)) {
                    subtitleRow()
                    InventoryItemTagBadgesRow(entry = tagEntry)
                }
            } else {
                subtitleRow()
            }
        },
        leadingContent = if (isMultiSelectMode) {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                    if (leadingIcon != null) {
                        Icon(
                            leadingIcon,
                            contentDescription = null,
                            tint = if (isWorn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        } else if (leadingIcon != null) {
            {
                Icon(
                    leadingIcon,
                    contentDescription = null,
                    tint = if (isWorn) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            null
        },
        trailingContent = if (isMultiSelectMode) {
            null
        } else {
            {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                ) {
                    if (isAttached && wornWearable == null) {
                        ThemedSurface(
                            role = ThemedSurfaceRole.BADGE,
                            shape = LocalLinkpointLook.current.badgeShape,
                            containerColor = MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f),
                            borderColor = MaterialTheme.colorScheme.themedBorderTint(MaterialTheme.colorScheme.primaryContainer, alpha = 0.4f),
                            modifier = Modifier.testTag("inventory_item_attached_badge"),
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.social_info_attached_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = 2.dp),
                            )
                        }
                    }
                    ThemedEntityIconButton(
                        icon = LinkpointIcons.Action.MoreVertical,
                        actionLabel = stringResource(FeatureInventoryR.string.social_info_item_actions),
                        entityName = item.name,
                        enabled = !busy,
                        onClick = onOpenActions,
                    )
                }
            }
        },
        containerColor = when {
            isMultiSelectMode && isSelected -> MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.16f)
            isHighlighted -> MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.PRIMARY)
            else -> Color.Transparent
        },
        modifier = itemRowModifier,
    )
}
