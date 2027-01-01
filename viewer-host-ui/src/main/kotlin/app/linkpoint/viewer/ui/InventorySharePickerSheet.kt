package app.linkpoint.viewer.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Messages
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.theme.themedBorderTint
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AsyncActionFeedback
import app.linkpoint.viewer.ui.components.LinkpointInlineStatusBanner
import app.linkpoint.viewer.ui.components.LocalCompactChromeUnifiedScroll
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedDividerStyle
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.linkpointHeading
import app.linkpoint.viewer.ui.components.linkpointPoliteStatus
import app.linkpoint.viewer.ui.components.rememberThemedControlStateTokens
import app.linkpoint.viewer.ui.components.themedAudioClickable
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import app.linkpoint.viewer.uicomponents.R as UiComponentsR

/** Validation result for a candidate inventory item or folder inside [InventorySharePickerSheet]. */
data class InventoryShareCandidateEvaluation(
    val canShare: Boolean,
    val requiresNoCopyConfirm: Boolean,
    val hasUnloadedSubtree: Boolean,
    val blockedReason: InventoryShareBlockedReason?,
)

/** Validation result for a candidate inventory item inside [GroupNoticeAttachmentPickerSheet]. */
data class GroupNoticeAttachmentEvaluation(
    val canAttach: Boolean,
    val blockedReason: GroupNoticeAttachmentBlockedReason?,
)

/** Quick-access folder shortcut displayed in [InventoryPickerBrowserContent]. */
data class InventoryPickerQuickAccessFolder(
    val folderId: UUID,
    val label: String,
    val isMatchedPurchase: Boolean = false,
)

/** Row-level item eligibility projection for the shared [InventoryPickerBrowserContent]. */
data class InventoryPickerItemPresentation(
    val isEligible: Boolean,
    val blockedReason: String?,
)

/** Row-level folder action projection for the shared [InventoryPickerBrowserContent]. */
data class InventoryPickerFolderAction(
    val canTrigger: Boolean,
    val enabled: Boolean,
    val blockedReason: String?,
    val contentDescription: String,
    val onClick: () -> Unit,
)

/** Row-level trailing item action projection for [InventoryPickerBrowserContent] (e.g. explicit Share button). */
data class InventoryPickerItemAction(
    val canTrigger: Boolean,
    val enabled: Boolean,
    val contentDescription: String,
    val onClick: () -> Unit,
)

/**
 * Pure, JVM-testable filtering and validation logic for [InventorySharePickerSheet] and
 * [GroupNoticeAttachmentPickerSheet].
 */
object InventorySharePickerLogic {
    /** True when the picker is allowed to send inventory offers to [recipientId]. */
    fun canOpenForRecipient(
        isConnected: Boolean,
        selfId: UUID?,
        recipientId: UUID,
        rlvaAllowsShare: Boolean = true,
    ): Boolean = isConnected && rlvaAllowsShare && recipientId != Messages.NULL_UUID && recipientId != selfId

    /** Resolves direct child folders and direct items inside [currentFolderId] without scanning other folders. */
    fun browseFolderEntries(
        state: InventoryState,
        currentFolderId: UUID,
        locale: Locale = Locale.getDefault(),
        itemFilter: ((InventoryItem) -> Boolean)? = null,
    ): InventoryVisibleEntries = InventoryVisibleEntries(
        isGlobalSearch = false,
        folders = InventoryActionLogic.directChildren(state, currentFolderId, locale),
        items = state.items[currentFolderId].orEmpty()
            .let { items -> if (itemFilter != null) items.filter(itemFilter) else items }
            .sortedWith(InventoryActionLogic.itemNameComparator(locale = locale)),
    )

    /**
     * Resolves the active personal folder to display, falling back to [InventoryState.rootId]
     * when [currentFolderId] is `null`, belongs to the grid Library, or is absent from
     * [InventoryState.folders].
     */
    fun resolveActiveFolderId(
        state: InventoryState,
        currentFolderId: UUID?,
    ): UUID? = currentFolderId
        ?.takeUnless { state.isLibraryFolder(it) || it !in state.folders }
        ?: state.rootId

    /**
     * Builds quick-access folder shortcuts for matched buyer listing folders, the Marketplace
     * Listings root folder, and top Marketplace listing folders present in [state].
     */
    fun buildQuickAccessFolders(
        state: InventoryState,
        matchedListingFolderIds: List<UUID>,
        slmListings: List<MarketplaceListing>,
        marketplaceRootLabel: String,
        locale: Locale = Locale.getDefault(),
        maxAdditionalListings: Int = 4,
    ): List<InventoryPickerQuickAccessFolder> {
        val trashId = state.trashFolderId()
        fun isAccessiblePersonalFolder(folderId: UUID): Boolean = folderId in state.folders &&
            !state.isLibraryFolder(folderId) &&
            folderId != trashId &&
            !state.isFolderInTrash(folderId)

        val seen = LinkedHashSet<UUID>()
        val result = ArrayList<InventoryPickerQuickAccessFolder>()
        for (folderId in matchedListingFolderIds) {
            if (!isAccessiblePersonalFolder(folderId) || !seen.add(folderId)) continue
            val folder = state.folders[folderId] ?: continue
            val _ = result.add(
                InventoryPickerQuickAccessFolder(
                    folderId = folderId,
                    label = folder.name.ifBlank { marketplaceRootLabel },
                    isMatchedPurchase = true,
                ),
            )
        }
        val mktRootId = state.marketplaceListingsFolderId()
        if (mktRootId != null && isAccessiblePersonalFolder(mktRootId) && seen.add(mktRootId)) {
            val mktFolder = state.folders[mktRootId]
            val _ = result.add(
                InventoryPickerQuickAccessFolder(
                    folderId = mktRootId,
                    label = mktFolder?.name?.takeIf { it.isNotBlank() } ?: marketplaceRootLabel,
                    isMatchedPurchase = false,
                ),
            )
        }
        if (maxAdditionalListings > 0) {
            val rows = MarketplaceListingsLogic.buildMarketplaceListingRows(
                state = state,
                slmListings = slmListings,
                locale = locale,
            )
            var added = 0
            for (row in rows) {
                if (added >= maxAdditionalListings) break
                val targetFolderId = row.versionFolderId?.takeIf(::isAccessiblePersonalFolder)
                    ?: row.folderId?.takeIf(::isAccessiblePersonalFolder)
                    ?: continue
                if (!seen.add(targetFolderId)) continue
                val _ = result.add(
                    InventoryPickerQuickAccessFolder(
                        folderId = targetFolderId,
                        label = row.folderName.ifBlank { state.folders[targetFolderId]?.name.orEmpty() },
                        isMatchedPurchase = false,
                    ),
                )
                added += 1
            }
        }
        return result
    }

