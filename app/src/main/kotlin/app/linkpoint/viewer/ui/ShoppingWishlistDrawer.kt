package app.linkpoint.viewer.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ShoppingWishlistController
import app.linkpoint.viewer.ShoppingWishlistUiState
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.WishlistDemoLinkCandidate
import app.linkpoint.viewer.data.ShoppingWishlistBudgetCalculator
import app.linkpoint.viewer.data.ShoppingWishlistBudgetRollup
import app.linkpoint.viewer.data.ShoppingWishlistItem
import app.linkpoint.viewer.data.ShoppingWishlistReducer
import app.linkpoint.viewer.data.WishlistDecision
import app.linkpoint.viewer.dismissShoppingWishlist
import app.linkpoint.viewer.pinVendorToWishlist
import app.linkpoint.viewer.shoppingWishlistController
import app.linkpoint.viewer.teleportToWishlistItem
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.currentEffectiveFontScale
import app.linkpoint.viewer.ui.components.AdaptiveSheetArchetype
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedBottomSheet
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedHorizontalDivider
import app.linkpoint.viewer.ui.components.compactChromeAdaptiveVerticalScroll
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import java.util.UUID

private data class DemoPickerScanResult(
    val suggestions: List<WishlistDemoLinkCandidate> = emptyList(),
    val allDemoFolders: List<WishlistDemoLinkCandidate> = emptyList(),
)

/**
 * Global host for the Shopping Wishlist bottom-sheet drawer and post-purchase confirmation dialog,
 * mounted inside `RootModalDialogs` so both Inventory Demos and World quick tools can open it.
 */
