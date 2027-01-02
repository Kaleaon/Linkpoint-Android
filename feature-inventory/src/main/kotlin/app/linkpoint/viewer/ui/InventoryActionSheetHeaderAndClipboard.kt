package app.linkpoint.viewer.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.InventoryRlvaGuard
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.RlvaRestriction
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.LocalPanelHeaderFocusRequester
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.SafeListItem
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointFocusableHeader
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.themedEnabledState
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun InventoryActionSheetHeader(
    host: ViewerHost,
    inv: InventoryState,
    target: InventoryTarget,
    caps: InventoryActionCapabilities,
    headerIcon: ImageVector,
    isHighlighted: Boolean,
    wornWearableType: WearableType?,
    onDismiss: () -> Unit,
    showTitleAndClose: Boolean = true,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.rowVerticalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
    ) {
        InventoryActionSheetHeaderThumbnail(
            host = host,
            inv = inv,
            target = target,
            headerIcon = headerIcon,
            isHighlighted = isHighlighted,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
        ) {
            if (showTitleAndClose) {
                val actionHeaderFocusRequester = LocalPanelHeaderFocusRequester.current
                Text(
                    text = target.name,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = if (actionHeaderFocusRequester != null) {
                        Modifier.linkpointFocusableHeader(actionHeaderFocusRequester)
                    } else {
                        Modifier.linkpointHeading()
                    },
                )
            }
            val context = LocalContext.current
            val friends by host.session.friends.collectAsStateWithLifecycle()
            val callingCardFriendOnline = remember(target, inv, friends) {
                if (target !is InventoryTarget.Item) {
                    null
                } else {
                    val recipientId = InventoryActionLogic.callingCardRecipientId(inv, target.item)
                    recipientId?.let { id -> friends.firstOrNull { it.id == id }?.online }
                }
            }
            val meta = when (target) {
                is InventoryTarget.Folder -> {
                    val breadcrumb = inv.folderBreadcrumb(target.folder.id)
                    if (inv.isLibraryFolder(target.folder.id)) {
                        stringResource(ViewerResourceBridge.stringResByName("inventory_folder_meta_library_readonly", "Library (read-only) · %1\$s"), breadcrumb)
                    } else if (caps.isProtectedSystemFolder) {
                        stringResource(ViewerResourceBridge.stringResByName("inventory_folder_meta_system", "System folder · %1\$s"), breadcrumb)
                    } else if (caps.isUserProtectedFolder) {
                        "${stringResource(FeatureInventoryR.string.inventory_protected_badge)} · $breadcrumb"
                    } else {
                        stringResource(ViewerResourceBridge.stringResByName("inventory_folder_meta_folder", "Folder · %1\$s"), breadcrumb)
                    }
                }

                is InventoryTarget.Item -> {
                    val resolvedItem = inv.resolveItem(target.item)
                    val wt = wornWearableType ?: inv.resolveWearableType(target.item)
                    val typeLabel = InventoryActionLogic.assetTypeLabel(inv, target.item, context)
                    val permLabel = InventoryActionLogic.permissionSummary(resolvedItem)
                    if (callingCardFriendOnline != null) {
                        val statusLabel = stringResource(
                            if (callingCardFriendOnline) {
                                FeatureInventoryR.string.inventory_calling_card_status_online
                            } else {
                                FeatureInventoryR.string.inventory_calling_card_status_offline
                            },
                        )
                        "$typeLabel · $statusLabel"
                    } else if (wt != null) {
                        "$typeLabel · ${stringResource(wt.labelRes())} · $permLabel"
                    } else {
                        "$typeLabel · $permLabel"
                    }
                }
            }
            if (callingCardFriendOnline != null) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                    modifier = Modifier.testTag("inventory_sheet_calling_card_status"),
                ) {
                    Box(
                        modifier = Modifier
                            .size(8.dp)
                            .background(
                                color = if (callingCardFriendOnline) {
                                    MaterialTheme.colorScheme.secondary
                                } else {
                                    MaterialTheme.colorScheme.outline
                                },
                                shape = LocalLinkpointLook.current.hudStatusIndicatorShape,
                            ),
                    )
                    Text(
                        text = meta,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.testTag("inventory_sheet_header_meta"),
                    )
                }
            } else {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag("inventory_sheet_header_meta"),
                )
            }
            if (wornWearableType != null) {
                InventoryActionSheetWornBadge(stringResource(wornWearableType.labelRes()))
            }
            if (caps.isUserProtectedFolder) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                    modifier = Modifier.testTag("inventory_sheet_protected_badge"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.System.Locked,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_protected_badge),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            } else if (caps.hasProtectedAncestor) {
                val protectingAncestorName = when (target) {
                    is InventoryTarget.Folder -> inv.firstProtectedAncestor(target.folder.id)?.name
                    is InventoryTarget.Item -> inv.protectingUserFolder(target.item.parentId)?.name
                }
                if (!protectingAncestorName.isNullOrBlank()) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        modifier = Modifier.testTag("inventory_sheet_protected_ancestor_badge"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.System.Locked,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(14.dp),
                        )
                        Text(
                            text = stringResource(FeatureInventoryR.string.inventory_protected_by_ancestor_badge, protectingAncestorName),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }
        if (showTitleAndClose) {
            ThemedIconButton(
                onClick = onDismiss,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("inventory_action_sheet_close"),
            ) {
                Icon(
                    imageVector = LinkpointIcons.Action.Close,
                    contentDescription = stringResource(FeatureInventoryR.string.inventory_action_sheet_close_cd, LocaleFormatters.isolateBidi(target.name)),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
fun InventoryActionSheetDestructiveActions(
    caps: InventoryActionCapabilities,
    target: InventoryTarget,
    onMoveToTrash: (InventoryTarget) -> Unit,
    onDeletePermanentlyRequest: (InventoryTarget) -> Unit,
    onEmptyTrashRequest: () -> Unit,
    onEmptyLostAndFoundRequest: () -> Unit,
) {
    if (caps.canMoveToTrash) {
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("social_info_move_to_trash", "Move to Trash")), color = MaterialTheme.colorScheme.error) },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.DeleteOutline,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            role = Role.Button,
            onClick = { onMoveToTrash(target) },
        )
    }

    if (caps.canDeletePermanentlyWithConfirm) {
        SafeListItem(
            headlineContent = {
                Text(stringResource(FeatureInventoryR.string.social_info_delete_permanently_3), color = MaterialTheme.colorScheme.error)
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.DeletePermanent,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            role = Role.Button,
            onClick = { onDeletePermanentlyRequest(target) },
        )
    }

    if (caps.canEmptyTrashWithConfirm) {
        SafeListItem(
            headlineContent = {
                Text(stringResource(FeatureInventoryR.string.social_info_empty_trash_3), color = MaterialTheme.colorScheme.error)
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.ClearList,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            role = Role.Button,
            onClick = { onEmptyTrashRequest() },
        )
    }

    if (caps.canEmptyLostAndFoundWithConfirm) {
        SafeListItem(
            headlineContent = {
                Text(stringResource(FeatureInventoryR.string.social_info_empty_lost_and_found_3), color = MaterialTheme.colorScheme.error)
            },
            leadingContent = {
                Icon(
                    LinkpointIcons.Action.ClearList,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.error,
                )
            },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_empty_lost_and_found"),
            role = Role.Button,
            onClick = { onEmptyLostAndFoundRequest() },
        )
    }

    if (caps.isProtectedSystemFolder && !caps.isTrashRootFolder) {
        Text(
            text = stringResource(FeatureInventoryR.string.social_info_protected_system_folders),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.sectionSpacing, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding),
        )
    }
}

@Composable
private fun InventoryActionSheetHeaderThumbnail(
    host: ViewerHost,
    inv: InventoryState,
    target: InventoryTarget,
    headerIcon: ImageVector,
    isHighlighted: Boolean,
) {
    val headerThumbnailId = when (target) {
        is InventoryTarget.Folder -> target.folder.thumbnailId
        is InventoryTarget.Item -> target.item.thumbnailId ?: inv.resolveItem(target.item).thumbnailId
    }?.takeUnless { it == Messages.NULL_UUID }
    val tint = if (isHighlighted) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    ThemedSurface(
        role = ThemedSurfaceRole.CARD,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
        shape = LocalLinkpointLook.current.tileShape,
        containerColor = MaterialTheme.colorScheme.surfaceContainer,
        modifier = Modifier
            .size(if (headerThumbnailId != null) 48.dp else 40.dp)
            .testTag("inventory_sheet_header_thumbnail"),
    ) {
        if (headerThumbnailId != null) {
            InventoryThumbnailPreview(
                host = host,
                textureId = headerThumbnailId,
                contentDescription = target.name,
                fallbackIcon = headerIcon,
                fallbackTint = tint,
                modifier = Modifier.fillMaxSize(),
            )
        } else {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = headerIcon,
                    contentDescription = null,
                    tint = tint,
                )
            }
        }
    }
}