    /**
     * Resolves visible folders and items for inventory pickers:
     * - When [query] is blank, shows direct child folders and direct items inside [currentFolderId].
     * - When [query] is non-blank, searches across loaded personal inventory folders and items
     *   (excluding root, Library, Trash, and Current Outfit subtrees).
     */
    fun filterEntries(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        locale: Locale = Locale.getDefault(),
        itemFilter: ((InventoryItem) -> Boolean)? = null,
    ): InventoryVisibleEntries {
        val trimmed = query.trim()
        return if (trimmed.isEmpty()) {
            browseFolderEntries(state, currentFolderId, locale = locale, itemFilter = itemFilter)
        } else {
            val trashId = state.trashFolderId()
            val matchingFolders = ArrayList<InventoryFolder>()
            for (folder in state.folders.values) {
                if (folder.id == state.rootId ||
                    state.isLibraryFolder(folder.id) ||
                    folder.id == trashId ||
                    state.isFolderInTrash(folder.id) ||
                    state.isCurrentOutfitFolder(folder.id)
                ) {
                    continue
                }
                if (folder.name.contains(trimmed, ignoreCase = true)) {
                    val _ = matchingFolders.add(folder)
                }
            }
            if (matchingFolders.size > 1) {
                matchingFolders.sortWith(InventoryActionLogic.folderNameComparator(locale = locale))
            }

            val matchingItems = ArrayList<InventoryItem>()
            for ((folderId, list) in state.items.entries) {
                if (folderId == trashId ||
                    state.isFolderInTrash(folderId) ||
                    state.isLibraryFolder(folderId) ||
                    state.isCurrentOutfitFolder(folderId)
                ) {
                    continue
                }
                val isKnownPersonalFolder = folderId in state.folders
                for (i in 0 until list.size) {
                    val item = list[i]
                    if (!isKnownPersonalFolder || item.parentId != folderId) {
                        if (state.isLibraryItem(item) ||
                            state.isItemInTrash(item) ||
                            state.isItemInCurrentOutfit(item)
                        ) {
                            continue
                        }
                    }
                    if (itemFilter != null && !itemFilter(item)) {
                        continue
                    }
                    if (item.name.contains(trimmed, ignoreCase = true) ||
                        item.description.contains(trimmed, ignoreCase = true)
                    ) {
                        val _ = matchingItems.add(item)
                    }
                }
            }
            if (matchingItems.size > 1) {
                matchingItems.sortWith(InventoryActionLogic.itemNameComparator(locale = locale))
            }
            InventoryVisibleEntries(
                isGlobalSearch = true,
                folders = matchingFolders,
                items = matchingItems,
            )
        }
    }

    /** Runs [filterEntries] off the main thread on [dispatcher] (defaults to [Dispatchers.Default]). */
    suspend fun filterEntriesOffMainThread(
        state: InventoryState,
        currentFolderId: UUID,
        query: String,
        dispatcher: CoroutineDispatcher = Dispatchers.Default,
        locale: Locale = Locale.getDefault(),
        itemFilter: ((InventoryItem) -> Boolean)? = null,
    ): InventoryVisibleEntries = withContext(dispatcher) {
        filterEntries(
            state = state,
            currentFolderId = currentFolderId,
            query = query,
            locale = locale,
            itemFilter = itemFilter,
        )
    }

    /** Evaluates whether [item] can be attached to a group notice using [InventoryActionLogic] rules. */
    fun evaluateGroupNoticeAttachment(
        state: InventoryState,
        item: InventoryItem,
        rlvaAllowsShare: Boolean = true,
    ): GroupNoticeAttachmentEvaluation {
        val blockedReason = InventoryActionLogic.groupNoticeAttachmentValidationError(
            state = state,
            item = item,
            rlvaAllowsShare = rlvaAllowsShare,
        )
        return GroupNoticeAttachmentEvaluation(
            canAttach = blockedReason == null,
            blockedReason = blockedReason,
        )
    }

