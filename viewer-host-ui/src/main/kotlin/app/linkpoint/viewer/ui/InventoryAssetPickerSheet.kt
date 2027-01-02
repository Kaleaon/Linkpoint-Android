package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveList
import app.linkpoint.viewer.ui.components.CompactChromeAdaptiveListSection
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.LocalModalTransitionCloseAudio
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.resolveThemedCardRuleAwareHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/**
 * Reusable modal bottom sheet backed by `session.inventory` for picking a Texture
 * ([InventoryActionLogic.ASSET_TEXTURE]) or PBR Material ([InventoryActionLogic.ASSET_MATERIAL])
 * directly inside Build Studio.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventoryAssetPickerSheet(
    host: ViewerHost,
    assetType: Int,
    title: String,
    onSelect: (assetId: UUID, itemName: String) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    onFetchFolder: suspend (UUID, Boolean) -> Unit = { folderId, force ->
        host.session.fetchInventoryFolder(folderId, force = force)
    },
) {
    val session = host.session
    val context = LocalContext.current
    val inv by session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)

    var useLibrary by remember(assetType) { mutableStateOf(false) }
    val effectiveUseLibrary = useLibrary && inv.libraryRootId != null
    val activeRootId = if (effectiveUseLibrary) inv.libraryRootId else inv.rootId
    val defaultFolderId = remember(assetType, effectiveUseLibrary, inv.rootId, inv.libraryRootId, inv.folders) {
        BuildStudioTextureLogic.defaultFolderIdForAssetType(inv, assetType, useLibrary = effectiveUseLibrary)
    }
    var currentFolderId by remember(assetType, effectiveUseLibrary, activeRootId) { mutableStateOf(defaultFolderId) }
    var hasUserNavigated by remember(assetType, effectiveUseLibrary, activeRootId) { mutableStateOf(false) }
    var searchQuery by remember(assetType) { mutableStateOf("") }
    val fetchState = rememberInventoryPickerFetchState(assetType, effectiveUseLibrary)

    LaunchedEffect(defaultFolderId, hasUserNavigated) {
        if (!hasUserNavigated && defaultFolderId != null && (currentFolderId == null || currentFolderId == activeRootId)) {
            currentFolderId = defaultFolderId
        }
    }

    LaunchedEffect(currentFolderId, fetchState.retryNonce, rlvaInventoryLocked) {
        fetchState.clearError()
        if (rlvaInventoryLocked) {
            fetchState.clearAll()
            return@LaunchedEffect
        }
        val folderId = currentFolderId ?: return@LaunchedEffect
        val isManualRefresh = fetchState.consumeManualRefresh()
        val shouldFetch = isManualRefresh || folderId !in inv.loaded
        if (!shouldFetch) return@LaunchedEffect
        val _ = fetchState.runFetch(context = context, logTag = "InventoryAssetPicker") {
            onFetchFolder(folderId, isManualRefresh)
        }
    }

    val activeFolderId = currentFolderId ?: activeRootId
    val isBlankQuery = searchQuery.isBlank()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val browseVisible = remember(inv, activeFolderId, assetType, isBlankQuery, activeLocaleTags, defaultLocale, rlvaInventoryLocked) {
        if (rlvaInventoryLocked || !isBlankQuery || activeFolderId == null) {
            InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList())
        } else {
            BuildStudioTextureLogic.filterPickerEntries(
                state = inv,
                currentFolderId = activeFolderId,
                assetType = assetType,
                query = "",
                locale = defaultLocale,
            )
        }
    }
    var asyncVisible by remember(assetType) { mutableStateOf<InventoryVisibleEntries?>(null) }
    var lastAsyncQuery by remember(assetType) { mutableStateOf(searchQuery) }
    LaunchedEffect(inv, activeFolderId, assetType, searchQuery, activeLocaleTags, defaultLocale, rlvaInventoryLocked) {
        if (rlvaInventoryLocked || searchQuery.isBlank() || activeFolderId == null) {
            asyncVisible = null
            lastAsyncQuery = searchQuery
            return@LaunchedEffect
        }
        val queryChanged = searchQuery != lastAsyncQuery
        lastAsyncQuery = searchQuery
        val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
            queryChanged = queryChanged,
            isCrawling = crawlProgress.isCrawling,
            hasPreviousResult = asyncVisible != null,
        )
        if (debounceMs > 0L) {
            delay(debounceMs)
        }
        asyncVisible = BuildStudioTextureLogic.filterPickerEntriesOffMainThread(
            state = inv,
            currentFolderId = activeFolderId,
            assetType = assetType,
            query = searchQuery,
            dispatcher = Dispatchers.Default,
            locale = defaultLocale,
        )
    }
    val visible = if (rlvaInventoryLocked) {
        InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList())
    } else if (isBlankQuery) {
        browseVisible
    } else {
        asyncVisible ?: InventoryVisibleEntries(
            isGlobalSearch = true,
            folders = emptyList(),
            items = emptyList(),
        )
    }
    val breadcrumbs = remember(inv, activeFolderId, rlvaInventoryLocked) {
        if (rlvaInventoryLocked || activeFolderId == null) {
            emptyList()
        } else {
            BuildStudioTextureLogic.breadcrumbPath(inv, activeFolderId)
        }
    }
    val parentFolderId = activeFolderId?.let { inv.folders[it]?.parentId }

    ThemedBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        paneTitleText = title,
        compactHeightScrollAdaptive = true,
        compactBodyHeaderReserve = 200.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        modifier = modifier.testTag("inventory_asset_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        val contentCs = MaterialTheme.colorScheme
        val emitModalCloseAudio = LocalModalTransitionCloseAudio.current
        val isUnifiedScroll = LocalCompactChromeUnifiedScroll.current
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                .padding(bottom = LocalLinkpointDensity.current.sectionSpacing),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = contentCs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
                ThemedIconButton(
                    onClick = {
                        emitModalCloseAudio?.invoke()
                        onDismiss()
                    },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("inventory_picker_close"),
                    // ui-audio-quiet: closing asset picker sheet emits modal close transition audio
                    playInteractionSound = false,
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_close", "Close")),
                        tint = contentCs.onSurfaceVariant,
                    )
                }
            }

            if (rlvaInventoryLocked) {
                RlvaLockedModalPlaceholder(
                    title = stringResource(ViewerResourceBridge.stringResByName("more_inventory_label", "Inventory")),
                    message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_inventory_locked_message", "Inventory access is currently restricted by an active RLVa session.")),
                    onEmergencyClear = { session.clearRlvaRestrictions() },
                    onDisableRlva = { host.setRlvaEnabled(false) },
                    modifier = Modifier.testTag("inventory_picker_rlva_locked"),
                )
                return@Column
            }

            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(UiComponentsR.string.world_build_studio_picker_search_hint)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .worldTextInputFocus(host.worldInput)
                    .testTag("inventory_picker_search"),
            )

            if (inv.libraryRootId != null) {
                ThemedFlowActionRow(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("inventory_picker_root_switcher"),
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.listSpacing,
                    itemVerticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedChip(
                        selected = !effectiveUseLibrary,
                        onClick = {
                            if (effectiveUseLibrary) {
                                useLibrary = false
                                hasUserNavigated = false
                                currentFolderId = BuildStudioTextureLogic.defaultFolderIdForAssetType(
                                    inv,
                                    assetType,
                                    useLibrary = false,
                                )
                            }
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_picker_root_my_inventory", "My Inventory"))) },
                        modifier = Modifier.testTag("inventory_picker_root_personal"),
                    )
                    ThemedChip(
                        selected = effectiveUseLibrary,
                        onClick = {
                            if (!effectiveUseLibrary) {
                                useLibrary = true
                                hasUserNavigated = false
                                currentFolderId = BuildStudioTextureLogic.defaultFolderIdForAssetType(
                                    inv,
                                    assetType,
                                    useLibrary = true,
                                )
                            }
                        },
                        label = { Text(stringResource(ViewerResourceBridge.stringResByName("inventory_tab_library", "Library"))) },
                        modifier = Modifier.testTag("inventory_picker_root_library"),
                    )
                }
            }

            if (!visible.isGlobalSearch && activeFolderId != null) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                ) {
                    if (parentFolderId != null && activeFolderId != inv.rootId && activeFolderId != inv.libraryRootId) {
                        ThemedIconButton(
                            onClick = {
                                hasUserNavigated = true
                                currentFolderId = parentFolderId
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("inventory_picker_up"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Nav.Back,
                                contentDescription = stringResource(UiComponentsR.string.world_build_studio_picker_up),
                                tint = contentCs.primary,
                            )
                        }
                    }
                    val folderFallback = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_folder_fallback", "Folder"))
                    val pathText = breadcrumbs.joinToString(" / ") { it.name.ifBlank { folderFallback } }
                        .ifBlank { stringResource(UiComponentsR.string.world_build_studio_picker_root) }
                    Text(
                        text = pathText,
                        style = MaterialTheme.typography.labelMedium,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedIconButton(
                        onClick = { fetchState.retry() },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("inventory_picker_refresh"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Refresh,
                            contentDescription = stringResource(UiComponentsR.string.world_build_studio_picker_refresh),
                            tint = contentCs.primary,
                        )
                    }
                }
            }

            ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

            if (fetchState.isLoading) {
                Text(
                    text = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_picker_loading", "Loading folder contents…")),
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier.linkpointPoliteStatus(),
                )
            }

            val activeFolderLoadError = fetchState.errorMessage?.takeIf { !visible.isGlobalSearch && !fetchState.isLoading }
            InventoryPickerFetchErrorBanner(
                fetchState = fetchState,
                visible = !visible.isGlobalSearch,
                testTag = "inventory_picker_error_banner",
            )

            if (visible.folders.isEmpty() && visible.items.isEmpty() && !fetchState.isLoading && activeFolderLoadError == null) {
                ThemedSurface(
                    containerColor = contentCs.surfaceContainerLow,
                    shape = LocalLinkpointLook.current.tileShape,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_picker_empty", "No matching assets in this folder. Open a subfolder or search loaded inventory.")),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        modifier = Modifier.padding(LocalLinkpointDensity.current.menuItemHorizontalPadding),
                    )
                }
            } else if (visible.folders.isNotEmpty() || visible.items.isNotEmpty()) {
                val renderFolderRow: @Composable (app.linkpoint.core.model.InventoryFolder) -> Unit = { folder ->
                    ThemedSurface(
                        onClick = {
                            hasUserNavigated = true
                            currentFolderId = folder.id
                        },
                        containerColor = contentCs.surfaceContainerLow,
                        shape = LocalLinkpointLook.current.tileShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .semantics { role = Role.Button }
                            .testTag("inventory_picker_folder_${folder.id}"),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                        look = LocalLinkpointLook.current,
                                        defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                    ),
                                    vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Inventory.Folder,
                                contentDescription = null,
                                tint = contentCs.primary,
                            )
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.bodyMedium,
                                color = contentCs.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
                val renderItemRow: @Composable (app.linkpoint.core.model.InventoryItem) -> Unit = { item ->
                    val resolvedAssetId = BuildStudioTextureLogic.resolvePickerAssetId(inv, item)
                    if (resolvedAssetId != null) {
                        val displayName = BuildStudioTextureLogic.resolvePickerDisplayName(inv, item)
                        ThemedSurface(
                            onClick = {
                                onSelect(resolvedAssetId, displayName)
                                onDismiss()
                            },
                            containerColor = contentCs.surfaceContainerHigh,
                            shape = LocalLinkpointLook.current.tileShape,
                            modifier = Modifier
                                .fillMaxWidth()
                                .defaultMinSize(minHeight = 48.dp)
                                .semantics { role = Role.Button }
                                .testTag("inventory_picker_item_${item.id}"),
                        ) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        horizontal = resolveThemedCardRuleAwareHorizontalPadding(
                                            look = LocalLinkpointLook.current,
                                            defaultHorizontal = LocalLinkpointDensity.current.screenPadding,
                                        ),
                                        vertical = LocalLinkpointDensity.current.rowVerticalPadding,
                                    ),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = if (assetType == InventoryActionLogic.ASSET_MATERIAL) {
                                        LinkpointIcons.Layout.Layers
                                    } else {
                                        LinkpointIcons.Inventory.Texture
                                    },
                                    contentDescription = null,
                                    tint = contentCs.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = displayName,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = contentCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = resolvedAssetId.toString(),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentCs.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
                CompactChromeAdaptiveList(
                    sections = listOf(
                        CompactChromeAdaptiveListSection(
                            id = "folders",
                            items = visible.folders,
                            key = { "folder_${it.id}" },
                            itemContent = { _, folder -> renderFolderRow(folder) },
                        ),
                        CompactChromeAdaptiveListSection(
                            id = "items",
                            items = visible.items,
                            key = { "item_${it.id}" },
                            itemContent = { _, item -> renderItemRow(item) },
                        ),
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .then(if (isUnifiedScroll) Modifier else Modifier.weight(1f, fill = false))
                        .testTag("inventory_picker_list"),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
                )
            }
        }
    }
}
