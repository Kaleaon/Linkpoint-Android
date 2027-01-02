package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.OutfitsInventorySnapshot
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.linkpointExpandableState
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.crystal.CrystalLoader
import app.linkpoint.viewer.ui.crystal.CrystalLoaderVariant
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

fun formatSavedOutfitItemSummary(
    inv: app.linkpoint.core.model.InventoryState,
    items: List<InventoryItem>?,
    maxItems: Int = 5,
): String? {
    if (items.isNullOrEmpty() || maxItems <= 0) return null
    val names =
        items
            .asSequence()
            .map { item -> inv.resolveItem(item).name.ifBlank { item.name }.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .take(maxItems)
            .toList()
    return if (names.isEmpty()) null else names.joinToString(", ")
}

@Composable
fun OutfitsSavedLookbookCardItem(
    host: ViewerHost,
    outfitsSnapshot: OutfitsInventorySnapshot,
    folder: app.linkpoint.core.model.InventoryFolder,
    isActiveOutfit: Boolean,
    isPinned: Boolean,
    isExpanded: Boolean,
    isLoadingContents: Boolean,
    isFailedContents: Boolean,
    onRetryLoadContents: () -> Unit,
    isOutfitSwapBusy: Boolean,
    isThisOutfitBusy: Boolean,
    thumbnailRevision: Long,
    isConnected: Boolean,
    onWearItem: (InventoryItem, Boolean) -> Unit,
    onTakeOffOrDetachItem: (InventoryItem) -> Unit,
    onRemoveItemFromOutfit: (InventoryItem) -> Unit,
    onToggleExpand: () -> Unit,
    onTogglePin: () -> Unit,
    onRefreshThumbnail: () -> Unit,
    onWear: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onRename: () -> Unit,
    onEditTags: () -> Unit,
    tags: List<OutfitTag>,
    modifier: Modifier = Modifier,
    dominantColors: List<Int> = emptyList(),
    targetColorArgb: Int? = null,
    onDelete: () -> Unit,
    onFindOriginalItem: (InventoryItem) -> Unit,
    onEditWearableItem: (WornWearable) -> Unit,
    compactMode: Boolean,
    folderPathSubtitle: String? = null,
    onCopyOutfitList: (() -> Unit)? = null,
    onSaveToThisOutfit: (() -> Unit)? = null,
    onMoveToFolder: (() -> Unit)? = null,
) {
    val wornWearables = if (isExpanded) {
        host.session.wornWearables.collectAsStateWithLifecycle().value
    } else {
        emptyMap()
    }
    val wornAttachmentIds = if (isExpanded) {
        host.session.wornAttachmentIds.collectAsStateWithLifecycle().value
    } else {
        emptySet()
    }
    val invSnapshot = remember(outfitsSnapshot) { host.session.inventory.value }
    SavedOutfitLookbookCard(
        host = host,
        inv = invSnapshot,
        folder = folder,
        isActiveOutfit = isActiveOutfit,
        isPinned = isPinned,
        isExpanded = isExpanded,
        isLoadingContents = isLoadingContents,
        isFailedContents = isFailedContents,
        onRetryLoadContents = onRetryLoadContents,
        isOutfitSwapBusy = isOutfitSwapBusy,
        isThisOutfitBusy = isThisOutfitBusy,
        thumbnailRevision = thumbnailRevision,
        wornWearables = wornWearables,
        wornAttachmentIds = wornAttachmentIds,
        isConnected = isConnected,
        onWearItem = onWearItem,
        onTakeOffOrDetachItem = onTakeOffOrDetachItem,
        onRemoveItemFromOutfit = onRemoveItemFromOutfit,
        onToggleExpand = onToggleExpand,
        onTogglePin = onTogglePin,
        onRefreshThumbnail = onRefreshThumbnail,
        onWear = onWear,
        onAdd = onAdd,
        onRemove = onRemove,
        onRename = onRename,
        onEditTags = onEditTags,
        tags = tags,
        dominantColors = dominantColors,
        targetColorArgb = targetColorArgb,
        onDelete = onDelete,
        onFindOriginalItem = onFindOriginalItem,
        onEditWearableItem = onEditWearableItem,
        compactMode = compactMode,
        folderPathSubtitle = folderPathSubtitle,
        onCopyOutfitList = onCopyOutfitList,
        onSaveToThisOutfit = onSaveToThisOutfit,
        onMoveToFolder = onMoveToFolder,
        modifier = modifier,
    )
}

@Composable
fun SavedOutfitLookbookCard(
    host: ViewerHost,
    inv: app.linkpoint.core.model.InventoryState,
    folder: app.linkpoint.core.model.InventoryFolder,
    isActiveOutfit: Boolean,
    isPinned: Boolean,
    isExpanded: Boolean,
    isLoadingContents: Boolean,
    thumbnailRevision: Long,
    onToggleExpand: () -> Unit,
    onTogglePin: () -> Unit,
    onRefreshThumbnail: () -> Unit,
    onWear: () -> Unit,
    onAdd: () -> Unit,
    onRemove: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier,
    tags: List<OutfitTag> = emptyList(),
    dominantColors: List<Int> = emptyList(),
    targetColorArgb: Int? = null,
    onEditTags: (() -> Unit)? = null,
    isOutfitSwapBusy: Boolean = false,
    isThisOutfitBusy: Boolean = false,
    wornWearables: Map<WearableType, List<app.linkpoint.core.model.WornWearable>> = emptyMap(),
    wornAttachmentIds: Set<UUID> = emptySet(),
    isConnected: Boolean = true,
    onWearItem: (InventoryItem, Boolean) -> Unit = { _, _ -> },
    onTakeOffOrDetachItem: (InventoryItem) -> Unit = {},
    onRemoveItemFromOutfit: (InventoryItem) -> Unit = {},
    onFindOriginalItem: (InventoryItem) -> Unit = {},
    onEditWearableItem: ((WornWearable) -> Unit)? = null,
    compactMode: Boolean = false,
    isFailedContents: Boolean = false,
    onRetryLoadContents: (() -> Unit)? = null,
    folderPathSubtitle: String? = null,
    onCopyOutfitList: (() -> Unit)? = null,
    onSaveToThisOutfit: (() -> Unit)? = null,
    onMoveToFolder: (() -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val loadedItems =
        remember(inv, folder.id) {
            if (folder.id in inv.loaded) {
                inv.items[folder.id]
                    .orEmpty()
                    .filter { it.assetType != InventoryActionLogic.ASSET_LINK_FOLDER }
            } else {
                null
            }
        }
    val itemCount = loadedItems?.size
    val itemSummary =
        remember(inv, loadedItems) {
            formatSavedOutfitItemSummary(inv = inv, items = loadedItems)
        }
    val look = LocalLinkpointLook.current
    ThemedCard(
        modifier = modifier.testTag("outfit_card_${folder.id}"),
        border = if (isActiveOutfit) look.borderStroke(cs.primary, width = look.emphasisBorderWidth()) else null,
        accentBarColor = if (isActiveOutfit) cs.primary else null,
        contentPadding = PaddingValues(),
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            OutfitLookbookThumbnailBox(
                host = host,
                folder = folder,
                isActive = isActiveOutfit,
                isPinned = isPinned,
                thumbnailRevision = thumbnailRevision,
                itemCount = itemCount,
                onTogglePin = onTogglePin,
                pinButtonTestTag = "outfit_pin_${folder.id}",
                activeBadgeTestTag = "outfit_active_badge_${folder.id}",
                invSnapshot = inv,
            )
            Column(
                modifier = Modifier.fillMaxWidth().padding(horizontal = LocalLinkpointLook.current.densityTokens.cardPadding, vertical = LocalLinkpointDensity.current.microSpacing),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Row(
                    modifier =
                    Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .themedAudioClickable(
                            drawBorder = false,
                            role = Role.Button,
                            onClickLabel = stringResource(
                                if (isExpanded) ViewerResourceBridge.stringResByName("outfits_collapse_contents_cd", "Hide outfit contents") else ViewerResourceBridge.stringResByName("outfits_expand_contents_cd", "Show outfit contents"),
                            ),
                            onClick = onToggleExpand,
                        )
                        .linkpointExpandableState(
                            expanded = isExpanded,
                            expandedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_expanded", "Expanded")),
                            collapsedStateLabel = stringResource(ViewerResourceBridge.stringResByName("a11y_state_collapsed", "Collapsed")),
                        )
                        .testTag("outfit_expand_${folder.id}"),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.microSpacing),
                    ) {
                        Text(
                            text = folder.name,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = if (isActiveOutfit) FontWeight.SemiBold else FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (!folderPathSubtitle.isNullOrBlank()) {
                            Text(
                                text = folderPathSubtitle,
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("outfit_folder_path_${folder.id}"),
                            )
                        }
                        if (itemCount != null) {
                            val countText = pluralStringResource(
                                ViewerResourceBridge.pluralResByName("world_outfit_lookbook_item_count", "%1\$d item", "%1\$d items"),
                                itemCount,
                                itemCount,
                            )
                            val metadataText = if (itemSummary != null) {
                                stringResource(
                                    FeatureInventoryR.string.world_outfit_lookbook_metadata_with_summary,
                                    countText,
                                    itemSummary,
                                )
                            } else {
                                countText
                            }
                            Text(
                                text = metadataText,
                                style = MaterialTheme.typography.bodySmall,
                                color = contentCs.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.testTag("outfit_metadata_${folder.id}"),
                            )
                        }
                    }
                    Icon(
                        imageVector = if (isExpanded) LinkpointIcons.Nav.ExpandLess else LinkpointIcons.Nav.ExpandMore,
                        contentDescription = null,
                        tint = contentCs.onSurfaceVariant,
                        modifier = Modifier.size(20.dp),
                    )
                }
                OutfitDominantPaletteRow(
                    dominantColors = dominantColors,
                    targetColorArgb = targetColorArgb,
                    modifier = Modifier.testTag("outfit_palette_${folder.id}"),
                )
                OutfitTagBadgesRow(
                    tags = tags,
                    modifier = Modifier.testTag("outfit_tags_${folder.id}"),
                )
                if (isExpanded) {
                    SavedOutfitContentsList(
                        folderId = folder.id,
                        inv = inv,
                        wornWearables = wornWearables,
                        wornAttachmentIds = wornAttachmentIds,
                        isLoadingContents = isLoadingContents,
                        isConnected = isConnected,
                        isOutfitSwapBusy = isOutfitSwapBusy,
                        onWearItem = onWearItem,
                        onTakeOffOrDetachItem = onTakeOffOrDetachItem,
                        onRemoveItemFromOutfit = onRemoveItemFromOutfit,
                        isFailedContents = isFailedContents,
                        onRetryLoadContents = onRetryLoadContents,
                        testTagPrefix = "outfit",
                        onFindOriginalItem = onFindOriginalItem,
                        onEditWearableItem = onEditWearableItem,
                    )
                }
                val copyOutfitListLabel = stringResource(FeatureInventoryR.string.outfits_action_copy_outfit_list)
                val saveToThisOutfitLabel = stringResource(FeatureInventoryR.string.outfits_action_save_to_this_outfit)
                val moveToFolderLabel = stringResource(FeatureInventoryR.string.outfits_action_move_to_folder)
                val editTagsLabel = stringResource(ViewerResourceBridge.stringResByName("outfits_action_edit_tags", "Edit Tags"))
                val refreshThumbLabel = stringResource(FeatureInventoryR.string.outfits_action_refresh_thumbnail)
                val deleteLabel = stringResource(FeatureInventoryR.string.settings_outfits_appearance_delete_2)
                OutfitFolderActionBar(
                    entityName = folder.name,
                    enabled = isConnected && !isOutfitSwapBusy,
                    layout = if (compactMode) {
                        OutfitFolderActionBarLayout.COMPACT_WITH_OVERFLOW
                    } else {
                        OutfitFolderActionBarLayout.INLINE_CHIPS
                    },
                    isActiveOutfit = isActiveOutfit,
                    wearTestTag = "outfit_wear_${folder.id}",
                    addTestTag = "outfit_add_${folder.id}",
                    removeTestTag = "outfit_remove_${folder.id}",
                    onRename = onRename,
                    renameTestTag = "outfit_rename_${folder.id}",
                    overflowButtonTestTag = "outfit_more_${folder.id}",
                    onWear = onWear,
                    onAdd = onAdd,
                    onRemove = onRemove,
                    extraOverflowActions = buildList {
                        if (onCopyOutfitList != null) {
                            add(
                                OutfitFolderOverflowAction(
                                    label = copyOutfitListLabel,
                                    icon = LinkpointIcons.Action.Copy,
                                    testTag = "outfit_copy_list_${folder.id}",
                                    onClick = onCopyOutfitList,
                                ),
                            )
                        }
                        if (onSaveToThisOutfit != null) {
                            add(
                                OutfitFolderOverflowAction(
                                    label = saveToThisOutfitLabel,
                                    icon = LinkpointIcons.Action.Save,
                                    testTag = "outfit_save_to_this_${folder.id}",
                                    enabled = isConnected && !isOutfitSwapBusy,
                                    onClick = onSaveToThisOutfit,
                                ),
                            )
                        }
                        if (onMoveToFolder != null) {
                            add(
                                OutfitFolderOverflowAction(
                                    label = moveToFolderLabel,
                                    icon = LinkpointIcons.Inventory.FolderImport,
                                    testTag = "outfit_move_folder_${folder.id}",
                                    enabled = isConnected && !isOutfitSwapBusy,
                                    onClick = onMoveToFolder,
                                ),
                            )
                        }
                        if (onEditTags != null) {
                            add(
                                OutfitFolderOverflowAction(
                                    label = editTagsLabel,
                                    icon = LinkpointIcons.Inventory.Tag,
                                    testTag = "outfit_edit_tags_${folder.id}",
                                    onClick = onEditTags,
                                ),
                            )
                        }
                        add(
                            OutfitFolderOverflowAction(
                                label = refreshThumbLabel,
                                icon = LinkpointIcons.Media.Camera,
                                testTag = "outfit_refresh_thumb_${folder.id}",
                                onClick = onRefreshThumbnail,
                            ),
                        )
                        add(
                            OutfitFolderOverflowAction(
                                label = deleteLabel,
                                icon = LinkpointIcons.Action.Trash,
                                testTag = "outfit_delete_${folder.id}",
                                enabled = isConnected && !isOutfitSwapBusy,
                                isDestructive = true,
                                onClick = onDelete,
                            ),
                        )
                    },
                    trailingContent = if (isThisOutfitBusy) {
                        {
                            CrystalLoader(
                                modifier = Modifier
                                    .size(16.dp)
                                    .linkpointPoliteStatus(stringResource(ViewerResourceBridge.stringResByName("outfits_updating_folder_status", "Updating %1\$s…"), folder.name))
                                    .testTag("outfit_busy_loader_${folder.id}"),
                                variant = CrystalLoaderVariant.Inline,
                                contentDescription = null,
                            )
                        }
                    } else {
                        null
                    },
                    modifier = Modifier.padding(bottom = LocalLinkpointDensity.current.compactSpacing),
                )
            }
        }
    }
}
