package app.linkpoint.viewer.ui

import android.content.Context
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.model.BulkInventoryResult
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.OutfitActionResult
import app.linkpoint.viewer.SaleReminderScheduleStatus
import app.linkpoint.viewer.ShoppingWishlistController
import app.linkpoint.viewer.ShoppingWishlistSaleReminderScheduler
import app.linkpoint.viewer.ShoppingWishlistUiState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.WishlistDemoLinkCandidate
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistBudgetRollup
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistReducer
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.dismissShoppingWishlist
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.pinVendorToWishlist
import app.linkpoint.viewer.shoppingWishlistController
import app.linkpoint.viewer.teleportToWishlistItem
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.AdaptiveTileGrid
import app.linkpoint.viewer.ui.components.LinkpointHorizontalScrollStrip
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointSnackbarHost
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import app.linkpoint.viewer.ui.components.showUndoSnackbar
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID
import app.linkpoint.feature.inventory.R as FeatureInventoryR

private data class DemoPickerScanResult(
    val suggestions: List<WishlistDemoLinkCandidate> = emptyList(),
    val allDemoFolders: List<WishlistDemoLinkCandidate> = emptyList(),
)

data class WishlistStatusBanner(
    val message: String,
    val isError: Boolean = false,
)

sealed interface WishlistWearDemoOutcome {
    data class OpenDemoPicker(val banner: WishlistStatusBanner? = null) : WishlistWearDemoOutcome
    data class Banner(val banner: WishlistStatusBanner) : WishlistWearDemoOutcome
}

suspend fun executeWishlistWearDemo(
    context: Context,
    item: ShoppingWishlistItem,
    inventoryState: InventoryState,
    wearOutfitFolder: suspend (UUID) -> OutfitActionResult,
    wearItem: (InventoryItem) -> OutfitActionResult,
): WishlistWearDemoOutcome {
    val demoUuid = item.linkedDemoId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
        ?: return WishlistWearDemoOutcome.OpenDemoPicker()

    return try {
        val result = if (item.linkedDemoIsFolder) {
            wearOutfitFolder(demoUuid)
        } else {
            val invItem = inventoryState.findItem(demoUuid)
                ?: return WishlistWearDemoOutcome.OpenDemoPicker(
                    banner = WishlistStatusBanner(
                        message = context.getString(ViewerResourceBridge.stringResByName("outfits_action_failed", "Outfit action failed.")),
                        isError = true,
                    ),
                )
            wearItem(invItem)
        }
        val outcome = InventoryActionLogic.formatOutfitActionOutcome(
            context = context,
            result = result,
            fallbackErrorMessage = context.getString(ViewerResourceBridge.stringResByName("outfits_action_failed", "Outfit action failed.")),
        ) {
            context.getString(
                ViewerResourceBridge.stringResByName("commerce_wishlist_wear_demo_started", "Wearing demo: %1\$s"),
                item.linkedDemoName ?: item.title,
            )
        }
        WishlistWearDemoOutcome.Banner(
            WishlistStatusBanner(
                message = outcome.message,
                isError = outcome.isError,
            ),
        )
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        WishlistWearDemoOutcome.Banner(
            WishlistStatusBanner(
                message = e.toUserFacingError(
                    context = context,
                    fallbackResId = ViewerResourceBridge.stringResByName("outfits_action_failed", "Outfit action failed."),
                ),
                isError = true,
            ),
        )
    }
}

