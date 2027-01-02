package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.InventoryCrawlProgress
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.model.WornWearable
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.data.*
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun InventoryLoadingEffects(
    host: ViewerHost,
    instanceId: String,
    displayLabel: String,
    uiState: InventoryUiState,
    inv: InventoryState,
    root: UUID,
    libraryRoot: UUID?,
    isLibraryTab: Boolean,
    libraryMissing: Boolean,
    path: List<UUID>,
    libraryPath: List<UUID>,
    onPathChange: (List<UUID>) -> Unit,
    onLibraryPathChange: (List<UUID>) -> Unit,
    filterQuery: String,
    activePath: List<UUID>,
    current: UUID,
    filterState: InventoryFilterState,
    wornWearables: Map<WearableType, List<WornWearable>>,
    wornAttachmentIds: Set<UUID>,
    crawlProgress: InventoryCrawlProgress,
    minCreationDateSec: Int,
    nowEpochSec: Long,
    lastLogoffEpochSec: Long?,
    loginEpochSec: Long?,
    clearActiveSelection: () -> Unit,
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    isBrowseMode: Boolean,
    isLoaded: Boolean,
    reduceMotion: Boolean,
    listState: LazyListState,
    gridState: LazyGridState,
    leadingHeaderItemCount: Int,
    defaultLoadError: String,
) {
    with(uiState) {
        val ctx = LocalContext.current
        // Keep current navigation path valid with full parent ancestry if a folder was moved or deleted.
        LaunchedEffect(inv.folders, path) {
            val reconciled = InventoryActionLogic.reconcileNavigationPath(inv, path)
            if (reconciled != path) {
                onPathChange(reconciled)
            }
        }

        LaunchedEffect(inv.folders, inv.libraryRootId, libraryPath) {
            val reconciled = InventoryActionLogic.reconcileNavigationPath(inv, libraryPath, rootId = inv.libraryRootId)
            if (reconciled != libraryPath) {
                onLibraryPathChange(reconciled)
            }
        }

        // Clear active selections whenever the visible view context changes so hidden off-screen entries are never mutated.
        LaunchedEffect(filterState, path, libraryPath, filterQuery, selectedAssetTypes, recentWindow) {
            clearActiveSelection()
        }

        // Prune deleted or missing IDs from multi-select state whenever inventory updates.
        LaunchedEffect(inv, selectionState.selectedIds) {
            if (selectionState.selectedIds.isNotEmpty()) {
                val pruned = InventoryActionLogic.pruneSelection(selectionState, inv)
                if (pruned != selectionState) {
                    selectionState = pruned
                }
            }
        }

        val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
        val defaultLocale = Locale.getDefault()
        val hasActiveQuery = filterQuery.isNotBlank()
        val creatorNamesRevision = if (!isBrowseMode && hasActiveQuery) {
            host.session.inventoryCreatorNamesRevision.collectAsStateWithLifecycle().value
        } else {
            0L
        }
        LaunchedEffect(
            isBrowseMode,
            inv,
            current,
            filterQuery,
            filterState,
            wornWearables,
            wornAttachmentIds,
            selectedAssetTypes,
            minCreationDateSec,
            nowEpochSec,
            lastLogoffEpochSec,
            loginEpochSec,
            sortOrder,
            sortSystemFoldersToTop,
            alwaysSortFoldersByName,
            creatorNamesRevision,
            itemTags,
            activeLocaleTags,
            defaultLocale,
        ) {
            if (isBrowseMode) {
                asyncVisible = null
                resolvedSearchKnownNames = emptyMap()
                lastAsyncQuery = filterQuery
                return@LaunchedEffect
            }
            val queryChanged = filterQuery != lastAsyncQuery
            lastAsyncQuery = filterQuery
            val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
                queryChanged = queryChanged,
                isCrawling = crawlProgress.isCrawling,
                hasPreviousResult = asyncVisible != null,
            )
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            val currentKnownNames = if (hasActiveQuery) host.session.knownNames.value else emptyMap()
            resolvedSearchKnownNames = currentKnownNames
            asyncVisible = InventoryActionLogic.resolveVisibleEntriesOffMainThread(
                state = inv,
                currentFolderId = current,
                query = filterQuery,
                filter = filterState,
                wornWearables = wornWearables,
                wornAttachmentIds = wornAttachmentIds,
                selectedAssetTypes = selectedAssetTypes,
                minCreationDateSec = minCreationDateSec,
                sortOrder = sortOrder,
                knownNames = currentKnownNames,
                dispatcher = Dispatchers.Default,
                locale = defaultLocale,
                nowEpochSec = nowEpochSec,
                lastLogoffEpochSec = lastLogoffEpochSec,
                loginEpochSec = loginEpochSec,
                systemFoldersToTop = sortSystemFoldersToTop,
                alwaysSortFoldersByName = alwaysSortFoldersByName,
                itemTags = itemTags,
            )
        }

        // Fetch a folder's contents the first time it is opened, when invalidated, or whenever the user taps Refresh.
        LaunchedEffect(current, current in inv.loaded, inventoryLoadAttempt, forceRefreshNonce) {
            if (libraryMissing) {
                loading = false
                error = null
                canRetryInventoryLoad = false
                return@LaunchedEffect
            }
            val isForcedRefresh = forceRefreshNonce != lastHandledRefreshNonce
            if (isForcedRefresh) {
                lastHandledRefreshNonce = forceRefreshNonce
            }
            if (!isForcedRefresh && current in inv.loaded) {
                error = null
                canRetryInventoryLoad = false
                lastFailedRefreshFolderId = null
                return@LaunchedEffect
            }
            loading = true
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            try {
                host.session.fetchInventoryFolder(current, force = isForcedRefresh)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
                canRetryInventoryLoad = true
                lastFailedRefreshFolderId = current
            } finally {
                loading = false
            }
        }

        // Fetch notecard asset text whenever a notecard is opened or retried.
        val resolvedReadingNotecard = readingNotecard?.let { inv.resolveItem(it) }
        val readingNotecardId = readingNotecard?.id
        val resolvedReadingNotecardAssetId = resolvedReadingNotecard?.assetId
        LaunchedEffect(readingNotecardId, resolvedReadingNotecardAssetId, notecardReloadNonce) {
            val card = readingNotecard ?: return@LaunchedEffect
            notecardLoading = true
            notecardError = null
            notecardBody = null
            notecardEmbeddedItemsBlock = null
            notecardEmbeddedItemCount = 0
            notecardEmbeddedItems = emptyList()
            try {
                val parsed = if (card.parentId == Messages.NULL_UUID) {
                    val assetId = card.assetId
                        ?: throw java.io.IOException(ctx.getString(FeatureInventoryR.string.social_inventory_notecard_no_asset_id))
                    host.session.fetchNotecardByAssetId(assetId)
                } else {
                    host.session.fetchNotecard(card)
                }
                notecardBody = parsed.bodyText
                notecardEmbeddedItemsBlock = parsed.embeddedItemsBlock
                notecardEmbeddedItemCount = parsed.embeddedItemCount
                notecardEmbeddedItems = parsed.embeddedItems
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                notecardError = if (e is IllegalStateException && !host.session.rlva.canViewNote()) {
                    ctx.getString(FeatureInventoryR.string.core_notice_rlva_viewnote_restricted)
                } else {
                    e.toUserFacingError(ctx, fallbackResId = FeatureInventoryR.string.social_inventory_notecard_load_failed)
                }
            } finally {
                notecardLoading = false
            }
        }

        // Fetch existing notecard text before opening the editor so failures never overwrite with blank text.
        val editingNotecardItemId = editingNotecardItem?.id
        LaunchedEffect(editingNotecardItemId, editingNotecardReloadNonce) {
            val card = editingNotecardItem ?: return@LaunchedEffect
            editingNotecardLoading = true
            editingNotecardError = null
            try {
                val existing = host.session.fetchNotecard(card)
                editingNotecardItem = null
                notecardEditorMode = NotecardEditMode.Edit(
                    item = card,
                    initialText = existing.bodyText,
                    embeddedItemsBlock = existing.embeddedItemsBlock,
                    embeddedItemCount = existing.embeddedItemCount,
                    embeddedItems = existing.embeddedItems,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                editingNotecardError = if (e is IllegalStateException && !host.session.rlva.canViewNote()) {
                    ctx.getString(FeatureInventoryR.string.core_notice_rlva_viewnote_restricted)
                } else {
                    e.toUserFacingError(ctx, fallbackResId = FeatureInventoryR.string.social_inventory_notecard_load_failed)
                }
            } finally {
                editingNotecardLoading = false
            }
        }

        LaunchedEffect(pendingScrollTarget, folders, items, isBrowseMode, isLoaded, current, leadingHeaderItemCount) {
            val target = pendingScrollTarget ?: return@LaunchedEffect
            if (!isBrowseMode) return@LaunchedEffect
            val expectedFolderId = target.navigationPath.lastOrNull()
                ?: if (target.isLibrary) libraryRoot else root
            if (expectedFolderId != current) return@LaunchedEffect
            val entryIndex = if (target.isFolder) {
                folders.indexOfFirst { it.id == target.targetId }
            } else {
                val itemIdx = items.indexOfFirst { it.id == target.targetId }
                if (itemIdx >= 0) folders.size + itemIdx else -1
            }
            if (entryIndex >= 0) {
                val scrollIndex = leadingHeaderItemCount + entryIndex
                if (layoutMode == InventoryLayoutMode.GRID) {
                    if (reduceMotion) {
                        gridState.scrollToItem(scrollIndex)
                    } else {
                        gridState.animateScrollToItem(scrollIndex)
                    }
                } else if (reduceMotion) {
                    listState.scrollToItem(scrollIndex)
                } else {
                    listState.animateScrollToItem(scrollIndex)
                }
                highlightedEntryId = target.targetId
                pendingScrollTarget = null
            } else if (isLoaded) {
                pendingScrollTarget = null
            }
        }

        // Pin active navigation path so LRU eviction never drops the visible folder or its breadcrumbs.
        LaunchedEffect(host.session, instanceId, isLibraryTab, root, libraryRoot, activePath) {
            val activeRoot = if (isLibraryTab) libraryRoot else root
            host.session.setActiveInventoryPath(
                instanceId,
                buildList(activePath.size + 1) {
                    if (activeRoot != null) add(activeRoot)
                    addAll(activePath)
                },
            )
        }

        // Start throttled background folder crawl while at least one InventoryScreen is open;
        // stop only when the last open inventory pane disposes.
        DisposableEffect(host.session, instanceId) {
            val shouldStartCrawl = host.inventoryPaneCoordinator.onPaneMounted(
                instanceId = instanceId,
                displayLabel = displayLabel,
            )
            if (shouldStartCrawl) {
                host.session.startInventoryCrawl()
            }
            onDispose {
                host.session.clearActiveInventoryPath(instanceId)
                val shouldStopCrawl = host.inventoryPaneCoordinator.onPaneUnmounted(instanceId)
                if (shouldStopCrawl) {
                    host.session.stopInventoryCrawl()
                }
            }
        }

        // Eagerly load Inbox (typeDefault == 50) or Current Outfit (typeDefault == 46) when those tabs are opened or invalidated.
        val eagerTabTargetFolderId = InventoryActionLogic.eagerLoadTargetFolderId(inv, filterState.tab)
        LaunchedEffect(filterState.tab, eagerTabTargetFolderId, eagerTabTargetFolderId != null && eagerTabTargetFolderId in inv.loaded) {
            val targetFolderId = eagerTabTargetFolderId ?: return@LaunchedEffect
            if (targetFolderId in inv.loaded) return@LaunchedEffect
            loading = true
            error = null
            canRetryInventoryLoad = false
            lastFailedRefreshFolderId = null
            try {
                host.session.fetchInventoryFolder(targetFolderId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                error = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
                canRetryInventoryLoad = true
                lastFailedRefreshFolderId = targetFolderId
            } finally {
                loading = false
            }
        }
    }
}
