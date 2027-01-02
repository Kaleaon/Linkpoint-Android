package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.draganddrop.dragAndDropSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.InventoryItemTagEntry
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalHighContrastEnabled
import app.linkpoint.viewer.theme.LocalLinkpoint
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLayout
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.NavChrome
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.HapticEffect
import app.linkpoint.viewer.ui.components.PipBoyTerminalPromptPrefix
import app.linkpoint.viewer.ui.components.SkinCheckboxIndicator
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedEntityIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.resolvePipBoyRuntimeContrastTokens
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.themedAudioCombinedClickable
import app.linkpoint.viewer.ui.components.themedAudioToggleable
import app.linkpoint.feature.inventory.R as FeatureInventoryR
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

const val INVENTORY_QUICK_RECENTS_LIMIT = 12
private const val GRID_CARD_MAX_VISIBLE_TAGS = 2

fun inventoryItemLeadingIcon(effectiveType: Int): ImageVector? = when (effectiveType) {
    InventoryActionLogic.ASSET_LANDMARK -> LinkpointIcons.World.LocationPlace

    InventoryActionLogic.ASSET_CALLING_CARD -> LinkpointIcons.Avatar.Badge

    InventoryActionLogic.ASSET_NOTECARD -> LinkpointIcons.Inventory.Notecard

    InventoryActionLogic.ASSET_TEXTURE -> LinkpointIcons.Inventory.Texture

    InventoryActionLogic.ASSET_SOUND -> LinkpointIcons.Media.VolumeOn

    InventoryActionLogic.ASSET_ANIMATION -> LinkpointIcons.Avatar.Animation

    InventoryActionLogic.ASSET_CLOTHING,
    InventoryActionLogic.ASSET_BODY_PART,
    -> LinkpointIcons.Avatar.Outfit

    InventoryActionLogic.ASSET_OBJECT,
    InventoryActionLogic.ASSET_MESH,
    -> LinkpointIcons.Inventory.Object

    InventoryActionLogic.ASSET_LINK_FOLDER -> LinkpointIcons.Inventory.Folder

    InventoryActionLogic.ASSET_SETTINGS -> LinkpointIcons.World.EnvironmentSun

    InventoryActionLogic.ASSET_MATERIAL -> LinkpointIcons.Layout.Layers

    else -> null
}

fun inventoryItemFallbackIcon(effectiveType: Int): ImageVector = when (effectiveType) {
    InventoryActionLogic.ASSET_SCRIPT -> LinkpointIcons.Inventory.LslScript
    else -> inventoryItemLeadingIcon(effectiveType) ?: LinkpointIcons.Inventory.Object
}

@Composable
fun InventoryQuickRecentsStrip(
    host: ViewerHost,
    inv: InventoryState,
    recentItems: List<InventoryItem>,
    collapsed: Boolean,
    busy: Boolean,
    onToggleCollapsed: () -> Unit,
    onItemTap: (InventoryItem) -> Unit,
    modifier: Modifier = Modifier,
    horizontalPadding: Dp = 12.dp,
) {
    if (recentItems.isEmpty()) return
    val toggleCd = stringResource(
        if (collapsed) {
            FeatureInventoryR.string.inventory_quick_recents_expand_cd
        } else {
            FeatureInventoryR.string.inventory_quick_recents_collapse_cd
        },
    )
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = horizontalPadding, vertical = 2.dp)
            .testTag("inventory_quick_recents_strip"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .defaultMinSize(minHeight = 48.dp)
                .clip(LocalLinkpointLook.current.tileShape)
                .themedAudioClickable(
                    shape = LocalLinkpointLook.current.tileShape,
                    drawBorder = false,
                    enabled = !busy,
                    role = Role.Button,
                    onClick = onToggleCollapsed,
                )
                .linkpointExpandableState(
                    expanded = !collapsed,
                    expandedStateLabel = stringResource(UiComponentsR.string.a11y_state_expanded),
                    collapsedStateLabel = stringResource(UiComponentsR.string.a11y_state_collapsed),
                )
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing)
                .testTag("inventory_quick_recents_toggle"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
        ) {
            Text(
                text = stringResource(FeatureInventoryR.string.social_info_recent_items),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            Icon(
                imageVector = if (collapsed) LinkpointIcons.Nav.ExpandMore else LinkpointIcons.Nav.ExpandLess,
                contentDescription = toggleCd,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(20.dp),
            )
        }
        if (!collapsed) {
            LazyRow(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = LocalLinkpointDensity.current.microSpacing)
                    .testTag("inventory_quick_recents_row"),
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                items(recentItems, key = { "quick_recent_${it.id}" }) { item ->
                    InventoryQuickRecentTile(
                        host = host,
                        inv = inv,
                        item = item,
                        busy = busy,
                        onClick = { onItemTap(item) },
                    )
                }
            }
        }
    }
}