suspend fun executeWishlistBulkDemoTrash(
    context: Context,
    host: ViewerHost,
    plan: InventoryActionLogic.DemoTrashPlan,
    trashInventoryTargetsBulk: suspend (List<UUID>, List<UUID>) -> BulkInventoryResult = { folderIds, itemIds ->
        host.session.trashInventoryTargetsBulkAsync(
            folderIds = folderIds,
            itemIds = itemIds,
        )
    },
): WishlistStatusBanner {
    val preDeleteState = host.session.inventory.value
    val scopeGeneration = host.inventoryUndoCoordinator.state.value.scopeGeneration
    val snapshotEntries = buildHygieneTrashedEntrySnapshots(
        state = preDeleteState,
        folderIds = plan.folderIds,
        itemIds = plan.itemIds,
    )
    val bulkVerbDeleting = context.getString(ViewerResourceBridge.stringResByName("inventory_bulk_verb_deleting", "Moving to Trash"))
    val bulkPastTrashed = context.getString(ViewerResourceBridge.stringResByName("inventory_bulk_past_trashed", "Moved to Trash"))
    val result = try {
        trashInventoryTargetsBulk(plan.folderIds, plan.itemIds)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        return WishlistStatusBanner(
            message = e.toUserFacingError(
                context = context,
                fallbackMessage = context.getString(ViewerResourceBridge.stringResByName("social_inventory_complete_failed", "Could not complete %1\$s"), bulkVerbDeleting),
            ),
            isError = true,
        )
    }

    host.inventoryClipboard.value = InventoryClipboardPolicy.pruneOnBulkDeleted(
        preDeleteState = preDeleteState,
        clipboard = host.inventoryClipboard.value,
        deletedItemIds = plan.itemIds,
        deletedFolderIds = plan.folderIds,
        failedIds = result.failedIds,
    )
    val undoCommand = buildHygieneTrashUndoCommand(snapshotEntries, result)
    if (undoCommand != null) {
        val _ = host.inventoryUndoCoordinator.recordIfCurrent(undoCommand, scopeGeneration)
    }

    return if (result.failed == 0 && result.succeeded > 0) {
        WishlistStatusBanner(
            message = context.resources.getQuantityString(
                ViewerResourceBridge.pluralResByName("commerce_wishlist_trash_complete", "Moved %1\$d skipped demo to Trash", "Moved %1\$d skipped demos to Trash"),
                result.succeeded,
                result.succeeded,
            ),
            isError = false,
        )
    } else {
        val summary = InventoryActionLogic.formatBulkActionSummary(
            actionPastTense = bulkPastTrashed,
            succeeded = result.succeeded,
            failed = result.failed,
        ).asString(context)
        val details = InventoryActionLogic.formatBulkFailureDetails(context, result)
        val message = if (details.isNotEmpty()) {
            "$summary: ${details.joinToString("; ")}"
        } else {
            summary
        }
        WishlistStatusBanner(
            message = message,
            isError = result.hasFailures,
        )
    }
}

/**
 * Global host for the Shopping Wishlist bottom-sheet drawer and post-purchase confirmation dialog,
 * mounted inside `RootModalDialogs` so both Inventory Demos and World quick tools can open it.
 */