@Composable
internal fun rememberCanEditInventoryThumbnail(
    host: ViewerHost,
    inv: InventoryState,
    target: InventoryTarget,
    onChangeThumbnail: ((InventoryTarget) -> Unit)?,
    aisThumbnailSupportedOverride: Boolean?,
    rlvaEnabled: Boolean = host.rlvaEnabled.value,
    rlvaRestrictions: List<RlvaRestriction> = host.session.rlvaRestrictions.value,
): Boolean {
    val rlvaAllowsThumbnail = remember(host, inv, target, rlvaEnabled, rlvaRestrictions) {
        if (!rlvaEnabled) {
            true
        } else {
            val guard = InventoryRlvaGuard(host.session.rlva)
            when (target) {
                is InventoryTarget.Folder -> guard.canMutateFolder(
                    inv = inv,
                    folderId = target.folder.id,
                    action = InventoryRlvaGuard.FolderMutationAction.UPDATE_THUMBNAIL,
                ).isAllowed

                is InventoryTarget.Item -> guard.canMutateItem(
                    inv = inv,
                    itemId = target.item.id,
                    item = target.item,
                    action = InventoryRlvaGuard.ItemMutationAction.UPDATE_THUMBNAIL,
                ).isAllowed
            }
        }
    }
    return onChangeThumbnail != null &&
        (aisThumbnailSupportedOverride ?: host.session.isAisThumbnailSupported) &&
        rlvaAllowsThumbnail &&
        when (target) {
            is InventoryTarget.Folder -> !inv.isLibraryFolder(target.folder.id) &&
                !inv.isSystemProtectedFolder(target.folder.id) &&
                !inv.isCurrentOutfitFolder(target.folder.id) &&
                !inv.isUserProtectedFolder(target.folder.id) &&
                inv.firstProtectedAncestor(target.folder.id) == null &&
                inv.firstProtectedDescendant(target.folder.id) == null &&
                !inv.isFolderInTrash(target.folder.id) &&
                target.folder.id != inv.trashFolderId()

            is InventoryTarget.Item -> !inv.isLibraryItem(target.item) &&
                !target.item.isLink &&
                !inv.isItemInTrash(target.item) &&
                !inv.isItemInCurrentOutfit(target.item)
        }
}