@Composable
internal fun ShoppingWishlistDrawerHost(
    host: ViewerHost,
    scanDispatcher: CoroutineDispatcher = Dispatchers.Default,
    onHostComposed: (() -> Unit)? = null,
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
        )
    }

    wishlistState.pendingPurchaseConfirmation?.let { matchedItem ->
        ThemedAlertDialog(
            onDismissRequest = controller::dismissPurchaseConfirmation,
            title = { Text(stringResource(R.string.commerce_wishlist_mark_purchased_title)) },
            text = {
                Text(
                    text = stringResource(
                        R.string.commerce_wishlist_mark_purchased_body,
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
                    Text(stringResource(R.string.commerce_wishlist_mark_purchased_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = controller::dismissPurchaseConfirmation,
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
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
) {
    val ledgerEntries by host.lindenLedger.ledgerEntries.collectAsStateWithLifecycle()
    val spendGuardrails by host.lindenLedger.spendGuardrails.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var statusBanner by remember { mutableStateOf<String?>(null) }
    var demoPickerItem by remember { mutableStateOf<ShoppingWishlistItem?>(null) }
    var pendingTrashPlan by remember { mutableStateOf<InventoryActionLogic.DemoTrashPlan?>(null) }
    var trashPlanJob by remember { mutableStateOf<Job?>(null) }

    val budgetRollup = remember(wishlistState.items, ledgerEntries, spendGuardrails) {
        ShoppingWishlistBudgetCalculator.calculate(
            items = wishlistState.items,
            ledger = ledgerEntries,
            config = spendGuardrails,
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
        title = stringResource(R.string.commerce_wishlist_title),
        sheetState = sheetState,
        accentColor = MaterialTheme.colorScheme.primary,
        onClose = {
            statusBanner = null
            host.dismissShoppingWishlist()
        },
        closeTestTag = "shopping_wishlist_close",
        closeContentDescription = stringResource(R.string.commerce_wishlist_close_cd),
        scrollableBody = false,
        archetype = AdaptiveSheetArchetype.WORLD_HUD_DRAWER,
        modifier = Modifier.testTag("shopping_wishlist_drawer"),
    ) {
        ShoppingWishlistDrawerContent(
            items = wishlistState.items,
            budgetRollup = budgetRollup,
            statusMessage = statusBanner,
            onWearDemo = { item ->
                val demoUuid = item.linkedDemoId?.let { runCatching { UUID.fromString(it) }.getOrNull() }
                if (demoUuid == null) {
                    demoPickerItem = item
                } else {
                    scope.launch {
                        try {
                            if (item.linkedDemoIsFolder) {
                                val _ = host.session.wearOutfitFolderResult(demoUuid, replace = false)
                            } else {
                                val invItem = host.session.inventory.value.findItem(demoUuid)
                                if (invItem != null) {
                                    val _ = host.session.wearItemResult(invItem, replace = false)
                                }
                            }
                            statusBanner = context.getString(
                                R.string.commerce_wishlist_wear_demo_started,
                                item.linkedDemoName ?: item.title,
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (_: Exception) {
                            statusBanner = context.getString(R.string.commerce_wishlist_demo_picker_empty)
                        }
                    }
                }
            },
            onOpenDemoPicker = { item -> demoPickerItem = item },
            onTeleport = { item ->
                val launched = host.teleportToWishlistItem(item)
                if (launched) {
                    host.dismissShoppingWishlist()
                }
            },
            onToggleDecision = { item, decision ->
                controller.setDecision(item.id, decision)
            },
            onRemoveItem = { item ->
                controller.removeItem(item.id)
            },
            onLaunchBuyTour = {
                val tour = controller.launchBuyTour()
                if (tour != null) {
                    statusBanner = context.getString(
                        R.string.commerce_wishlist_buy_tour_started,
                        tour.stops.size,
                    )
                    host.dismissShoppingWishlist()
                }
            },
            onRequestTrashSkipped = {
                trashPlanJob?.cancel()
                trashPlanJob = scope.launch {
                    val invSnapshot = host.session.inventory.value
                    val wornWearablesSnapshot = host.session.wornWearables.value
                    val wornAttachmentIdsSnapshot = host.session.wornAttachmentIds.value
                    val plan = withContext(scanDispatcher) {
                        controller.planSkippedDemoTrash(
                            inventoryState = invSnapshot,
                            activeWornItemIds = invSnapshot.activeWornItemIds(
                                wornWearables = wornWearablesSnapshot,
                                wornAttachmentIds = wornAttachmentIdsSnapshot,
                            ),
                        )
                    }
                    if (plan.isEmpty) {
                        statusBanner = context.getString(R.string.commerce_wishlist_trash_nothing_eligible)
                    } else {
                        pendingTrashPlan = plan
                    }
                }
            },
        )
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
                demoPickerItem = null
            },
            onUnlinkDemo = {
                controller.linkDemo(itemId = item.id, demoId = null, isFolder = true, demoName = null)
                demoPickerItem = null
            },
            onDismiss = { demoPickerItem = null },
        )
    }

    pendingTrashPlan?.let { plan ->
        val count = plan.totalTrashableCount
        ThemedAlertDialog(
            onDismissRequest = { pendingTrashPlan = null },
            title = { Text(stringResource(R.string.inventory_demo_trash_dialog_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                    Text(pluralStringResource(R.plurals.inventory_demo_trash_dialog_body, count, count))
                    if (plan.skippedWornCount > 0) {
                        Text(
                            text = pluralStringResource(
                                R.plurals.inventory_demo_trash_dialog_skipped_worn,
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
                        pendingTrashPlan = null
                        scope.launch {
                            try {
                                val _ = host.session.trashInventoryTargetsBulkAsync(
                                    folderIds = plan.folderIds,
                                    itemIds = plan.itemIds,
                                )
                                statusBanner = context.getString(R.string.commerce_wishlist_trash_complete, count)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                statusBanner = context.getString(R.string.commerce_wishlist_trash_nothing_eligible)
                            }
                        }
                    },
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("shopping_wishlist_trash_confirm"),
                ) {
                    Text(stringResource(R.string.inventory_demo_trash_dialog_confirm))
                }
            },
            dismissButton = {
                ThemedButton(
                    onClick = { pendingTrashPlan = null },
                    variant = ThemedButtonVariant.TEXT,
                    modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                ) {
                    Text(stringResource(R.string.action_cancel))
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
internal fun ShoppingWishlistDrawerContent(
    items: List<ShoppingWishlistItem>,
    budgetRollup: ShoppingWishlistBudgetRollup,
    statusMessage: String? = null,
    onWearDemo: (ShoppingWishlistItem) -> Unit,
    onOpenDemoPicker: (ShoppingWishlistItem) -> Unit,
    onTeleport: (ShoppingWishlistItem) -> Unit,
    onToggleDecision: (ShoppingWishlistItem, WishlistDecision) -> Unit,
    onRemoveItem: (ShoppingWishlistItem) -> Unit,
    onLaunchBuyTour: () -> Unit,
    onRequestTrashSkipped: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val density = LocalLinkpointDensity.current
    val fontScale = currentEffectiveFontScale()

    val comparisons = remember(items) { ShoppingWishlistReducer.compareByCategory(items) }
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
                Text(
                    text = msg,
                    style = MaterialTheme.typography.labelMedium,
                    color = cs.primary,
                    modifier = Modifier.testTag("shopping_wishlist_status_banner"),
                )
            }

            if (items.isEmpty()) {
                ThemedCard(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("shopping_wishlist_empty_state"),
                ) {
                    Column(
                        verticalArrangement = Arrangement.spacedBy(look.densityTokens.compactSpacing),
                    ) {
                        Text(
                            text = stringResource(R.string.commerce_wishlist_empty_title),
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = cs.onSurface,
                        )
                        Text(
                            text = stringResource(R.string.commerce_wishlist_empty_body),
                            style = MaterialTheme.typography.bodyMedium,
                            color = cs.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ThemedChip(
                        selected = selectedCategory == null,
                        onClick = { selectedCategory = null },
                        label = {
                            Text(
                                text = stringResource(R.string.commerce_wishlist_all_category, items.size),
                                maxLines = 1,
                            )
                        },
                        modifier = Modifier
                            .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                            .testTag("shopping_wishlist_category_all"),
                    )
                    comparisons.forEach { group ->
                        ThemedChip(
                            selected = selectedCategory == group.category,
                            onClick = { selectedCategory = group.category },
                            label = {
                                Text(
                                    text = stringResource(
                                        R.string.commerce_wishlist_category_count,
                                        group.category,
                                        group.items.size,
                                    ),
                                    maxLines = 1,
                                )
                            },
                            modifier = Modifier
                                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                                .testTag("shopping_wishlist_category_${group.category}"),
                        )
                    }
                }

                BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
                    val columns = resolveAdaptiveColumnCount(
                        containerWidth = maxWidth,
                        effectiveFontScale = fontScale,
                        maxColumns = 2,
                        minTwoColumnWidth = SHOPPING_WISHLIST_TWO_COLUMN_MIN_WIDTH,
                    )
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
                                    text = stringResource(R.string.commerce_wishlist_compare_heading, group.category),
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.SemiBold,
                                    color = cs.onSurface,
                                )
                                group.items.chunked(columns).forEach { rowItems ->
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(look.densityTokens.listSpacing),
                                    ) {
                                        rowItems.forEach { compared ->
                                            ShoppingWishlistComparisonCard(
                                                compared = compared,
                                                groupItemCount = group.items.size,
                                                onWearDemo = onWearDemo,
                                                onOpenDemoPicker = onOpenDemoPicker,
                                                onTeleport = onTeleport,
                                                onToggleDecision = onToggleDecision,
                                                onRemove = onRemoveItem,
                                                modifier = Modifier.weight(1f),
                                            )
                                        }
                                        repeat(columns - rowItems.size) {
                                            Spacer(Modifier.weight(1f))
                                        }
                                    }
                                }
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
                    text = stringResource(R.string.commerce_wishlist_launch_buy_tour, buyCount),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            ThemedButton(
                onClick = onRequestTrashSkipped,
                enabled = trashableCount > 0,
                variant = ThemedButtonVariant.OUTLINED,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("shopping_wishlist_trash_skipped"),
            ) {
                Text(
                    text = stringResource(R.string.commerce_wishlist_trash_skipped, trashableCount),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/**
 * Reusable Pin to Wishlist chip for `WorldActionSheet` HUD bar so `WorldActionSheet.kt` stays
 * compact and under its file-size ceiling.
 */
@Composable
internal fun WorldActionPinWishlistChip(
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
        label = stringResource(R.string.commerce_wishlist_pin_action),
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
                    R.string.commerce_wishlist_pinned_feedback,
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
internal fun WorldActionPinWishlistDialogButton(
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
                    R.string.commerce_wishlist_pinned_feedback,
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
        Text(stringResource(R.string.commerce_wishlist_pin_action))
    }
}