    /** Evaluates whether [item] can be offered to another resident using [InventoryActionLogic] rules. */
    fun evaluateItem(
        state: InventoryState,
        item: InventoryItem,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = emptySet(),
    ): InventoryShareCandidateEvaluation {
        val target = InventoryTarget.Item(item)
        val caps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = target,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        val validationError = InventoryActionLogic.shareValidationError(
            state = state,
            target = target,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        val canGive = InventoryActionLogic.canGiveItem(item)
        val blockedReason = validationError
            ?: if (!canGive) {
                if (item.isLink) {
                    InventoryShareBlockedReason.LINK_ITEM
                } else {
                    InventoryShareBlockedReason.NON_TRANSFERABLE_ITEM
                }
            } else if (!caps.canShare) {
                InventoryShareBlockedReason.ITEM_CANNOT_BE_SHARED
            } else {
                null
            }
        val canShare = blockedReason == null && caps.canShare && canGive
        return InventoryShareCandidateEvaluation(
            canShare = canShare,
            requiresNoCopyConfirm = canShare && caps.requiresNoCopyTransferConfirm,
            hasUnloadedSubtree = false,
            blockedReason = blockedReason,
        )
    }

    /** Evaluates whether [folder] can be offered to another resident using [InventoryActionLogic] rules. */
    fun evaluateFolder(
        state: InventoryState,
        folder: InventoryFolder,
        rlvaAllowsShare: Boolean = true,
        activeWornItemIds: Set<UUID> = emptySet(),
    ): InventoryShareCandidateEvaluation {
        val target = InventoryTarget.Folder(folder)
        val caps = InventoryActionLogic.capabilitiesFor(
            state = state,
            target = target,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        val validationError = InventoryActionLogic.shareValidationError(
            state = state,
            target = target,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        val blockedReason = validationError
            ?: if (!caps.canShare) {
                InventoryShareBlockedReason.FOLDER_CANNOT_BE_SHARED
            } else {
                null
            }
        val canShare = blockedReason == null && caps.canShare
        return InventoryShareCandidateEvaluation(
            canShare = canShare,
            requiresNoCopyConfirm = canShare && caps.requiresNoCopyTransferConfirm,
            hasUnloadedSubtree = canShare && caps.hasUnloadedShareSubtree,
            blockedReason = blockedReason,
        )
    }
}

/**
 * Shared modal bottom sheet backed by `session.inventory` for offering an inventory item or folder
 * directly to a target resident from 1-to-1 IM, resident profiles, or friend detail sheets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InventorySharePickerSheet(
    host: ViewerHost,
    target: ViewerHost.InventoryShareTarget,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val inv by session.inventory.collectAsStateWithLifecycle()
    val wornWearables by session.wornWearables.collectAsStateWithLifecycle()
    val wornAttachmentIds by session.wornAttachmentIds.collectAsStateWithLifecycle()
    val activeWornItemIds = remember(inv, wornWearables, wornAttachmentIds) {
        inv.activeWornItemIds(
            wornWearables = wornWearables,
            wornAttachmentIds = wornAttachmentIds,
        )
    }
    val crawlProgress by session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val marketplaceState by session.marketplaceListings.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions, target.recipientId) {
        !rlvaEnabled || session.rlva.canShare(target.recipientId)
    }
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_title", "Share with %1\$s"), target.recipientName)
    val closeCd = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_close_cd", "Close share picker"))

    ThemedBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "inventory_share_picker_close",
        closeContentDescription = closeCd,
        compactBodyHeaderReserve = 180.dp * currentEffectiveFontScale().coerceAtLeast(1f),
        scrollableBody = false,
        modifier = modifier.testTag("inventory_share_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        InventorySharePickerSheetContent(
            inv = inv,
            isConnected = isConnected,
            selfId = session.selfId,
            recipientId = target.recipientId,
            recipientName = target.recipientName,
            activeWornItemIds = activeWornItemIds,
            rlvaAllowsShare = rlvaAllowsShare,
            rlvaInventoryLocked = rlvaInventoryLocked,
            onRlvaEmergencyClear = { session.clearRlvaRestrictions() },
            onRlvaDisable = { host.setRlvaEnabled(false) },
            onFetchFolder = { folderId -> session.fetchInventoryFolder(folderId) },
            onFetchSubtree = { folderId -> session.fetchInventorySubtreeAsync(folderId) },
            onShareItem = { itemId, recipientId, recipientName ->
                val _ = session.shareInventoryItem(itemId, recipientId, recipientName)
            },
            onShareFolder = { folderId, recipientId, recipientName ->
                val _ = session.shareInventoryFolderAsync(folderId, recipientId, recipientName)
            },
            onReportFeedback = { message, isError ->
                host.reportInventoryShareFeedback(
                    recipientId = target.recipientId,
                    message = message,
                    isError = isError,
                )
            },
            onDismiss = onDismiss,
            searchFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
            isCrawling = crawlProgress.isCrawling,
            showHeader = false,
            initialFolderId = target.initialFolderId,
            matchedListingFolderIds = target.matchedListingFolderIds,
            marketplaceListings = marketplaceState.listings,
        )
    }
}

/**
 * Modal bottom sheet backed by `session.inventory` for picking a single Copy + Transfer inventory
 * item to attach to a group notice from [PostGroupNoticeDialog].
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun GroupNoticeAttachmentPickerSheet(
    host: ViewerHost,
    onSelectItem: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val session = host.session
    val inv by session.inventory.collectAsStateWithLifecycle()
    val crawlProgress by session.inventoryCrawlProgress.collectAsStateWithLifecycle()
    val sessionState by session.state.collectAsStateWithLifecycle()
    val isConnected = sessionState == ConnectionState.CONNECTED
    val rlvaEnabled by host.rlvaEnabled.collectAsStateWithLifecycle()
    val rlvaRestrictions by session.rlvaRestrictions.collectAsStateWithLifecycle()
    val rlvaInventoryLocked = remember(rlvaEnabled, rlvaRestrictions) {
        rlvaEnabled && !session.rlva.canOpenInventory()
    }
    val rlvaAllowsShare = remember(rlvaEnabled, rlvaRestrictions) {
        !rlvaEnabled || session.rlva.canShare()
    }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val title = stringResource(ViewerResourceBridge.stringResByName("group_notice_attachment_picker_title", "Attach Inventory Item"))
    val closeCd = stringResource(ViewerResourceBridge.stringResByName("group_notice_attachment_picker_close_cd", "Close attachment picker"))

    ThemedBottomSheet(
        title = title,
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        onClose = onDismiss,
        closeTestTag = "group_notice_attachment_picker_close",
        closeContentDescription = closeCd,
        compactBodyHeaderReserve = 180.dp,
        scrollableBody = false,
        modifier = modifier.testTag("group_notice_attachment_picker_sheet"),
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
    ) {
        GroupNoticeAttachmentPickerSheetContent(
            inv = inv,
            isConnected = isConnected,
            onFetchFolder = { folderId -> session.fetchInventoryFolder(folderId) },
            onSelectItem = onSelectItem,
            onDismiss = onDismiss,
            searchFieldModifier = Modifier.worldTextInputFocus(host.worldInput),
            isCrawling = crawlProgress.isCrawling,
            rlvaAllowsShare = rlvaAllowsShare,
            rlvaInventoryLocked = rlvaInventoryLocked,
            onRlvaEmergencyClear = { session.clearRlvaRestrictions() },
            onRlvaDisable = { host.setRlvaEnabled(false) },
            showHeader = false,
        )
    }
}

@Composable
fun GroupNoticeAttachmentPickerSheetContent(
    inv: InventoryState,
    isConnected: Boolean,
    onFetchFolder: suspend (UUID) -> Unit,
    onSelectItem: (InventoryItem) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    searchFieldModifier: Modifier = Modifier,
    isCrawling: Boolean = false,
    rlvaAllowsShare: Boolean = true,
    rlvaInventoryLocked: Boolean = false,
    onRlvaEmergencyClear: () -> Unit = {},
    onRlvaDisable: () -> Unit = {},
    showHeader: Boolean = true,
) {
    val context = LocalContext.current
    var inlineFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    val title = stringResource(ViewerResourceBridge.stringResByName("group_notice_attachment_picker_title", "Attach Inventory Item"))
    val closeCd = stringResource(ViewerResourceBridge.stringResByName("group_notice_attachment_picker_close_cd", "Close attachment picker"))
    val copyTransferRequiredMsg = stringResource(UiComponentsR.string.inventory_share_group_notice_copy_transfer_required)
    val rlvaBlockedMsg = stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_share_restricted", "Sharing inventory is blocked by RLVa restrictions."))
    val guardMessage = if (!rlvaAllowsShare) rlvaBlockedMsg else null

    InventoryPickerBrowserContent(
        inv = inv,
        isConnected = isConnected,
        isCrawling = isCrawling,
        title = title,
        closeContentDescription = closeCd,
        testTagPrefix = "group_notice_attachment_picker",
        showHeader = showHeader,
        guardMessage = guardMessage,
        inlineFeedback = inlineFeedback,
        onDismissInlineFeedback = { inlineFeedback = AsyncActionFeedback.Idle },
        onFetchFolder = onFetchFolder,
        onDismiss = onDismiss,
        itemActionEnabled = rlvaAllowsShare,
        evaluateItem = { item ->
            val eval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(
                state = inv,
                item = item,
                rlvaAllowsShare = rlvaAllowsShare,
            )
            InventoryPickerItemPresentation(
                isEligible = eval.canAttach,
                blockedReason = if (!rlvaAllowsShare) {
                    rlvaBlockedMsg
                } else {
                    eval.blockedReason?.let { context.getString(it.messageResId) }
                },
            )
        },
        onItemClick = { item ->
            val eval = InventorySharePickerLogic.evaluateGroupNoticeAttachment(
                state = inv,
                item = item,
                rlvaAllowsShare = rlvaAllowsShare,
            )
            if (eval.canAttach) {
                inlineFeedback = AsyncActionFeedback.Idle
                onSelectItem(item)
                onDismiss()
            } else {
                inlineFeedback = AsyncActionFeedback.Error(
                    if (!rlvaAllowsShare) {
                        rlvaBlockedMsg
                    } else {
                        eval.blockedReason?.let { context.getString(it.messageResId) } ?: copyTransferRequiredMsg
                    },
                )
            }
        },
        folderActionFor = null,
        modifier = modifier,
        searchFieldModifier = searchFieldModifier,
        rlvaInventoryLocked = rlvaInventoryLocked,
        onRlvaEmergencyClear = onRlvaEmergencyClear,
        onRlvaDisable = onRlvaDisable,
    )
}

@Composable
fun InventorySharePickerSheetContent(
    inv: InventoryState,
    isConnected: Boolean,
    selfId: UUID?,
    recipientId: UUID,
    recipientName: String,
    onFetchFolder: suspend (UUID) -> Unit,
    onFetchSubtree: suspend (UUID) -> Unit,
    onShareItem: (itemId: UUID, recipientId: UUID, recipientName: String) -> Unit,
    onShareFolder: suspend (folderId: UUID, recipientId: UUID, recipientName: String) -> Unit,
    onReportFeedback: (message: String, isError: Boolean) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
    searchFieldModifier: Modifier = Modifier,
    isCrawling: Boolean = false,
    activeWornItemIds: Set<UUID> = emptySet(),
    rlvaAllowsShare: Boolean = true,
    rlvaInventoryLocked: Boolean = false,
    onRlvaEmergencyClear: () -> Unit = {},
    onRlvaDisable: () -> Unit = {},
    showHeader: Boolean = true,
    initialFolderId: UUID? = null,
    matchedListingFolderIds: List<UUID> = emptyList(),
    marketplaceListings: List<MarketplaceListing> = emptyList(),
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val title = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_title", "Share with %1\$s"), recipientName)
    val closeCd = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_close_cd", "Close share picker"))
    val disconnectedMsg = stringResource(ViewerResourceBridge.stringResByName("shell_reconnecting_action_unavailable", "Reconnecting to simulator. Please wait until connected."))
    val invalidRecipientMsg = stringResource(UiComponentsR.string.inventory_share_picker_invalid_recipient)
    val rlvaBlockedMsg = stringResource(ViewerResourceBridge.stringResByName("core_notice_rlva_share_restricted", "Sharing inventory is blocked by RLVa restrictions."))
    val shareFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_share_failed", "Could not share item."))
    val subtreeLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_share_subtree_load_failed", "Could not load all subfolder contents. Try again before sharing."))
    val marketplaceRootLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_tab_marketplace", "Marketplace"))
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()
    val quickAccessFolders = remember(
        inv,
        matchedListingFolderIds,
        marketplaceListings,
        marketplaceRootLabel,
        activeLocaleTags,
        defaultLocale,
    ) {
        InventorySharePickerLogic.buildQuickAccessFolders(
            state = inv,
            matchedListingFolderIds = matchedListingFolderIds,
            slmListings = marketplaceListings,
            marketplaceRootLabel = marketplaceRootLabel,
            locale = defaultLocale,
        )
    }

    var sending by remember { mutableStateOf(false) }
    var inlineFeedback by remember { mutableStateOf<AsyncActionFeedback>(AsyncActionFeedback.Idle) }
    var pendingTarget by remember { mutableStateOf<InventoryTarget?>(null) }

    LaunchedEffect(rlvaInventoryLocked) {
        if (rlvaInventoryLocked) {
            pendingTarget = null
        }
    }

    val recipientEligible = InventorySharePickerLogic.canOpenForRecipient(
        isConnected = isConnected,
        selfId = selfId,
        recipientId = recipientId,
        rlvaAllowsShare = rlvaAllowsShare,
    )
    val guardMessage = when {
        !isConnected -> disconnectedMsg
        recipientId == Messages.NULL_UUID || recipientId == selfId -> invalidRecipientMsg
        !rlvaAllowsShare -> rlvaBlockedMsg
        else -> null
    }

    fun dispatchItemShare(item: InventoryItem) {
        if (rlvaInventoryLocked) return
        if (guardMessage != null) {
            inlineFeedback = AsyncActionFeedback.Error(guardMessage)
            return
        }
        val eval = InventorySharePickerLogic.evaluateItem(
            state = inv,
            item = item,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        if (!eval.canShare) {
            inlineFeedback = AsyncActionFeedback.Error(
                eval.blockedReason?.let { context.getString(it.messageResId) } ?: shareFailedMsg,
            )
            return
        }
        sending = true
        try {
            onShareItem(item.id, recipientId, recipientName)
            val successMsg = context.getString(ViewerResourceBridge.stringResByName("inventory_share_success", "Offered \\\"%1\$s\\\" to %2\$s."), item.name, recipientName)
            onReportFeedback(successMsg, false)
            onDismiss()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            val msg = e.toUserFacingError(context, fallbackMessage = shareFailedMsg, logTag = "InventorySharePickerSheet")
            inlineFeedback = AsyncActionFeedback.Error(msg)
            onReportFeedback(msg, true)
        } finally {
            sending = false
        }
    }

    fun dispatchFolderShare(folder: InventoryFolder) {
        if (rlvaInventoryLocked) return
        if (guardMessage != null) {
            inlineFeedback = AsyncActionFeedback.Error(guardMessage)
            return
        }
        val eval = InventorySharePickerLogic.evaluateFolder(
            state = inv,
            folder = folder,
            rlvaAllowsShare = rlvaAllowsShare,
            activeWornItemIds = activeWornItemIds,
        )
        if (!eval.canShare) {
            inlineFeedback = AsyncActionFeedback.Error(
                eval.blockedReason?.let { context.getString(it.messageResId) } ?: shareFailedMsg,
            )
            return
        }
        scope.launch {
            sending = true
            inlineFeedback = AsyncActionFeedback.Running(
                context.getString(UiComponentsR.string.inventory_share_picker_sending, folder.name, recipientName),
            )
            try {
                onShareFolder(folder.id, recipientId, recipientName)
                inlineFeedback = AsyncActionFeedback.Idle
                val successMsg = context.getString(ViewerResourceBridge.stringResByName("inventory_share_success", "Offered \\\"%1\$s\\\" to %2\$s."), folder.name, recipientName)
                onReportFeedback(successMsg, false)
                onDismiss()
            } catch (e: CancellationException) {
                inlineFeedback = AsyncActionFeedback.Idle
                throw e
            } catch (e: Exception) {
                val msg = e.toUserFacingError(context, fallbackMessage = shareFailedMsg, logTag = "InventorySharePickerSheet")
                inlineFeedback = AsyncActionFeedback.Error(msg)
                onReportFeedback(msg, true)
            } finally {
                sending = false
            }
        }
    }

    // Confirmation dialog for any item or folder target (with unloaded subtree prefetch).
    pendingTarget?.takeUnless { rlvaInventoryLocked }?.let { target ->
        when (target) {
            is InventoryTarget.Item -> {
                val eval = remember(inv, target.item, rlvaAllowsShare, activeWornItemIds) {
                    InventorySharePickerLogic.evaluateItem(
                        state = inv,
                        item = target.item,
                        rlvaAllowsShare = rlvaAllowsShare,
                        activeWornItemIds = activeWornItemIds,
                    )
                }
                val blocked = guardMessage ?: eval.blockedReason?.let { stringResource(it.messageResId) }
                val showNoCopyWarning = blocked == null && eval.requiresNoCopyConfirm
                ThemedDialog(
                    title = stringResource(
                        if (showNoCopyWarning) {
                            ViewerResourceBridge.stringResByName("inventory_share_nocopy_title", "Give no-copy item?")
                        } else {
                            UiComponentsR.string.inventory_share_picker_item_confirm_title
                        },
                    ),
                    onDismissRequest = { if (!sending) pendingTarget = null },
                    canDismiss = !sending,
                    confirmButton = {
                        ThemedButton(
                            enabled = blocked == null && !sending && recipientEligible,
                            onClick = {
                                pendingTarget = null
                                dispatchItemShare(target.item)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag(
                                    if (showNoCopyWarning) {
                                        "inventory_share_picker_nocopy_confirm"
                                    } else {
                                        "inventory_share_picker_item_confirm"
                                    },
                                ),
                        ) {
                            Text(
                                stringResource(
                                    if (showNoCopyWarning) {
                                        ViewerResourceBridge.stringResByName("inventory_share_nocopy_confirm", "Give Item")
                                    } else {
                                        UiComponentsR.string.inventory_share_picker_item_confirm_action
                                    },
                                ),
                            )
                        }
                    },
                    dismissButton = {
                        ThemedButton(
                            enabled = !sending,
                            onClick = { pendingTarget = null },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_share_picker_confirm_cancel"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                        }
                    },
                ) {
                    when {
                        blocked != null -> {
                            ThemedInlineStatusBanner(
                                message = blocked,
                                tone = StatusBadgeTone.ERROR,
                                liveRegionMode = LiveRegionMode.Assertive,
                                modifier = Modifier.testTag("inventory_share_picker_confirm_blocked"),
                            )
                        }

                        showNoCopyWarning -> {
                            Text(
                                text = stringResource(
                                    ViewerResourceBridge.stringResByName("inventory_share_nocopy_body", "\\\"%1\$s\\\" is no-copy. Giving it to %2\$s will permanently remove it from your inventory."),
                                    target.item.name,
                                    recipientName,
                                ),
                                modifier = Modifier.testTag("inventory_share_picker_nocopy_body"),
                            )
                        }

                        else -> {
                            Text(
                                text = stringResource(
                                    ViewerResourceBridge.stringResByName("inventory_share_picker_item_confirm_body", "Send \\\"%1\$s\\\" to %2\$s?"),
                                    target.item.name,
                                    recipientName,
                                ),
                                modifier = Modifier.testTag("inventory_share_picker_item_confirm_body"),
                            )
                        }
                    }
                }
            }

            is InventoryTarget.Folder -> {
                val eval = remember(inv, target.folder, rlvaAllowsShare, activeWornItemIds) {
                    InventorySharePickerLogic.evaluateFolder(
                        state = inv,
                        folder = target.folder,
                        rlvaAllowsShare = rlvaAllowsShare,
                        activeWornItemIds = activeWornItemIds,
                    )
                }
                var subtreeLoadInProgress by remember(target.id) { mutableStateOf(false) }
                var subtreeLoadError by remember(target.id) { mutableStateOf<String?>(null) }

                LaunchedEffect(target.id, eval.hasUnloadedSubtree, isConnected) {
                    if (isConnected && eval.hasUnloadedSubtree && subtreeLoadError == null) {
                        subtreeLoadInProgress = true
                        try {
                            onFetchSubtree(target.folder.id)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            subtreeLoadError = e.toUserFacingError(
                                context,
                                fallbackMessage = subtreeLoadFailedMsg,
                                logTag = "InventorySharePickerSheet",
                            )
                        } finally {
                            subtreeLoadInProgress = false
                        }
                    }
                }

                val isVerifying =
                    subtreeLoadInProgress || (isConnected && eval.hasUnloadedSubtree && subtreeLoadError == null)
                val blocked = when {
                    guardMessage != null -> guardMessage
                    subtreeLoadError != null -> subtreeLoadError
                    !eval.canShare -> eval.blockedReason?.let { stringResource(it.messageResId) } ?: shareFailedMsg
                    else -> null
                }
                val showNoCopyWarning = !isVerifying && blocked == null && eval.requiresNoCopyConfirm

                ThemedDialog(
                    title = stringResource(
                        if (showNoCopyWarning) {
                            ViewerResourceBridge.stringResByName("inventory_share_nocopy_title", "Give no-copy item?")
                        } else {
                            UiComponentsR.string.inventory_share_picker_folder_confirm_title
                        },
                    ),
                    onDismissRequest = { if (!sending) pendingTarget = null },
                    canDismiss = !sending,
                    confirmButton = {
                        ThemedButton(
                            enabled = !isVerifying && blocked == null && !sending && recipientEligible,
                            onClick = {
                                pendingTarget = null
                                dispatchFolderShare(target.folder)
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_share_picker_folder_confirm"),
                        ) {
                            Text(
                                stringResource(
                                    if (showNoCopyWarning) {
                                        ViewerResourceBridge.stringResByName("inventory_share_nocopy_confirm", "Give Item")
                                    } else {
                                        UiComponentsR.string.inventory_share_picker_folder_confirm_action
                                    },
                                ),
                            )
                        }
                    },
                    dismissButton = {
                        ThemedButton(
                            enabled = !sending,
                            onClick = { pendingTarget = null },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("inventory_share_picker_confirm_cancel"),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                        }
                    },
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    when {
                        isVerifying -> {
                            Text(
                                text = stringResource(ViewerResourceBridge.stringResByName("inventory_share_verifying_subfolders", "Checking subfolder contents…")),
                                color = contentCs.onSurfaceVariant,
                                modifier = Modifier
                                    .linkpointPoliteStatus()
                                    .testTag("inventory_share_picker_verifying"),
                            )
                        }

                        blocked != null -> {
                            ThemedInlineStatusBanner(
                                message = blocked,
                                tone = StatusBadgeTone.ERROR,
                                liveRegionMode = LiveRegionMode.Assertive,
                                modifier = Modifier.testTag("inventory_share_picker_confirm_blocked"),
                            )
                        }

                        showNoCopyWarning -> {
                            Text(
                                text = stringResource(
                                    ViewerResourceBridge.stringResByName("inventory_share_nocopy_body", "\\\"%1\$s\\\" is no-copy. Giving it to %2\$s will permanently remove it from your inventory."),
                                    target.folder.name,
                                    recipientName,
                                ),
                                modifier = Modifier.testTag("inventory_share_picker_nocopy_body"),
                            )
                        }

                        else -> {
                            Text(
                                text = stringResource(
                                    UiComponentsR.string.inventory_share_picker_folder_confirm_body,
                                    target.folder.name,
                                    recipientName,
                                ),
                                modifier = Modifier.testTag("inventory_share_picker_folder_body"),
                            )
                        }
                    }
                }
            }
        }
    }

    InventoryPickerBrowserContent(
        inv = inv,
        isConnected = isConnected,
        isCrawling = isCrawling,
        title = title,
        closeContentDescription = closeCd,
        testTagPrefix = "inventory_share_picker",
        showHeader = showHeader,
        guardMessage = guardMessage,
        inlineFeedback = inlineFeedback,
        onDismissInlineFeedback = { inlineFeedback = AsyncActionFeedback.Idle },
        onFetchFolder = onFetchFolder,
        onDismiss = onDismiss,
        itemActionEnabled = recipientEligible && !sending,
        evaluateItem = { item ->
            val eval = InventorySharePickerLogic.evaluateItem(
                state = inv,
                item = item,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
            )
            InventoryPickerItemPresentation(
                isEligible = eval.canShare,
                blockedReason = eval.blockedReason?.let { context.getString(it.messageResId) },
            )
        },
        onItemClick = { item ->
            if (!sending) {
                val itemEval = InventorySharePickerLogic.evaluateItem(
                    state = inv,
                    item = item,
                    rlvaAllowsShare = rlvaAllowsShare,
                    activeWornItemIds = activeWornItemIds,
                )
                inlineFeedback = AsyncActionFeedback.Error(
                    guardMessage
                        ?: itemEval.blockedReason?.let { context.getString(it.messageResId) }
                        ?: shareFailedMsg,
                )
            }
        },
        itemActionFor = { item ->
            val itemEval = InventorySharePickerLogic.evaluateItem(
                state = inv,
                item = item,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
            )
            InventoryPickerItemAction(
                canTrigger = itemEval.canShare && recipientEligible,
                enabled = !sending && recipientEligible,
                contentDescription = context.getString(
                    UiComponentsR.string.inventory_share_picker_item_share_cd,
                    item.name,
                ),
                onClick = {
                    if (guardMessage != null) {
                        inlineFeedback = AsyncActionFeedback.Error(guardMessage)
                    } else if (itemEval.canShare) {
                        inlineFeedback = AsyncActionFeedback.Idle
                        pendingTarget = InventoryTarget.Item(item)
                    } else {
                        inlineFeedback = AsyncActionFeedback.Error(
                            itemEval.blockedReason?.let { context.getString(it.messageResId) }
                                ?: shareFailedMsg,
                        )
                    }
                },
            )
        },
        folderActionFor = { folder ->
            val folderEval = InventorySharePickerLogic.evaluateFolder(
                state = inv,
                folder = folder,
                rlvaAllowsShare = rlvaAllowsShare,
                activeWornItemIds = activeWornItemIds,
            )
            InventoryPickerFolderAction(
                canTrigger = folderEval.canShare && recipientEligible,
                enabled = !sending && recipientEligible,
                blockedReason = if (!folderEval.canShare) {
                    folderEval.blockedReason?.let { context.getString(it.messageResId) }
                } else {
                    null
                },
                contentDescription = context.getString(
                    UiComponentsR.string.inventory_share_picker_folder_share_cd,
                    folder.name,
                ),
                onClick = {
                    if (folderEval.canShare) {
                        inlineFeedback = AsyncActionFeedback.Idle
                        pendingTarget = InventoryTarget.Folder(folder)
                    } else {
                        inlineFeedback = AsyncActionFeedback.Error(
                            folderEval.blockedReason?.let { context.getString(it.messageResId) }
                                ?: shareFailedMsg,
                        )
                    }
                },
            )
        },
        modifier = modifier,
        searchFieldModifier = searchFieldModifier,
        rlvaInventoryLocked = rlvaInventoryLocked,
        onRlvaEmergencyClear = onRlvaEmergencyClear,
        onRlvaDisable = onRlvaDisable,
        initialFolderId = initialFolderId,
        quickAccessFolders = quickAccessFolders,
    )
}

/**
 * Shared folder-browsable, off-main-thread searchable inventory browser core reused by
 * [InventorySharePickerSheetContent] (1-to-1 item/folder sharing),
 * [GroupNoticeAttachmentPickerSheetContent] (single-item group notice attachments), and
 * [NotecardAttachmentPickerSheetContent] (single-item notecard attachments).
 */
@Composable
fun InventoryPickerBrowserContent(
    inv: InventoryState,
    isConnected: Boolean,
    isCrawling: Boolean,
    title: String,
    closeContentDescription: String,
    testTagPrefix: String,
    guardMessage: String?,
    inlineFeedback: AsyncActionFeedback,
    onDismissInlineFeedback: () -> Unit,
    onFetchFolder: suspend (UUID) -> Unit,
    onDismiss: () -> Unit,
    itemActionEnabled: Boolean,
    evaluateItem: (InventoryItem) -> InventoryPickerItemPresentation,
    onItemClick: (InventoryItem) -> Unit,
    folderActionFor: ((InventoryFolder) -> InventoryPickerFolderAction)?,
    modifier: Modifier = Modifier,
    searchFieldModifier: Modifier = Modifier,
    itemActionFor: ((InventoryItem) -> InventoryPickerItemAction)? = null,
    iconForAssetType: (Int) -> ImageVector = ::sharePickerIconForAssetType,
    emptyFolderMessage: String? = null,
    noSearchMatchesMessage: String? = null,
    searchLabel: String? = null,
    upContentDescription: String? = null,
    rlvaInventoryLocked: Boolean = false,
    onRlvaEmergencyClear: () -> Unit = {},
    onRlvaDisable: () -> Unit = {},
    itemFilter: ((InventoryItem) -> Boolean)? = null,
    showHeader: Boolean = true,
    initialFolderId: UUID? = null,
    quickAccessFolders: List<InventoryPickerQuickAccessFolder> = emptyList(),
) {
    val cs = MaterialTheme.colorScheme
    val context = LocalContext.current
    val folderLoadFailedMsg = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_folder_load_failed", "Could not load folder contents. Try again."))
    val defaultEmptyMsg = stringResource(UiComponentsR.string.inventory_share_picker_empty)
    val resolvedEmptyFolderMsg = emptyFolderMessage ?: defaultEmptyMsg
    val resolvedNoSearchMatchesMsg = noSearchMatchesMessage ?: resolvedEmptyFolderMsg
    val resolvedSearchLabel = searchLabel ?: stringResource(UiComponentsR.string.inventory_share_picker_search_hint)
    val resolvedUpCd = upContentDescription ?: stringResource(UiComponentsR.string.world_build_studio_picker_up)

    var currentFolderId by remember(inv.rootId, initialFolderId) {
        mutableStateOf(initialFolderId ?: inv.rootId)
    }
    var searchQuery by remember { mutableStateOf("") }
    var loadingFolder by remember { mutableStateOf(false) }
    var folderLoadError by remember { mutableStateOf<String?>(null) }
    var refreshNonce by remember { mutableIntStateOf(0) }
    var handledRefreshNonce by remember { mutableIntStateOf(0) }
    var asyncSearchVisible by remember { mutableStateOf<InventoryVisibleEntries?>(null) }
    var lastSearchQuery by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }

    val activeFolderId = InventorySharePickerLogic.resolveActiveFolderId(inv, currentFolderId)

    LaunchedEffect(activeFolderId, refreshNonce, isConnected, rlvaInventoryLocked) {
        folderLoadError = null
        if (rlvaInventoryLocked) {
            loadingFolder = false
            return@LaunchedEffect
        }
        if (!isConnected) return@LaunchedEffect
        val folderId = activeFolderId ?: return@LaunchedEffect
        val isManualRefresh = refreshNonce != handledRefreshNonce
        handledRefreshNonce = refreshNonce
        val shouldFetch = isManualRefresh || folderId !in inv.loaded
        if (!shouldFetch) return@LaunchedEffect
        loadingFolder = true
        try {
            onFetchFolder(folderId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            folderLoadError = e.toUserFacingError(
                context,
                fallbackMessage = folderLoadFailedMsg,
                logTag = "InventorySharePickerSheet",
            )
        } finally {
            loadingFolder = false
        }
    }

    val trimmedQuery = searchQuery.trim()
    val isSearchMode = trimmedQuery.isNotEmpty()
    val activeLocaleTags = LocalConfiguration.current.locales.toLanguageTags()
    val defaultLocale = Locale.getDefault()

    val browseVisible = remember(inv, activeFolderId, isSearchMode, activeLocaleTags, defaultLocale, rlvaInventoryLocked, itemFilter) {
        if (rlvaInventoryLocked || isSearchMode || activeFolderId == null) {
            InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList())
        } else {
            InventorySharePickerLogic.browseFolderEntries(
                state = inv,
                currentFolderId = activeFolderId,
                locale = defaultLocale,
                itemFilter = itemFilter,
            )
        }
    }

    LaunchedEffect(inv, activeFolderId, trimmedQuery, isCrawling, activeLocaleTags, defaultLocale, rlvaInventoryLocked, itemFilter) {
        if (rlvaInventoryLocked || trimmedQuery.isEmpty() || activeFolderId == null) {
            asyncSearchVisible = null
            lastSearchQuery = ""
            searching = false
            return@LaunchedEffect
        }
        val queryChanged = trimmedQuery != lastSearchQuery
        lastSearchQuery = trimmedQuery
        searching = true
        try {
            val debounceMs = InventoryActionLogic.queryCoalescingDelayMs(
                queryChanged = queryChanged,
                isCrawling = isCrawling,
                hasPreviousResult = asyncSearchVisible != null,
            )
            if (debounceMs > 0L) {
                delay(debounceMs)
            }
            asyncSearchVisible = InventorySharePickerLogic.filterEntriesOffMainThread(
                state = inv,
                currentFolderId = activeFolderId,
                query = trimmedQuery,
                dispatcher = Dispatchers.Default,
                locale = defaultLocale,
                itemFilter = itemFilter,
            )
        } finally {
            searching = false
        }
    }

    val visible = if (rlvaInventoryLocked) {
        InventoryVisibleEntries(isGlobalSearch = false, folders = emptyList(), items = emptyList())
    } else if (isSearchMode) {
        asyncSearchVisible ?: InventoryVisibleEntries(
            isGlobalSearch = true,
            folders = emptyList(),
            items = emptyList(),
        )
    } else {
        browseVisible
    }

    val breadcrumbs = remember(inv, activeFolderId, rlvaInventoryLocked) {
        if (rlvaInventoryLocked || activeFolderId == null) {
            emptyList()
        } else {
            BuildStudioTextureLogic.breadcrumbPath(inv, activeFolderId)
        }
    }
    val parentFolderId = activeFolderId?.let { inv.folders[it]?.parentId }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .then(
                if (showHeader) {
                    Modifier
                        .padding(horizontal = LocalLinkpointDensity.current.sectionSpacing)
                        .padding(bottom = LocalLinkpointDensity.current.sectionSpacing)
                } else {
                    Modifier
                },
            ),
        verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        if (showHeader) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .linkpointHeading(),
                )
                ThemedIconButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${testTagPrefix}_close"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Close,
                        contentDescription = closeContentDescription,
                        tint = cs.onSurfaceVariant,
                    )
                }
            }
        }

        if (rlvaInventoryLocked) {
            RlvaLockedModalPlaceholder(
                title = stringResource(ViewerResourceBridge.stringResByName("more_inventory_label", "Inventory")),
                message = stringResource(ViewerResourceBridge.stringResByName("world_rlva_inventory_locked_message", "Inventory access is currently restricted by an active RLVa session.")),
                onEmergencyClear = onRlvaEmergencyClear,
                onDisableRlva = onRlvaDisable,
                modifier = Modifier.testTag("${testTagPrefix}_rlva_locked"),
            )
            return@Column
        }

        if (guardMessage != null) {
            // Mirror c1178 / iOS guard adoption (470b2024):
            // share guard migrates to ThemedInline banner --
            // error assertive, no bottom/trailing action,
            // explicit bodySmall (footnote analog),
            // guard_banner testTag kept.
            ThemedInlineStatusBanner(
                message = guardMessage,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag(
                    "${testTagPrefix}_guard_banner",
                ),
            )
        } else {
            // Mirror c1176 / iOS s2110: share feedback migrates
            // to ThemedInline banner -- dynamic error assertive /
            // success neutral polite (status never positive), no
            // bottom action, explicit bodySmall (footnote
            // analog), feedback_banner testTag kept. Dismiss
            // stays a trailing 48dp text button; Idle renders
            // nothing and Running keeps the legacy loading arm.
            val dismissFeedbackAction: @Composable () -> Unit = {
                ThemedButton(
                    onClick = onDismissInlineFeedback,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(
                        minWidth = 48.dp,
                        minHeight = 48.dp,
                    ),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("social_info_dismiss", "Dismiss")))
                }
            }
            when (val feedback = inlineFeedback) {
                is AsyncActionFeedback.Idle -> Unit

                is AsyncActionFeedback.Running ->
                    LinkpointInlineStatusBanner(
                        feedback = feedback,
                        onDismiss = onDismissInlineFeedback,
                        testTag = "${testTagPrefix}_feedback_banner",
                    )

                is AsyncActionFeedback.Error ->
                    ThemedInlineStatusBanner(
                        message = feedback.message,
                        tone = StatusBadgeTone.ERROR,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = LiveRegionMode.Assertive,
                        modifier = Modifier.testTag(
                            "${testTagPrefix}_feedback_banner",
                        ),
                        trailingAction = dismissFeedbackAction,
                    )

                is AsyncActionFeedback.Success ->
                    ThemedInlineStatusBanner(
                        message = feedback.message,
                        tone = StatusBadgeTone.NEUTRAL,
                        textStyle = MaterialTheme.typography.bodySmall,
                        liveRegionMode = LiveRegionMode.Polite,
                        modifier = Modifier.testTag(
                            "${testTagPrefix}_feedback_banner",
                        ),
                        trailingAction = dismissFeedbackAction,
                    )
            }
        }

        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = {
                searchQuery = it
                if (it.isNotBlank()) {
                    folderLoadError = null
                }
            },
            label = { Text(resolvedSearchLabel) },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTagPrefix}_search_clear"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_share_clear_search_cd", "Clear search")),
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .then(searchFieldModifier)
                .testTag("${testTagPrefix}_search"),
        )

        if (!visible.isGlobalSearch && quickAccessFolders.isNotEmpty()) {
            val quickAccessHeading = stringResource(
                ViewerResourceBridge.stringResByName("inventory_share_quick_access_heading", "Quick access"),
            )
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("${testTagPrefix}_quick_access"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                Text(
                    text = quickAccessHeading,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                ThemedFlowActionRow(
                    horizontalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                    verticalSpacing = LocalLinkpointLook.current.densityTokens.compactSpacing,
                ) {
                    quickAccessFolders.forEach { shortcut ->
                        val isSelected = activeFolderId == shortcut.folderId
                        ThemedChip(
                            label = shortcut.label,
                            active = isSelected,
                            selected = isSelected,
                            onClick = {
                                currentFolderId = shortcut.folderId
                                searchQuery = ""
                            },
                            icon = if (shortcut.isMatchedPurchase) {
                                LinkpointIcons.Inventory.ShoppingBag
                            } else {
                                LinkpointIcons.Inventory.Folder
                            },
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("${testTagPrefix}_quick_access_${shortcut.folderId}"),
                        )
                    }
                }
            }
        }

        if (!visible.isGlobalSearch && activeFolderId != null) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                if (activeFolderId != inv.rootId) {
                    ThemedIconButton(
                        onClick = { currentFolderId = parentFolderId ?: inv.rootId },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTagPrefix}_up"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Nav.Back,
                            contentDescription = resolvedUpCd,
                            tint = cs.primary,
                        )
                    }
                }
                val folderFallback = stringResource(ViewerResourceBridge.stringResByName("inventory_share_picker_folder_fallback", "Folder"))
                val pathText = breadcrumbs.joinToString(" / ") { it.name.ifBlank { folderFallback } }
                    .ifBlank { stringResource(UiComponentsR.string.world_build_studio_picker_root) }
                Text(
                    text = pathText,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .testTag("${testTagPrefix}_breadcrumbs"),
                )
                val activeFolder = activeFolderId.takeIf { it != inv.rootId }?.let { inv.folders[it] }
                val activeFolderAction = remember(inv, activeFolder, folderActionFor) {
                    activeFolder?.let { folderActionFor?.invoke(it) }
                }
                if (activeFolderAction != null) {
                    ThemedIconButton(
                        enabled = activeFolderAction.enabled,
                        onClick = activeFolderAction.onClick,
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("${testTagPrefix}_share_current_folder"),
                    ) {
                        Icon(
                            imageVector = LinkpointIcons.Action.Share,
                            contentDescription = activeFolderAction.contentDescription,
                            tint = if (activeFolderAction.canTrigger) cs.primary else cs.onSurfaceVariant,
                        )
                    }
                }
                ThemedIconButton(
                    enabled = isConnected,
                    onClick = { refreshNonce++ },
                    modifier = Modifier
                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                        .testTag("${testTagPrefix}_refresh"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.Refresh,
                        contentDescription = stringResource(UiComponentsR.string.world_build_studio_picker_refresh),
                        tint = cs.primary,
                    )
                }
            }
        }

        ThemedHorizontalDivider(style = ThemedDividerStyle.SUBTLE)

        if (loadingFolder) {
            Text(
                text = stringResource(ViewerResourceBridge.stringResByName("world_build_studio_picker_loading", "Loading folder contents…")),
                style = MaterialTheme.typography.bodySmall,
                color = cs.onSurfaceVariant,
                modifier = Modifier
                    .linkpointPoliteStatus()
                    .testTag("${testTagPrefix}_loading"),
            )
        }

        val activeFolderLoadError = folderLoadError?.takeIf { !visible.isGlobalSearch && !loadingFolder }
        if (activeFolderLoadError != null) {
            // Mirror c1180: share folder-load error migrates
            // from legacy LinkpointInlineStatusBanner to
            // ThemedInline banner (guard c1178 / feedback
            // c1176 arms already migrated) -- error assertive,
            // explicit bodySmall, folder_error_banner testTag
            // kept. Retry stays a trailing 48dp text button,
            // shown only when connected (legacy onRetry
            // semantics, action_retry label).
            ThemedInlineStatusBanner(
                message = activeFolderLoadError,
                tone = StatusBadgeTone.ERROR,
                textStyle = MaterialTheme.typography.bodySmall,
                liveRegionMode = LiveRegionMode.Assertive,
                modifier = Modifier.testTag(
                    "${testTagPrefix}_folder_error_banner",
                ),
                trailingAction = if (isConnected) {
                    {
                        ThemedButton(
                            onClick = { refreshNonce++ },
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier.defaultMinSize(
                                minWidth = 48.dp,
                                minHeight = 48.dp,
                            ),
                        ) {
                            Text(stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
                        }
                    }
                } else {
                    null
                },
            )
        }

        val searchPending = isSearchMode &&
            activeFolderId != null &&
            (searching || asyncSearchVisible == null || trimmedQuery != lastSearchQuery)
        if (visible.folders.isEmpty() && visible.items.isEmpty() && !loadingFolder && !searchPending && activeFolderLoadError == null) {
            ThemedSurface(
                containerColor = cs.surfaceContainerLow,
                shape = LocalLinkpointLook.current.tileShape,
                modifier = Modifier.fillMaxWidth(),
            ) {
                val contentCs = MaterialTheme.colorScheme
                Text(
                    text = if (visible.isGlobalSearch) resolvedNoSearchMatchesMsg else resolvedEmptyFolderMsg,
                    style = MaterialTheme.typography.bodySmall,
                    color = contentCs.onSurfaceVariant,
                    modifier = Modifier
                        .padding(LocalLinkpointDensity.current.menuItemHorizontalPadding)
                        .testTag("${testTagPrefix}_empty_state"),
                )
            }
        } else if (visible.folders.isNotEmpty() || visible.items.isNotEmpty()) {
            val unifiedScroll = LocalCompactChromeUnifiedScroll.current
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .adaptiveSheetListHeight(
                        columnScope = this,
                        phoneMaxHeight = if (unifiedScroll) 240.dp else 360.dp,
                        useWeightOnBottomSheet = true,
                    )
                    .testTag("${testTagPrefix}_list"),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.compactSpacing),
            ) {
                items(visible.folders, key = { "folder_${it.id}" }) { folder ->
                    val folderAction = remember(inv, folder, folderActionFor) {
                        folderActionFor?.invoke(folder)
                    }
                    ThemedSurface(
                        containerColor = cs.surfaceContainerLow,
                        shape = LocalLinkpointLook.current.tileShape,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("${testTagPrefix}_folder_${folder.id}"),
                    ) {
                        val frostedCs = MaterialTheme.colorScheme
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = if (folderAction != null) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.screenPadding,
                                    top = LocalLinkpointDensity.current.microSpacing,
                                    bottom = LocalLinkpointDensity.current.microSpacing,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                        ) {
                            Row(
                                modifier = Modifier
                                    .weight(1f)
                                    .defaultMinSize(minHeight = 48.dp)
                                    .themedAudioClickable(drawBorder = false, role = Role.Button) {
                                        currentFolderId = folder.id
                                        searchQuery = ""
                                    },
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                            ) {
                                Icon(
                                    imageVector = LinkpointIcons.Inventory.Folder,
                                    contentDescription = null,
                                    tint = frostedCs.primary,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = folder.name,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = frostedCs.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    if (folderAction?.blockedReason != null) {
                                        Text(
                                            text = folderAction.blockedReason,
                                            style = MaterialTheme.typography.labelSmall,
                                            color = frostedCs.onSurfaceVariant,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                            if (folderAction != null) {
                                val stateTokens = rememberThemedControlStateTokens()
                                ThemedIconButton(
                                    enabled = folderAction.enabled,
                                    onClick = folderAction.onClick,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("${testTagPrefix}_share_folder_${folder.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Share,
                                        contentDescription = folderAction.contentDescription,
                                        tint = if (folderAction.canTrigger) {
                                            frostedCs.primary
                                        } else {
                                            stateTokens.iconButtonDisabledContentColor
                                        },
                                    )
                                }
                            }
                        }
                    }
                }

                items(visible.items, key = { "item_${it.id}" }) { item ->
                    val itemEval = remember(inv, item, evaluateItem) {
                        evaluateItem(item)
                    }
                    val itemAction = remember(inv, item, itemActionFor) {
                        itemActionFor?.invoke(item)
                    }
                    val actionable = itemEval.isEligible && itemActionEnabled
                    val surfaceColor = if (itemEval.isEligible) cs.surfaceContainerHigh else cs.surfaceContainerLow
                    val surfaceBorder = LocalLinkpointLook.current.borderStroke(
                        color = if (itemEval.isEligible) cs.outlineVariant else cs.themedBorderTint(cs.outlineVariant, alpha = 0.25f),
                        enforceContrast = itemEval.isEligible,
                    )
                    val rowModifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("${testTagPrefix}_item_${item.id}")
                    val rowContent: @Composable () -> Unit = {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(
                                    start = LocalLinkpointDensity.current.screenPadding,
                                    end = if (itemAction != null) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.screenPadding,
                                    top = if (itemAction != null) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.rowVerticalPadding,
                                    bottom = if (itemAction != null) LocalLinkpointDensity.current.microSpacing else LocalLinkpointDensity.current.rowVerticalPadding,
                                ),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(
                                if (itemAction != null) {
                                    LocalLinkpointDensity.current.compactSpacing
                                } else {
                                    LocalLinkpointDensity.current.listSpacing
                                },
                            ),
                        ) {
                            val stateTokens = rememberThemedControlStateTokens()
                            Icon(
                                imageVector = iconForAssetType(item.assetType),
                                contentDescription = null,
                                tint = if (actionable) cs.primary else stateTokens.listRowDisabledIconColor,
                            )
                            Column(
                                modifier = Modifier
                                    .weight(1f)
                                    .then(
                                        if (itemAction != null) {
                                            Modifier.padding(vertical = LocalLinkpointDensity.current.compactSpacing)
                                        } else {
                                            Modifier
                                        },
                                    ),
                            ) {
                                Text(
                                    text = item.name,
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = if (itemEval.isEligible) cs.onSurface else cs.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = itemEval.blockedReason
                                        ?: InventoryActionLogic.permissionSummary(item),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (itemEval.isEligible) cs.onSurfaceVariant else cs.error,
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (itemAction != null) {
                                ThemedIconButton(
                                    enabled = itemAction.enabled,
                                    onClick = itemAction.onClick,
                                    modifier = Modifier
                                        .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                        .testTag("${testTagPrefix}_share_item_${item.id}"),
                                ) {
                                    Icon(
                                        imageVector = LinkpointIcons.Action.Share,
                                        contentDescription = itemAction.contentDescription,
                                        tint = if (itemAction.canTrigger) {
                                            cs.primary
                                        } else {
                                            stateTokens.iconButtonDisabledContentColor
                                        },
                                    )
                                }
                            }
                        }
                    }
                    if (itemAction == null || !itemEval.isEligible) {
                        ThemedSurface(
                            onClick = { onItemClick(item) },
                            role = ThemedSurfaceRole.TILE,
                            containerColor = surfaceColor,
                            border = surfaceBorder,
                            modifier = rowModifier.semantics { role = Role.Button },
                            content = rowContent,
                        )
                    } else {
                        ThemedSurface(
                            role = ThemedSurfaceRole.TILE,
                            containerColor = surfaceColor,
                            border = surfaceBorder,
                            modifier = rowModifier,
                            content = rowContent,
                        )
                    }
                }
            }
        }
    }
}

fun sharePickerIconForAssetType(assetType: Int): ImageVector = when (assetType) {
    InventoryActionLogic.ASSET_TEXTURE -> LinkpointIcons.Inventory.Texture
    InventoryActionLogic.ASSET_MATERIAL -> LinkpointIcons.Layout.Layers
    InventoryActionLogic.ASSET_LANDMARK -> LinkpointIcons.World.LocationPlace
    InventoryActionLogic.ASSET_NOTECARD -> LinkpointIcons.Inventory.Notecard
    else -> LinkpointIcons.Inventory.Object
}