@Composable
fun ShoppingWishlistDrawerHost(
    host: ViewerHost,
    scanDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onHostComposed: (() -> Unit)? = null,
    wearOutfitFolder: suspend (UUID) -> OutfitActionResult = { folderId ->
        host.session.wearOutfitFolderResult(folderId, replace = false)
    },
    wearItem: (InventoryItem) -> OutfitActionResult = { invItem ->
        host.session.wearItemResult(invItem, replace = false)
    },
    trashInventoryTargetsBulk: suspend (List<UUID>, List<UUID>) -> BulkInventoryResult = { folderIds, itemIds ->
        host.session.trashInventoryTargetsBulkAsync(folderIds = folderIds, itemIds = itemIds)
    },
) {
    onHostComposed?.invoke()
    val controller = host.shoppingWishlistController
    val wishlistState by controller.state.collectAsStateWithLifecycle()

    if (wishlistState.drawerOpen) {
        ShoppingWishlistOpenDrawerHost(
            host = host,
            controller = controller,
            wishlistState = wishlistState,
            scanDispatcher = scanDispatcher,
            wearOutfitFolder = wearOutfitFolder,
            wearItem = wearItem,
            trashInventoryTargetsBulk = trashInventoryTargetsBulk,
        )
    }

    wishlistState.pendingPurchaseConfirmation?.let { matchedItem ->
        ThemedAlertDialog(
            onDismissRequest = controller::dismissPurchaseConfirmation,
            title = stringResource(FeatureInventoryR.string.commerce_wishlist_mark_purchased_title),
            text = {
                Text(
                    text = stringResource(
                        FeatureInventoryR.string.commerce_wishlist_mark_purchased_body,
                        LocaleFormatters.isolateBidi(matchedItem.title),
                    ),
                )
            },
            confirmButton = {
                ThemedButton(
                    onClick = { controller.confirmMarkPurchased(matchedItem.id) },
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shopping_wishlist_mark_purchased_confirm"),
                ) {
                    Text(stringResource(FeatureInventoryR.string.commerce_wishlist_mark_purchased_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = controller::dismissPurchaseConfirmation,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                }
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ShoppingWishlistOpenDrawerHost(
    host: ViewerHost,
    controller: ShoppingWishlistController,
    wishlistState: ShoppingWishlistUiState,
    scanDispatcher: CoroutineDispatcher,
    wearOutfitFolder: suspend (UUID) -> OutfitActionResult,
    wearItem: (InventoryItem) -> OutfitActionResult,
    trashInventoryTargetsBulk: suspend (List<UUID>, List<UUID>) -> BulkInventoryResult,
) {
    val ledgerEntries by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    val currentBalance by host.session.balance.collectAsStateWithLifecycle()
    val hopItineraryState by host.hopItineraryController.state.collectAsStateWithLifecycle()
    val claimedHuntStopCount = remember(hopItineraryState.itineraries) {
        hopItineraryState.itineraries.sumOf { it.claimedPrizeCount }
    }
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var statusBanner by remember { mutableStateOf<WishlistStatusBanner?>(null) }
    var demoPickerItem by remember { mutableStateOf<ShoppingWishlistItem?>(null) }
    var pendingTrashPlan by remember { mutableStateOf<InventoryActionLogic.DemoTrashPlan?>(null) }
    var trashPlanJob by remember { mutableStateOf<Job?>(null) }
    var wearingDemoItemId by remember { mutableStateOf<String?>(null) }
    var isTrashingSkipped by remember { mutableStateOf(false) }
    val snackbarHostState = remember { SnackbarHostState() }
    var undoSnackbarJob by remember { mutableStateOf<Job?>(null) }

    val budgetRollup = remember(wishlistState.items, ledgerEntries, spendGuardrails, currentBalance) {
        ShoppingWishlistBudgetCalculator.calculate(
            items = wishlistState.items,
            ledger = ledgerEntries,
            config = spendGuardrails,
            currentBalanceLinden = currentBalance,
        )
    }

    LaunchedEffect(host.lindenLedger) {
        host.lindenLedger.ensureHydrated()
    }

    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ThemedBottomSheet(
        onDismissRequest = {
            statusBanner = null
            host.dismissShoppingWishlist()
        },
        title = stringResource(FeatureInventoryR.string.commerce_wishlist_title),
        sheetState = sheetState,
        accentColor = MaterialTheme.colorScheme.primary,
        onClose = {
            statusBanner = null
            host.dismissShoppingWishlist()
        },
        closeTestTag = "shopping_wishlist_close",
        closeContentDescription = stringResource(FeatureInventoryR.string.commerce_wishlist_close_cd),
        compactBodyHeaderReserve = 140.dp,
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.CONTENT_READER,
        modifier = Modifier.testTag("shopping_wishlist_drawer"),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            ShoppingWishlistDrawerContent(
                items = wishlistState.items,
                budgetRollup = budgetRollup,
                statusMessage = statusBanner?.message,
                statusIsError = statusBanner?.isError == true,
                wearingDemoItemId = wearingDemoItemId,
                isTrashingSkipped = isTrashingSkipped,
                claimedHuntStopCount = claimedHuntStopCount,
                onScheduleReminder = { item ->
                    statusBanner = when (
                        ShoppingWishlistSaleReminderScheduler.scheduleSaleReminder(
                            context = context,
                            item = item,
                        )
                    ) {
                        SaleReminderScheduleStatus.SCHEDULED_EXACT,
                        SaleReminderScheduleStatus.SCHEDULED_INEXACT,
                        -> WishlistStatusBanner(
                            message = context.getString(
                                FeatureInventoryR.string.commerce_wishlist_reminder_scheduled,
                                item.title,
                            ),
                            isError = false,
                        )

                        SaleReminderScheduleStatus.PERMISSION_DENIED -> WishlistStatusBanner(
                            message = context.getString(FeatureInventoryR.string.commerce_wishlist_reminder_permission_needed),
                            isError = true,
                        )

                        SaleReminderScheduleStatus.INVALID_DEADLINE -> WishlistStatusBanner(
                            message = context.getString(FeatureInventoryR.string.commerce_wishlist_sale_ended),
                            isError = true,
                        )
                    }
                },
                onWearDemo = { item ->
                    if (wearingDemoItemId != null) return@ShoppingWishlistDrawerContent
                    val demoUuid = item.linkedDemoId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                    if (demoUuid == null) {
                        demoPickerItem = item
                    } else {
                        wearingDemoItemId = item.id
                        scope.launch {
                            try {
                                when (
                                    val outcome = executeWishlistWearDemo(
                                        context = context,
                                        item = item,
                                        inventoryState = host.session.inventory.value,
                                        wearOutfitFolder = wearOutfitFolder,
                                        wearItem = wearItem,
                                    )
                                ) {
                                    is WishlistWearDemoOutcome.OpenDemoPicker -> {
                                        outcome.banner?.let { statusBanner = it }
                                        demoPickerItem = item
                                    }

                                    is WishlistWearDemoOutcome.Banner -> {
                                        statusBanner = outcome.banner
                                    }
                                }
                            } finally {
                                wearingDemoItemId = null
                            }
                        }
                    }
                },
                onOpenDemoPicker = { item ->
                    if (wearingDemoItemId == null) {
                        demoPickerItem = item
                    }
                },
                onTeleport = { item ->
                    val launched = host.teleportToWishlistItem(item)
                    if (launched) {
                        host.dismissShoppingWishlist()
                    } else {
                        statusBanner = WishlistStatusBanner(
                            message = context.getString(
                                ViewerResourceBridge.stringResByName("commerce_wishlist_teleport_unavailable", "Unable to teleport to %1\$s — no valid store location."),
                                item.title,
                            ),
                            isError = true,
                        )
                    }
                },
                onToggleDecision = { item, decision ->
                    controller.setDecision(item.id, decision)
                },
                onRemoveItem = { item ->
                    val removedIndex = wishlistState.items.indexOfFirst { it.id == item.id }
                    controller.removeItem(item.id)
                    if (removedIndex >= 0) {
                        val removedMessage = context.getString(
                            ViewerResourceBridge.stringResByName("commerce_wishlist_item_removed_undo", "Removed %1\$s from wishlist"),
                            item.title,
                        )
                        val undoLabel = context.getString(ViewerResourceBridge.stringResByName("shell_undo_action", "Undo"))
                        undoSnackbarJob?.cancel()
                        undoSnackbarJob = scope.launch {
                            val _ = showUndoSnackbar(
                                hostState = snackbarHostState,
                                message = removedMessage,
                                undoLabel = undoLabel,
                            ) {
                                controller.restoreItem(item, removedIndex)
                            }
                        }
                    }
                },
                onLaunchBuyTour = {
                    val tour = controller.launchBuyTour()
                    if (tour != null) {
                        statusBanner = WishlistStatusBanner(
                            message = context.getString(
                                FeatureInventoryR.string.commerce_wishlist_buy_tour_started,
                                tour.stops.size,
                            ),
                            isError = false,
                        )
                        host.dismissShoppingWishlist()
                    } else {
                        statusBanner = WishlistStatusBanner(
                            message = context.getString(ViewerResourceBridge.stringResByName("commerce_wishlist_buy_tour_unavailable", "Unable to start Buy Tour — no Buy items have a valid store location.")),
                            isError = true,
                        )
                    }
                },
                onRequestTrashSkipped = {
                    if (isTrashingSkipped) return@ShoppingWishlistDrawerContent
                    trashPlanJob?.cancel()
                    trashPlanJob = scope.launch {
                        val invSnapshot = host.session.inventory.value
                        val wornWearablesSnapshot = host.session.wornWearables.value
                        val wornAttachmentIdsSnapshot = host.session.wornAttachmentIds.value
                        val plan = withContext(scanDispatcher) {
                            controller.planPostShoppingDemoTrash(
                                inventoryState = invSnapshot,
                                activeWornItemIds = invSnapshot.activeWornItemIds(
                                    wornWearables = wornWearablesSnapshot,
                                    wornAttachmentIds = wornAttachmentIdsSnapshot,
                                ),
                            )
                        }
                        if (plan.isEmpty) {
                            statusBanner = WishlistStatusBanner(
                                message = context.getString(ViewerResourceBridge.stringResByName("commerce_wishlist_trash_nothing_eligible", "No non-worn skipped demos available to trash.")),
                                isError = false,
                            )
                        } else {
                            pendingTrashPlan = plan
                        }
                    }
                },
            )
            LinkpointSnackbarHost(
                hostState = snackbarHostState,
                modifier = Modifier.align(Alignment.BottomCenter),
            )
        }
    }

    demoPickerItem?.let { item ->
        val scanResult by produceState(
            initialValue = DemoPickerScanResult(),
            key1 = item,
            key2 = controller,
            key3 = scanDispatcher,
        ) {
            host.session.inventory.collectLatest { invSnapshot ->
                value = withContext(scanDispatcher) {
                    DemoPickerScanResult(
                        suggestions = controller.suggestDemoCandidates(item, invSnapshot),
                        allDemoFolders = controller.listAllDemoFolders(invSnapshot),
                    )
                }
            }
        }
        ShoppingWishlistDemoPickerDialog(
            item = item,
            suggestions = scanResult.suggestions,
            allDemoFolders = scanResult.allDemoFolders,
            onSelectCandidate = { candidate: WishlistDemoLinkCandidate ->
                controller.linkDemo(
                    itemId = item.id,
                    demoId = candidate.id.toString(),
                    isFolder = candidate.isFolder,
                    demoName = candidate.name,
                )
                statusBanner = null
                demoPickerItem = null
            },
            onUnlinkDemo = {
                controller.linkDemo(itemId = item.id, demoId = null, isFolder = true, demoName = null)
                statusBanner = null
                demoPickerItem = null
            },
            onDismiss = { demoPickerItem = null },
        )
    }

    pendingTrashPlan?.let { plan ->
        val count = plan.totalTrashableCount
        ThemedAlertDialog(
            onDismissRequest = { pendingTrashPlan = null },
            title = stringResource(ViewerResourceBridge.stringResByName("inventory_demo_trash_dialog_title", "Move demos to Trash?")),
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(pluralStringResource(ViewerResourceBridge.pluralResByName("inventory_demo_trash_dialog_body", "Move %1\$d demo entry to Trash? Items in Current Outfit, Library, and protected system folders are skipped. Nothing is permanently deleted.", "Move %1\$d demo entries to Trash? Items in Current Outfit, Library, and protected system folders are skipped. Nothing is permanently deleted."), count, count))
                    if (plan.skippedWornCount > 0) {
                        Text(
                            text = pluralStringResource(
                                ViewerResourceBridge.pluralResByName("inventory_demo_trash_dialog_skipped_worn", "%1\$d worn item or folder containing a worn item will be skipped.", "%1\$d worn items or folders containing worn items will be skipped."),
                                plan.skippedWornCount,
                                plan.skippedWornCount,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            },
            confirmButton = {
                ThemedButton(
                    onClick = {
                        if (isTrashingSkipped) return@ThemedButton
                        pendingTrashPlan = null
                        isTrashingSkipped = true
                        scope.launch {
                            try {
                                statusBanner = executeWishlistBulkDemoTrash(
                                    context = context,
                                    host = host,
                                    plan = plan,
                                    trashInventoryTargetsBulk = trashInventoryTargetsBulk,
                                )
                            } finally {
                                isTrashingSkipped = false
                            }
                        }
                    },
                    enabled = !isTrashingSkipped,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shopping_wishlist_trash_confirm"),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("inventory_demo_trash_dialog_confirm", "Move to Trash")))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingTrashPlan = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
                }
            },
        )
    }
}

/**
 * Stateless, testable body of the Shopping Wishlist drawer matching the approved mobile mockup:
 * planned budget card, horizontal category chips, side-by-side demo comparison cards, compact
 * preview rows for other categories, and sticky bottom bar for Launch Buy Tour & Trash Skipped.
 */
@Composable
fun ShoppingWishlistDrawerContent(
    items: List<ShoppingWishlistItem>,
    budgetRollup: ShoppingWishlistBudgetRollup,
    modifier: Modifier = Modifier,
    statusMessage: String? = null,
    statusIsError: Boolean = false,
    wearingDemoItemId: String? = null,
    isTrashingSkipped: Boolean = false,
    claimedHuntStopCount: Int = 0,
    nowMsOverride: Long? = null,
    onScheduleReminder: ((ShoppingWishlistItem) -> Unit)? = null,
    onWearDemo: (ShoppingWishlistItem) -> Unit,
    onOpenDemoPicker: (ShoppingWishlistItem) -> Unit,
    onTeleport: (ShoppingWishlistItem) -> Unit,
    onToggleDecision: (ShoppingWishlistItem, WishlistDecision) -> Unit,
    onRemoveItem: (ShoppingWishlistItem) -> Unit,
    onLaunchBuyTour: () -> Unit,
    onRequestTrashSkipped: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current

    val hasAnySaleDeadline = remember(items) { items.any { it.saleEndsAtMs != null } }
    var tickedNowMs by remember { mutableLongStateOf(nowMsOverride ?: System.currentTimeMillis()) }
    LaunchedEffect(hasAnySaleDeadline, nowMsOverride) {
        if (nowMsOverride != null) {
            tickedNowMs = nowMsOverride
            return@LaunchedEffect
        }
        if (!hasAnySaleDeadline) return@LaunchedEffect
        while (true) {
            tickedNowMs = System.currentTimeMillis()
            delay(60_000L)
        }
    }
    val effectiveNowMs = nowMsOverride ?: tickedNowMs

    var sortByDeadline by remember { mutableStateOf(false) }
    val expiringSoonItems = remember(items, effectiveNowMs) {
        ShoppingWishlistReducer.expiringSoonItems(items, effectiveNowMs)
    }

    val comparisons = remember(items, sortByDeadline, effectiveNowMs) {
        val base = ShoppingWishlistReducer.compareByCategory(items)
        if (!sortByDeadline) {
            base
        } else {
            val deadlineOrder = ShoppingWishlistReducer.sortBySaleDeadline(items, effectiveNowMs)
                .withIndex()
                .associate { it.value.id to it.index }
            base.map { group ->
                group.copy(
                    items = group.items.sortedBy { deadlineOrder[it.item.id] ?: Int.MAX_VALUE },
                )
            }
        }
    }
    var selectedCategory by remember(comparisons) {
        mutableStateOf<String?>(comparisons.firstOrNull()?.category)
    }
    if (selectedCategory != null && comparisons.none { it.category == selectedCategory }) {
        selectedCategory = comparisons.firstOrNull()?.category
    }

    val activeComparisons = remember(comparisons, selectedCategory) {
        val cat = selectedCategory
        if (cat == null) comparisons else comparisons.filter { it.category == cat }
    }
    val previewComparisons = remember(comparisons, selectedCategory) {
        val cat = selectedCategory
        if (cat == null) emptyList() else comparisons.filterNot { it.category == cat }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .testTag("shopping_wishlist_content"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .compactChromeAdaptiveVerticalScroll(columnScope = this),
            verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
        ) {
            ShoppingWishlistBudgetCard(rollup = budgetRollup)

            statusMessage?.let { msg ->
                ThemedInlineStatusBanner(
                    message = msg,
                    tone = if (statusIsError) StatusBadgeTone.ERROR else StatusBadgeTone.PRIMARY,
                    icon = if (statusIsError) LinkpointIcons.Status.BadgeAlert else LinkpointIcons.Status.Info,
                    modifier = Modifier.testTag("shopping_wishlist_status_banner"),
                )
            }

            if (expiringSoonItems.isNotEmpty()) {
                ShoppingWishlistExpiringSoonStrip(
                    items = expiringSoonItems,
                    nowMs = effectiveNowMs,
                    onScheduleReminder = onScheduleReminder,
                    onTeleport = onTeleport,
                )
            }

            if (items.isEmpty()) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shopping_wishlist_empty_state"),
                ) {
                    val contentCs = MaterialTheme.colorScheme
                    Column(
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = stringResource(FeatureInventoryR.string.commerce_wishlist_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = contentCs.onSurface,
                        )
                        Text(
                            text = stringResource(FeatureInventoryR.string.commerce_wishlist_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = contentCs.onSurfaceVariant,
                        )
                    }
                }
            } else {
                LinkpointHorizontalScrollStrip(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shopping_wishlist_category_strip"),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = {
                            Text(
                                text = stringResource(FeatureInventoryR.string.commerce_wishlist_all_category, items.size),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("shopping_wishlist_category_all"),
                    )
                    if (hasAnySaleDeadline) {
                        ThemedChip(
                            selected = sortByDeadline,
                            onClick = { sortByDeadline = !sortByDeadline },
                            label = {
                                Text(
                                    text = stringResource(FeatureInventoryR.string.commerce_wishlist_sort_sale_deadline),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("shopping_wishlist_sort_deadline"),
                        )
                    }
                    comparisons.forEach { group ->
                        ThemedChip(
                            selected = selectedCategory == group.category,
                            onClick = { selectedCategory = group.category },
                            label = {
                                Text(
                                    text = stringResource(
                                        FeatureInventoryR.string.commerce_wishlist_category_count,
                                        group.category,
                                        group.items.size,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("shopping_wishlist_category_${group.category}"),
                        )
                    }
                }

                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(look.densityTokens.sectionSpacing),
                ) {
                    activeComparisons.forEach { group ->
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                        ) {
                            Text(
                                text = stringResource(FeatureInventoryR.string.commerce_wishlist_compare_heading, group.category),
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = cs.onSurface,
                            )
                            AdaptiveTileGrid(
                                items = group.items,
                                minColumnWidth = SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH / 2,
                                maxColumns = 4,
                                horizontalSpacing = look.densityTokens.listSpacing,
                                verticalSpacing = look.densityTokens.listSpacing,
                            ) { compared, itemModifier ->
                                ShoppingWishlistComparisonCard(
                                    compared = compared,
                                    groupItemCount = group.items.size,
                                    onWearDemo = onWearDemo,
                                    onOpenDemoPicker = onOpenDemoPicker,
                                    onTeleport = onTeleport,
                                    onToggleDecision = onToggleDecision,
                                    onRemove = onRemoveItem,
                                    isWearingDemo = wearingDemoItemId == compared.item.id,
                                    demoActionEnabled = wearingDemoItemId == null,
                                    nowMs = effectiveNowMs,
                                    onScheduleReminder = onScheduleReminder,
                                    modifier = itemModifier,
                                )
                            }
                        }
                    }
                }

                previewComparisons.forEach { group ->
                    ShoppingWishlistCategoryPreviewRow(
                        comparison = group,
                        onSelectCategory = { selectedCategory = it },
                    )
                }
            }
        }

        ThemedHorizontalDivider(
            modifier = Modifier.padding(vertical = density.listSpacing),
        )

        val buyCount = budgetRollup.buyCount
        val trashableCount = budgetRollup.skippedCount + budgetRollup.purchasedCount
        ThemedFlowActionRow(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("shopping_wishlist_bottom_bar"),
            horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
        ) {
            ThemedButton(
                onClick = onLaunchBuyTour,
                enabled = buyCount > 0,
                colors = ButtonDefaults.buttonColors(
                    containerColor = cs.primaryContainer,
                    contentColor = cs.onPrimaryContainer,
                ),
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("shopping_wishlist_launch_tour"),
            ) {
                Text(
                    text = stringResource(FeatureInventoryR.string.commerce_wishlist_launch_buy_tour, buyCount),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            val canCleanDemos = (trashableCount > 0 || claimedHuntStopCount > 0) && !isTrashingSkipped
            ThemedButton(
                onClick = onRequestTrashSkipped,
                enabled = canCleanDemos,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("shopping_wishlist_trash_skipped"),
            ) {
                if (isTrashingSkipped) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        size = 16.dp,
                        label = stringResource(FeatureInventoryR.string.commerce_wishlist_trashing_skipped),
                        labelColor = LocalContentColor.current,
                        modifier = Modifier.testTag("shopping_wishlist_trash_loading"),
                    )
                } else {
                    Text(
                        text = if (trashableCount > 0) {
                            stringResource(FeatureInventoryR.string.commerce_wishlist_trash_skipped, trashableCount)
                        } else {
                            stringResource(FeatureInventoryR.string.commerce_wishlist_clean_demos_ready)
                        },
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

/**
 * Reusable Pin to Wishlist chip for `WorldActionSheet` HUD bar so `WorldActionSheet.kt` stays
 * compact and under its file-size ceiling.
 */
@Composable
fun WorldActionPinWishlistChip(
    host: ViewerHost,
    displayName: String,
    creatorName: String,
    salePrice: Int,
    worldX: Float?,
    worldY: Float?,
    worldZ: Float?,
    vendorObjectId: String?,
    onPinnedFeedback: (String) -> Unit,
) {
    val context = LocalContext.current
    ThemedChip(
        label = stringResource(ViewerResourceBridge.stringResByName("commerce_wishlist_pin_action", "Pin to Wishlist")),
        icon = LinkpointIcons.World.BookmarkAdd,
        onClick = {
            val _ = host.pinVendorToWishlist(
                title = displayName,
                creatorName = creatorName,
                priceLinden = salePrice,
                worldX = worldX,
                worldY = worldY,
                worldZ = worldZ,
                vendorObjectId = vendorObjectId,
            )
            onPinnedFeedback(
                context.getString(
                    ViewerResourceBridge.stringResByName("commerce_wishlist_pinned_feedback", "Pinned %1\$s (%2\$s) to Wishlist"),
                    displayName,
                    LocaleFormatters.formatLinden(salePrice, locale = Locale.getDefault()),
                ),
            )
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("world_action_pin_wishlist"),
    )
}

/**
 * Reusable Pin to Wishlist button for `WorldActionSheet` object detail dialog.
 */
@Composable
fun WorldActionPinWishlistDialogButton(
    host: ViewerHost,
    displayName: String,
    creatorName: String,
    salePrice: Int,
    worldX: Float?,
    worldY: Float?,
    worldZ: Float?,
    vendorObjectId: String?,
    onPinnedFeedback: (String) -> Unit,
) {
    val context = LocalContext.current
    ThemedButton(
        onClick = {
            val _ = host.pinVendorToWishlist(
                title = displayName,
                creatorName = creatorName,
                priceLinden = salePrice,
                worldX = worldX,
                worldY = worldY,
                worldZ = worldZ,
                vendorObjectId = vendorObjectId,
            )
            onPinnedFeedback(
                context.getString(
                    ViewerResourceBridge.stringResByName("commerce_wishlist_pinned_feedback", "Pinned %1\$s (%2\$s) to Wishlist"),
                    displayName,
                    LocaleFormatters.formatLinden(salePrice, locale = Locale.getDefault()),
                ),
            )
        },
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag("object_dialog_pin_wishlist"),
        variant = ThemedButtonVariant.OUTLINED,
    ) {
        Text(stringResource(ViewerResourceBridge.stringResByName("commerce_wishlist_pin_action", "Pin to Wishlist")))
    }
}