@Composable
fun InventoryChangeThumbnailActionRow(
    host: ViewerHost,
    inv: InventoryState,
    target: InventoryTarget,
    onChangeThumbnail: ((InventoryTarget) -> Unit)?,
    aisThumbnailSupportedOverride: Boolean?,
    rlvaEnabled: Boolean = host.rlvaEnabled.value,
    rlvaRestrictions: List<RlvaRestriction> = host.session.rlvaRestrictions.value,
) {
    val canEditThumbnail = rememberCanEditInventoryThumbnail(
        host = host,
        inv = inv,
        target = target,
        onChangeThumbnail = onChangeThumbnail,
        aisThumbnailSupportedOverride = aisThumbnailSupportedOverride,
        rlvaEnabled = rlvaEnabled,
        rlvaRestrictions = rlvaRestrictions,
    )
    if (canEditThumbnail) {
        SafeListItem(
            headlineContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_change_thumbnail)) },
            supportingContent = { Text(stringResource(FeatureInventoryR.string.inventory_action_change_thumbnail_subtitle)) },
            leadingContent = { Icon(LinkpointIcons.Media.PhotoLibrary, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_change_thumbnail"),
            role = Role.Button,
            onClick = { onChangeThumbnail?.invoke(target) },
        )
    }
}

@Composable
fun InventoryCopyToFolderActionRow(
    isLibraryItem: Boolean,
    onClick: () -> Unit,
) {
    val copyLabelRes = if (isLibraryItem) {
        ViewerResourceBridge.stringResByName("inventory_action_copy_to_my_inventory", "Copy to My Inventory…")
    } else {
        ViewerResourceBridge.stringResByName("social_info_copy_to_folder", "Copy to Folder…")
    }
    val copySubtitleRes = if (isLibraryItem) {
        ViewerResourceBridge.stringResByName("inventory_action_copy_to_my_inventory_subtitle", "Choose a folder in My Inventory now")
    } else {
        ViewerResourceBridge.stringResByName("inventory_action_copy_to_folder_subtitle", "Choose a destination folder now")
    }
    SafeListItem(
        headlineContent = { Text(stringResource(copyLabelRes)) },
        supportingContent = { Text(stringResource(copySubtitleRes)) },
        leadingContent = { Icon(LinkpointIcons.Inventory.FolderCopy, contentDescription = null) },
        modifier = Modifier.defaultMinSize(minHeight = 48.dp)
            .testTag("inventory_sheet_copy_item"),
        role = Role.Button,
        onClick = onClick,
    )
}

