package app.linkpoint.viewer.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.movableContentOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.OfflineOutboxPayload
import app.linkpoint.viewer.data.OfflineOutboxResult
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.PreserveScrollTopOnFold
import app.linkpoint.viewer.ui.components.ResponsiveLazyTileGrid
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.WIDE_GRID_MAX_COLUMNS
import app.linkpoint.viewer.ui.components.adaptiveGridMinCellSize
import app.linkpoint.viewer.ui.components.audioClickable
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.movableFocusPreserving
import app.linkpoint.viewer.ui.components.rememberMovableFocusController
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

@Composable
internal fun OfflineOutfitsTab(
    host: ViewerHost,
    account: OfflineHubAccountOption,
    hubHeaderContent: (@Composable () -> Unit)? = null,
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val fallbackTitle = stringResource(R.string.offline_hub_outfits_fallback_title)

    var searchQuery by rememberSaveable(account.canonicalScope) { mutableStateOf("") }
    var pinnedOnly by rememberSaveable(account.canonicalScope) { mutableStateOf(false) }
    var outfitStatus by remember(account.canonicalScope) { mutableStateOf<OfflineChatStatus?>(null) }
    var selectedDressingRoomOutfit by remember(account.canonicalScope) { mutableStateOf<OfflineOutfitEntry?>(null) }
    var lookbookRefreshRevision by remember(account.canonicalScope) { mutableIntStateOf(0) }
    val gridState = key(account.canonicalScope) { rememberLazyGridState() }

    val outboxRevision by host.offlineOutboxStore.revision.collectAsStateWithLifecycle()
    val queuedOutfitFolderIds by produceState<Set<java.util.UUID>>(
        initialValue = emptySet(),
        key1 = account.canonicalScope,
        key2 = outboxRevision,
    ) {
        value = withContext(Dispatchers.IO) {
            host.offlineOutboxStore.loadItems(account.canonicalScope)
                .mapNotNull { item ->
                    (item.payload as? OfflineOutboxPayload.DeferredOutfitEquip)?.folderUuidOrNull()
                }
                .toSet()
        }
    }

    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val outfits by produceState<List<OfflineOutfitEntry>?>(
        initialValue = null,
        key1 = account.canonicalScope,
        key2 = activeLocaleTags,
        key3 = Pair(defaultLocale, lookbookRefreshRevision),
    ) {
        value = withContext(Dispatchers.IO) {
            host.outfitLookbookStore.loadOfflineOutfits(
                accountScope = account.canonicalScope,
                locale = defaultLocale,
            )
        }
    }

    val allOutfits = outfits.orEmpty()
    var selectedTag by remember(account.canonicalScope) { mutableStateOf<OutfitTag?>(null) }
    var selectedColorArgb by remember(account.canonicalScope) { mutableStateOf<Int?>(null) }
    val availableTags = remember(allOutfits) {
        collectDistinctOutfitTags(allOutfits.map { it.tags })
    }
    val effectiveSelectedTag = remember(selectedTag, availableTags) {
        selectedTag?.takeIf { sel -> availableTags.any { it.matchesTag(sel) } }
    }
    val pinnedCount = remember(allOutfits) { allOutfits.count { it.isPinned } }
    val filteredOutfits = remember(allOutfits, searchQuery, pinnedOnly, fallbackTitle, effectiveSelectedTag, selectedColorArgb) {
        OfflineCompanionHubLogic.filterOutfits(
            entries = allOutfits,
            query = searchQuery,
            pinnedOnly = pinnedOnly,
            fallbackTitle = fallbackTitle,
            selectedTag = effectiveSelectedTag,
            targetColorArgb = selectedColorArgb,
        )
    }

    val useUnifiedScroll = hubHeaderContent != null || LocalWindowLayoutClass.current.isCompactHeight
    PreserveScrollTopOnFold(
        folded = useUnifiedScroll,
        isAtTop = { gridState.firstVisibleItemIndex == 0 && gridState.firstVisibleItemScrollOffset == 0 },
        requestScrollToTop = { gridState.requestScrollToItem(0) },
    )
    val listSpacing = LocalLinkpointLook.current.densityTokens.listSpacing
    val outfitsControls: @Composable () -> Unit = {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            ThemedSearchTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text(stringResource(R.string.offline_hub_outfits_search_label)) },
                placeholder = { Text(stringResource(R.string.offline_hub_outfits_search_placeholder)) },
                leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
                trailingIcon = if (searchQuery.isNotEmpty()) {
                    {
                        ThemedIconButton(
                            onClick = { searchQuery = "" },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("offline_hub_outfits_search_clear"),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.ClearInput,
                                contentDescription = stringResource(R.string.offline_hub_outfits_clear_search_cd),
                            )
                        }
                    }
                } else {
                    null
                },
                singleLine = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("offline_hub_outfits_search_input"),
            )

            ThemedFlowActionRow(
                modifier = Modifier
                    .selectableGroup()
                    .testTag("offline_hub_outfits_filters"),
                horizontalSpacing = 8.dp,
            ) {
                ThemedChip(
                    label = stringResource(R.string.offline_hub_outfits_filter_all, allOutfits.size),
                    selected = !pinnedOnly,
                    role = Role.Tab,
                    onClick = { pinnedOnly = false },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_hub_outfits_filter_all"),
                )
                ThemedChip(
                    label = stringResource(R.string.offline_hub_outfits_filter_pinned, pinnedCount),
                    selected = pinnedOnly,
                    role = Role.Tab,
                    onClick = { pinnedOnly = true },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("offline_hub_outfits_filter_pinned"),
                )
            }

            OutfitColorSwatchFilterBar(
                selectedColorArgb = selectedColorArgb,
                onSelectColorArgb = { selectedColorArgb = it },
                testTagPrefix = "offline_hub_outfits",
                onMatchColorClick = null,
            )

            OutfitTagFilterChipsRow(
                availableTags = availableTags,
                selectedTag = effectiveSelectedTag,
                onSelectTag = { selectedTag = it },
                testTagPrefix = "offline_hub_outfits",
            )

            outfitStatus?.let { currentStatus ->
                if (currentStatus.isError) {
                    ThemedInlineStatusBanner(
                        message = currentStatus.message,
                        tone = StatusBadgeTone.ERROR,
                        icon = LinkpointIcons.Status.ErrorOutline,
                        liveRegionMode = LiveRegionMode.Assertive,
                        modifier = Modifier.testTag("offline_hub_outfits_status"),
                    )
                } else {
                    Text(
                        text = currentStatus.message,
                        style = MaterialTheme.typography.labelMedium,
                        color = cs.primary,
                        modifier = Modifier
                            .linkpointPoliteStatus(currentStatus.message)
                            .testTag("offline_hub_outfits_status"),
                    )
                }
            }
        }
    }

    val emptyOutfitsTextRes = when {
        allOutfits.isEmpty() -> R.string.offline_hub_outfits_empty
        selectedColorArgb != null -> R.string.outfits_color_filter_empty
        searchQuery.isNotBlank() -> R.string.offline_hub_outfits_empty_search
        pinnedOnly -> R.string.offline_hub_outfits_empty_pinned
        else -> R.string.offline_hub_outfits_empty
    }

    val renderOutfitGridItems: androidx.compose.foundation.lazy.grid.LazyGridScope.() -> Unit = {
        items(filteredOutfits, key = { it.folderId }) { entry ->
            val outfitTitle = entry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
            OfflineOutfitCard(
                host = host,
                accountScope = account.canonicalScope,
                entry = entry,
                fallbackTitle = fallbackTitle,
                thumbnailRevision = lookbookRefreshRevision,
                targetColorArgb = selectedColorArgb,
                isQueuedForNextLogin = entry.folderId in queuedOutfitFolderIds,
                onOpenDressingRoom = { selectedDressingRoomOutfit = entry },
                onWearOnNextLogin = {
                    scope.launch {
                        val result = withContext(Dispatchers.IO) {
                            host.offlineOutboxStore.enqueueOutfitEquip(
                                accountScope = account.canonicalScope,
                                folderId = entry.folderId,
                                outfitTitle = outfitTitle,
                                replace = true,
                            )
                        }
                        outfitStatus = when (result) {
                            is OfflineOutboxResult.Ok -> OfflineChatStatus(
                                message = context.getString(
                                    R.string.offline_outbox_outfit_queued_status,
                                    outfitTitle,
                                ),
                                isError = false,
                            )

                            is OfflineOutboxResult.Error -> OfflineChatStatus(
                                message = formatOfflineOutboxError(context, result.code, result.detail),
                                isError = true,
                            )
                        }
                    }
                },
            )
        }
    }

    val latestOutfitsControls by rememberUpdatedState(outfitsControls)
    val controlsFocusController = rememberMovableFocusController(useUnifiedScroll)
    val currentControlsFocusController = rememberUpdatedState(controlsFocusController)
    val movableOutfitsControls = remember {
        movableContentOf {
            Box(modifier = Modifier.movableFocusPreserving(currentControlsFocusController.value)) {
                latestOutfitsControls()
            }
        }
    }

    if (useUnifiedScroll) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_outfits_tab"),
        ) {
            ResponsiveLazyTileGrid(
                minColumnWidth = adaptiveGridMinCellSize(156.dp),
                maxColumns = WIDE_GRID_MAX_COLUMNS,
                state = gridState,
                modifier = Modifier.fillMaxSize(),
                gridModifier = Modifier.testTag("offline_hub_outfits_grid"),
                horizontalArrangement = Arrangement.spacedBy(listSpacing),
                verticalArrangement = Arrangement.spacedBy(listSpacing),
                contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
            ) {
                if (hubHeaderContent != null) {
                    item(
                        key = "offline_hub_header",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        hubHeaderContent()
                    }
                }
                item(
                    key = "offline_hub_outfits_controls",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    movableOutfitsControls()
                }
                when {
                    outfits == null -> {
                        item(
                            key = "offline_hub_outfits_loading",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            SkeletonCardList(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = LocalLinkpointDensity.current.listSpacing),
                            )
                        }
                    }

                    filteredOutfits.isEmpty() -> {
                        item(
                            key = "offline_hub_outfits_empty",
                            span = { GridItemSpan(maxLineSpan) },
                        ) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(
                                        vertical = LocalLinkpointDensity.current.sectionSpacing + LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                    )
                                    .testTag("offline_hub_outfits_empty"),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = stringResource(emptyOutfitsTextRes),
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = cs.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    else -> renderOutfitGridItems()
                }
            }
        }
    } else {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .testTag("offline_hub_outfits_tab"),
            verticalArrangement = Arrangement.spacedBy(listSpacing),
        ) {
            movableOutfitsControls()

            when {
                outfits == null -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        contentAlignment = Alignment.TopStart,
                    ) {
                        SkeletonCardList(modifier = Modifier.fillMaxWidth())
                    }
                }

                filteredOutfits.isEmpty() -> {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                            .testTag("offline_hub_outfits_empty"),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = stringResource(emptyOutfitsTextRes),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }

                else -> {
                    ResponsiveLazyTileGrid(
                        minColumnWidth = adaptiveGridMinCellSize(156.dp),
                        maxColumns = WIDE_GRID_MAX_COLUMNS,
                        state = gridState,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f),
                        gridModifier = Modifier.testTag("offline_hub_outfits_grid"),
                        horizontalArrangement = Arrangement.spacedBy(listSpacing),
                        verticalArrangement = Arrangement.spacedBy(listSpacing),
                        contentPadding = PaddingValues(bottom = LocalLinkpointDensity.current.cardPadding),
                        content = renderOutfitGridItems,
                    )
                }
            }
        }
    }

    selectedDressingRoomOutfit?.let { previewEntry ->
        val previewTitle = previewEntry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
        OfflineDressingRoomSheet(
            host = host,
            account = account,
            entry = previewEntry,
            fallbackTitle = fallbackTitle,
            isQueuedForNextLogin = previewEntry.folderId in queuedOutfitFolderIds,
            onQueueForNextLogin = {
                scope.launch {
                    val result = withContext(Dispatchers.IO) {
                        host.offlineOutboxStore.enqueueOutfitEquip(
                            accountScope = account.canonicalScope,
                            folderId = previewEntry.folderId,
                            outfitTitle = previewTitle,
                            replace = true,
                        )
                    }
                    outfitStatus = when (result) {
                        is OfflineOutboxResult.Ok -> OfflineChatStatus(
                            message = context.getString(
                                R.string.offline_outbox_outfit_queued_status,
                                previewTitle,
                            ),
                            isError = false,
                        )

                        is OfflineOutboxResult.Error -> OfflineChatStatus(
                            message = formatOfflineOutboxError(context, result.code, result.detail),
                            isError = true,
                        )
                    }
                }
            },
            onThumbnailSaved = { lookbookRefreshRevision += 1 },
            onDismiss = { selectedDressingRoomOutfit = null },
        )
    }
}