@Composable
private fun InventoryQuickRecentTile(
    host: ViewerHost,
    inv: InventoryState,
    item: InventoryItem,
    busy: Boolean,
    onClick: () -> Unit,
) {
    val effectiveType = remember(inv, item) { inv.effectiveAssetType(item) }
    val fallbackIcon = remember(effectiveType) { inventoryItemFallbackIcon(effectiveType) }
    Column(
        modifier = Modifier
            .width(62.dp)
            .clip(LocalLinkpointLook.current.tileShape)
            .themedAudioClickable(
                shape = LocalLinkpointLook.current.tileShape,
                drawBorder = false,
                enabled = !busy,
                role = Role.Button,
                onClick = onClick,
            )
            .testTag("inventory_quick_recent_tile_${item.id}"),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        ThemedSurface(
            role = ThemedSurfaceRole.CARD,
            modifier = Modifier.size(62.dp),
            containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
        ) {
            InventoryThumbnailPreview(
                host = host,
                textureId = item.thumbnailId,
                contentDescription = "",
                fallbackIcon = fallbackIcon,
                modifier = Modifier.fillMaxSize(),
            )
        }
        Spacer(Modifier.height(2.dp))
        Text(
            text = item.name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun FolderGridCard(
    host: ViewerHost,
    folder: InventoryFolder,
    inv: InventoryState,
    showLocation: Boolean,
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
    val isPipBoyFocused = isPipBoy && isFocused
    val cs = MaterialTheme.colorScheme
    val lp = LocalLinkpoint.current
    val contrastTokens = if (isPipBoy) {
        resolvePipBoyRuntimeContrastTokens(
            colorScheme = cs,
            isLight = lp.isLight,
            trackOutline = lp.trackOutline,
            highContrast = LocalHighContrastEnabled.current,
        )
    } else {
        null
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
    val interactionModifier = if (isMultiSelectMode) {
        Modifier.themedAudioToggleable(
            shape = LocalLinkpointLook.current.cardShape,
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
            shape = LocalLinkpointLook.current.cardShape,
            drawBorder = false,
            enabled = !busy,
            role = Role.Button,
            onClickLabel = stringResource(FeatureInventoryR.string.inventory_open_folder_action),
            onLongClickLabel = stringResource(FeatureInventoryR.string.inventory_multi_select_toggle),
            onClick = onOpen,
            onLongClick = onEnterMultiSelect,
        )
    }
    val cardContainerColor = when {
        isMultiSelectMode && isSelected -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        isHighlighted -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        else -> null
    }
    val cardBorder = if (isPipBoyFocused) {
        LocalLinkpointLook.current.borderStroke(color = cs.primary, width = 2.dp)
    } else {
        null
    }
    ThemedCard(
        containerColor = cardContainerColor,
        border = cardBorder,
        modifier = Modifier
            .fillMaxWidth()
            .then(focusModifier)
            .then(interactionModifier)
            .testTag("inventory_grid_folder_${folder.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(LocalLinkpointLook.current.tileShape)
                .background(contentCs.surfaceContainerHighest)
                .then(highlightTagModifier),
        ) {
            InventoryThumbnailPreview(
                host = host,
                textureId = folder.thumbnailId,
                contentDescription = folder.name,
                fallbackIcon = if (showSuitcaseBadge) {
                    LinkpointIcons.Inventory.FolderFavorites
                } else {
                    LinkpointIcons.Inventory.Folder
                },
                fallbackTint = if (showSuitcaseBadge) contentCs.primary else contentCs.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(),
            )
            if (isMultiSelectMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(LocalLinkpointDensity.current.microSpacing),
                ) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                }
            }
            if (showSuitcaseBadge) {
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = if (isPipBoy) {
                        contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY, alpha = 0.15f)
                    } else {
                        contentCs.primaryContainer
                    },
                    contentColor = if (isPipBoy) contentCs.primary else contentCs.onPrimaryContainer,
                    borderColor = contrastTokens?.badgeBorder,
                    contentPadding = PaddingValues(
                        horizontal = LocalLinkpointDensity.current.compactSpacing,
                        vertical = 2.dp,
                    ),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(LocalLinkpointDensity.current.microSpacing)
                        .testTag("inventory_suitcase_badge_${folder.id}"),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointDensity.current.microSpacing),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Inventory.Package,
                            contentDescription = stringResource(FeatureInventoryR.string.inventory_suitcase_badge_cd),
                            modifier = Modifier.size(12.dp),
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
        Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
        val titleRowModifier = if (isPipBoyFocused) {
            Modifier
                .fillMaxWidth()
                .background(contentCs.primary)
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp)
                .testTag("inventory_pipboy_focused_grid_card")
        } else {
            Modifier.fillMaxWidth()
        }
        val titleColor = if (isPipBoyFocused) contentCs.onPrimary else contentCs.onSurface
        val subtitleColor = if (isPipBoyFocused) contentCs.onPrimary else contentCs.onSurfaceVariant
        Row(
            modifier = titleRowModifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isPipBoyFocused) {
                PipBoyTerminalPromptPrefix(
                    glyph = ">",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentCs.onPrimary,
                    testTagValue = "inventory_pipboy_cursor",
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = folder.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isPipBoyFocused) FontWeight.Bold else null,
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (parentPath != null) {
                    Text(
                        text = parentPath,
                        style = MaterialTheme.typography.labelSmall,
                        color = subtitleColor,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (isUserProtected) {
                Icon(
                    imageVector = LinkpointIcons.System.Locked,
                    contentDescription = stringResource(FeatureInventoryR.string.inventory_protected_folder_lock_cd),
                    tint = if (isPipBoyFocused) contentCs.onPrimary else contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .size(16.dp)
                        .testTag("inventory_grid_folder_protected_icon_${folder.id}"),
                )
            }
            if (!isMultiSelectMode) {
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.MoreVertical,
                    actionLabel = stringResource(FeatureInventoryR.string.social_info_folder_actions),
                    entityName = folder.name,
                    enabled = !busy,
                    tint = if (isPipBoyFocused) contentCs.onPrimary else contentCs.onSurfaceVariant,
                    onClick = onOpenActions,
                )
            }
        }
        if (tagEntry != null && !tagEntry.isEmpty) {
            InventoryItemTagBadgesRow(
                entry = tagEntry,
                maxVisibleTags = GRID_CARD_MAX_VISIBLE_TAGS,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalLinkpointLook.current.densityTokens.microSpacing),
            )
        }
    }
}

@Composable
fun ItemGridCard(
    host: ViewerHost,
    item: InventoryItem,
    inv: InventoryState,
    showLocation: Boolean,
    relativeAge: String? = null,
    wornWearable: WornWearable? = null,
    isAttached: Boolean = false,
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
    val isPipBoy = LocalLinkpointLayout.current.navChrome == NavChrome.PIP_BOY
    val isPipBoyFocused = isPipBoy && isFocused
    val cs = MaterialTheme.colorScheme
    val isWorn = wornWearable != null || isAttached
    val effectiveType = remember(inv, item) { inv.effectiveAssetType(item) }
    val fallbackIcon = remember(effectiveType) { inventoryItemFallbackIcon(effectiveType) }
    val context = LocalContext.current
    val metadata = remember(item, inv, showLocation, relativeAge, context) {
        buildString {
            append(InventoryActionLogic.assetTypeLabel(inv, item, context))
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
    val interactionModifier = if (isMultiSelectMode) {
        Modifier.themedAudioToggleable(
            shape = LocalLinkpointLook.current.cardShape,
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
            shape = LocalLinkpointLook.current.cardShape,
            drawBorder = false,
            enabled = !busy,
            role = Role.Button,
            onClickLabel = stringResource(FeatureInventoryR.string.inventory_open_item_action),
            onLongClickLabel = if (enableCrossPaneDrag) null else stringResource(FeatureInventoryR.string.inventory_multi_select_toggle),
            onClick = onPrimaryTap,
            onLongClick = if (enableCrossPaneDrag) null else onEnterMultiSelect,
        )
    }
    val dragModifier = if (enableCrossPaneDrag && !isMultiSelectMode && !busy) {
        Modifier.dragAndDropSource(
            transferData = { InventoryDragPayload.fromItem(item, inv).toTransferData() },
        )
    } else {
        Modifier
    }
    val highlightTagModifier = if (isHighlighted) Modifier.testTag("inventory_highlighted_row") else Modifier
    val cardContainerColor = when {
        isMultiSelectMode && isSelected -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        isHighlighted -> cs.themedSubtleContainerTint(ContainerTone.PRIMARY)
        else -> null
    }
    val cardBorder = if (isPipBoyFocused) {
        LocalLinkpointLook.current.borderStroke(color = cs.primary, width = 2.dp)
    } else {
        null
    }
    ThemedCard(
        containerColor = cardContainerColor,
        border = cardBorder,
        modifier = Modifier
            .fillMaxWidth()
            .then(interactionModifier)
            .then(dragModifier)
            .testTag("inventory_grid_item_${item.id}"),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .aspectRatio(4f / 3f)
                .clip(LocalLinkpointLook.current.tileShape)
                .background(contentCs.surfaceContainerHighest)
                .then(highlightTagModifier),
        ) {
            InventoryThumbnailPreview(
                host = host,
                textureId = item.thumbnailId,
                contentDescription = item.name,
                fallbackIcon = fallbackIcon,
                fallbackTint = if (isWorn) contentCs.primary else contentCs.onSurfaceVariant,
                modifier = Modifier.fillMaxSize(),
            )
            if (isMultiSelectMode) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(LocalLinkpointDensity.current.microSpacing),
                ) {
                    SkinCheckboxIndicator(checked = isSelected, enabled = !busy)
                }
            }
            if (isWorn) {
                val badgeText = stringResource(
                    if (wornWearable != null) {
                        FeatureInventoryR.string.inventory_tab_worn
                    } else {
                        FeatureInventoryR.string.social_info_attached_badge
                    },
                )
                val badgeTag = if (isAttached && wornWearable == null) {
                    "inventory_item_attached_badge"
                } else {
                    "inventory_item_worn_badge"
                }
                ThemedSurface(
                    role = ThemedSurfaceRole.BADGE,
                    shape = LocalLinkpointLook.current.badgeShape,
                    containerColor = contentCs.themedSubtleContainerTint(ContainerTone.PRIMARY),
                    contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.compactSpacing, vertical = 2.dp),
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(LocalLinkpointDensity.current.microSpacing)
                        .testTag(badgeTag),
                ) {
                    Text(
                        text = badgeText,
                        style = MaterialTheme.typography.labelSmall,
                        color = contentCs.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Spacer(Modifier.height(LocalLinkpointDensity.current.compactSpacing))
        val titleRowModifier = if (isPipBoyFocused) {
            Modifier
                .fillMaxWidth()
                .background(contentCs.primary)
                .padding(horizontal = LocalLinkpointDensity.current.microSpacing, vertical = 2.dp)
                .testTag("inventory_pipboy_focused_grid_card")
        } else {
            Modifier.fillMaxWidth()
        }
        val titleColor = if (isPipBoyFocused) contentCs.onPrimary else contentCs.onSurface
        val metadataColor = when {
            isPipBoyFocused -> contentCs.onPrimary
            isWorn -> contentCs.primary
            else -> contentCs.onSurfaceVariant
        }
        Row(
            modifier = titleRowModifier,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (isPipBoyFocused) {
                PipBoyTerminalPromptPrefix(
                    glyph = ">",
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.Bold,
                    color = contentCs.onPrimary,
                    testTagValue = "inventory_pipboy_cursor",
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = item.name,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (isPipBoyFocused) FontWeight.Bold else null,
                    color = titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = metadata,
                    style = MaterialTheme.typography.labelSmall,
                    color = metadataColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (!isMultiSelectMode) {
                ThemedEntityIconButton(
                    icon = LinkpointIcons.Action.MoreVertical,
                    actionLabel = stringResource(FeatureInventoryR.string.social_info_item_actions),
                    entityName = item.name,
                    enabled = !busy,
                    tint = if (isPipBoyFocused) contentCs.onPrimary else contentCs.onSurfaceVariant,
                    onClick = onOpenActions,
                )
            }
        }
        if (tagEntry != null && !tagEntry.isEmpty) {
            InventoryItemTagBadgesRow(
                entry = tagEntry,
                maxVisibleTags = GRID_CARD_MAX_VISIBLE_TAGS,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = LocalLinkpointLook.current.densityTokens.microSpacing),
            )
        }
    }
}