@Composable
fun InventoryClipboardActionSection(
    host: ViewerHost,
    inv: InventoryState,
    target: InventoryTarget,
    isConnected: Boolean = true,
    mutationBusy: Boolean = false,
    onCopyToClipboard: (InventoryItem) -> Unit,
    onPasteIntoFolder: (InventoryFolder) -> Unit,
    onPasteLinkIntoFolder: (InventoryFolder) -> Unit,
) {
    val inventoryClipboard by host.inventoryClipboard.collectAsStateWithLifecycle()
    val activeGridCacheKey by host.activeGridCacheKey.collectAsStateWithLifecycle()
    val activeAgentId = host.session.selfId

    if (target is InventoryTarget.Item &&
        InventoryClipboardPolicy.canCopyToClipboard(inv, target.item)
    ) {
        val copyClipboardSubtitleRes = if (
            InventoryClipboardItem.from(target.item).canPasteCopy || inv.isLibraryItem(target.item)
        ) {
            ViewerResourceBridge.stringResByName("inventory_action_copy_clipboard_subtitle", "Hold on clipboard to paste in any folder")
        } else {
            ViewerResourceBridge.stringResByName("inventory_action_copy_clipboard_link_only_subtitle", "Hold on clipboard to paste as a link")
        }
        SafeListItem(
            headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_copy", "Copy"))) },
            supportingContent = { Text(stringResource(copyClipboardSubtitleRes)) },
            leadingContent = { Icon(LinkpointIcons.Action.Copy, contentDescription = null) },
            modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                .testTag("inventory_sheet_copy_clipboard"),
            role = Role.Button,
            onClick = { onCopyToClipboard(target.item) },
        )
    }

    if (target is InventoryTarget.Folder) {
        val projection = InventoryClipboardPolicy.project(
            state = inv,
            clipboard = inventoryClipboard,
            targetFolderId = target.folder.id,
            activeGridCacheKey = activeGridCacheKey,
            activeAgentId = activeAgentId,
        )
        val pasteEnabled = isConnected && !mutationBusy
        val folderFallback = stringResource(ViewerResourceBridge.stringResByName("social_info_folder_fallback", "folder"))
        val resolvedFolderName = LocaleFormatters.isolateBidi(
            target.folder.name.takeIf { it.isNotBlank() } ?: folderFallback,
        )

        if (projection.canPaste) {
            val copySummary = if (projection.copyCount == 1) {
                LocaleFormatters.isolateBidi(projection.copyEntries.single().name)
            } else {
                pluralStringResource(
                    ViewerResourceBridge.pluralResByName("inventory_clipboard_count", "%1\$d item", "%1\$d items"),
                    projection.copyCount,
                    projection.copyCount,
                )
            }
            val pasteCd = stringResource(
                ViewerResourceBridge.stringResByName("inventory_clipboard_paste_cd", "Paste %1\$s into %2\$s"),
                copySummary,
                resolvedFolderName,
            )
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_paste", "Paste"))) },
                supportingContent = { Text(copySummary) },
                leadingContent = { Icon(LinkpointIcons.Action.Paste, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(pasteEnabled)
                    .semantics { contentDescription = pasteCd }
                    .testTag("inventory_sheet_paste"),
                enabled = pasteEnabled,
                role = Role.Button,
                onClick = {
                    onPasteIntoFolder(target.folder)
                },
            )
        }

        if (projection.canPasteAsLink) {
            val linkSummary = if (projection.linkCount == 1) {
                LocaleFormatters.isolateBidi(projection.linkPayloads.single().name)
            } else {
                pluralStringResource(
                    ViewerResourceBridge.pluralResByName("inventory_clipboard_count", "%1\$d item", "%1\$d items"),
                    projection.linkCount,
                    projection.linkCount,
                )
            }
            val pasteLinkCd = stringResource(
                ViewerResourceBridge.stringResByName("inventory_clipboard_paste_link_cd", "Paste link to %1\$s into %2\$s"),
                linkSummary,
                resolvedFolderName,
            )
            SafeListItem(
                headlineContent = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_action_paste_as_link", "Paste as Link"))) },
                supportingContent = { Text(linkSummary) },
                leadingContent = { Icon(LinkpointIcons.Action.LinkSlurl, contentDescription = null) },
                modifier = Modifier.defaultMinSize(minHeight = 48.dp)
                    .themedEnabledState(pasteEnabled)
                    .semantics { contentDescription = pasteLinkCd }
                    .testTag("inventory_sheet_paste_as_link"),
                enabled = pasteEnabled,
                role = Role.Button,
                onClick = {
                    onPasteLinkIntoFolder(target.folder)
                },
            )
        }
    }
}