@Composable
private fun OfflineOutfitCard(
    host: ViewerHost,
    accountScope: String,
    entry: OfflineOutfitEntry,
    fallbackTitle: String,
    thumbnailRevision: Int,
    targetColorArgb: Int?,
    isQueuedForNextLogin: Boolean,
    onOpenDressingRoom: () -> Unit,
    onWearOnNextLogin: () -> Unit,
) {
    val displayTitle = entry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
    val thumbnailBitmap by produceState<Bitmap?>(
        initialValue = null,
        key1 = accountScope,
        key2 = entry.folderId,
        key3 = Pair(entry.hasThumbnail, thumbnailRevision),
    ) {
        value = if (entry.hasThumbnail) {
            withContext(Dispatchers.IO) {
                host.outfitLookbookStore.loadThumbnailBitmap(accountScope, entry.folderId)
            }
        } else {
            null
        }
    }
    val imageBitmap = remember(thumbnailBitmap) {
        thumbnailBitmap?.takeIf { !it.isRecycled }?.asImageBitmap()
    }

    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("offline_hub_outfit_card_${entry.folderId}"),
        contentPadding = PaddingValues(0.dp), // guardrail-allow-zero-padding: full-bleed 4:3 outfit thumbnail header
    ) {
        val contentCs = MaterialTheme.colorScheme
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(4f / 3f)
                    .clip(LocalLinkpointLook.current.cardShape)
                    .background(contentCs.surfaceContainerHigh),
                contentAlignment = Alignment.Center,
            ) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .audioClickable(
                            role = Role.Button,
                            onClickLabel = stringResource(R.string.offline_dressing_room_open_preview_cd, displayTitle),
                            onClick = onOpenDressingRoom,
                        )
                        .testTag("offline_hub_outfit_preview_${entry.folderId}"),
                    contentAlignment = Alignment.Center,
                ) {
                    if (imageBitmap != null) {
                        Image(
                            bitmap = imageBitmap,
                            contentDescription = displayTitle,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        Icon(
                            imageVector = LinkpointIcons.Avatar.Outfit,
                            contentDescription = null,
                            tint = contentCs.onSurfaceVariant,
                            modifier = Modifier
                                .size(28.dp)
                                .testTag("offline_hub_outfit_fallback_icon_${entry.folderId}"),
                        )
                    }
                }
                if (entry.isPinned) {
                    ThemedSurface(
                        shape = LocalLinkpointLook.current.badgeShape,
                        containerColor = contentCs.primaryContainer,
                        modifier = Modifier
                            .align(Alignment.TopEnd)
                            .padding(LocalLinkpointDensity.current.menuItemVerticalPadding)
                            .testTag("offline_hub_outfit_pinned_${entry.folderId}"),
                    ) {
                        Row(
                            modifier = Modifier.padding(
                                horizontal = LocalLinkpointDensity.current.textButtonHorizontalPadding,
                                vertical = 3.dp,
                            ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
                        ) {
                            Icon(
                                imageVector = LinkpointIcons.Action.Pin,
                                contentDescription = null,
                                tint = contentCs.onPrimaryContainer,
                                modifier = Modifier.size(12.dp),
                            )
                            Text(
                                text = stringResource(R.string.offline_hub_outfits_pinned_badge),
                                style = MaterialTheme.typography.labelSmall,
                                color = contentCs.onPrimaryContainer,
                            )
                        }
                    }
                }
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(
                        start = LocalLinkpointDensity.current.listSpacing,
                        end = LocalLinkpointDensity.current.listSpacing,
                        bottom = LocalLinkpointDensity.current.rowVerticalPadding,
                    ),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.microSpacing),
            ) {
                Text(
                    text = displayTitle,
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Medium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                entry.itemCount?.let { count ->
                    Text(
                        text = pluralStringResource(
                            UiComponentsR.plurals.world_outfit_lookbook_item_count,
                            count,
                            count,
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = contentCs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                OutfitDominantPaletteRow(
                    dominantColors = entry.dominantColors,
                    targetColorArgb = targetColorArgb,
                    modifier = Modifier.testTag("offline_hub_outfit_palette_${entry.folderId}"),
                )
                OutfitTagBadgesRow(
                    tags = entry.tags,
                    modifier = Modifier.testTag("offline_hub_outfit_tags_${entry.folderId}"),
                )
                val wearActionLabel = stringResource(
                    if (isQueuedForNextLogin) {
                        R.string.offline_hub_outfits_queued_next_login
                    } else {
                        R.string.offline_hub_outfits_wear_next_login
                    },
                )
                ThemedButton(
                    onClick = onWearOnNextLogin,
                    variant = if (isQueuedForNextLogin) ThemedButtonVariant.TONAL else ThemedButtonVariant.OUTLINED,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 6.dp)
                        .defaultMinSize(minHeight = 48.dp)
                        .semantics { stateDescription = wearActionLabel }
                        .testTag("offline_hub_outfit_wear_next_login_${entry.folderId}"),
                ) {
                    if (isQueuedForNextLogin) {
                        Icon(
                            imageVector = LinkpointIcons.Status.Confirm,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        text = wearActionLabel,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}
