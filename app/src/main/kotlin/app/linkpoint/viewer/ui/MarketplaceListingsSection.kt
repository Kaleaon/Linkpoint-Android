package app.linkpoint.viewer.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Clear
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SwapVert
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import app.linkpoint.core.inventory.DirectDeliveryHttpException
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.model.InventoryState
import app.linkpoint.viewer.R
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.subtleContainerTint
import app.linkpoint.viewer.ui.components.LinkpointLoadingLayout
import app.linkpoint.viewer.ui.components.LinkpointLoadingState
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.LocaleFormatters
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedDialog
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedTextField
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.UUID

private const val MARKETPLACE_SETUP_URL = "https://marketplace.secondlife.com/merchants/store/setup"

private data class PendingListingToggle(
    val entry: MarketplaceListingEntry,
    val targetListed: Boolean,
)

@Composable
internal fun MarketplaceListingsSection(
    host: ViewerHost,
    inv: InventoryState,
    snack: SnackbarHostState,
    modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val look = LocalLinkpointLook.current
    val cs = MaterialTheme.colorScheme

    var merchantStatus by remember { mutableStateOf(MarketplaceMerchantStatus.UNKNOWN) }
    var slmListings by remember { mutableStateOf<List<MarketplaceListing>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var mutating by remember { mutableStateOf(false) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var reloadNonce by remember { mutableIntStateOf(0) }

    var searchQuery by rememberSaveable { mutableStateOf("") }
    var activeFilter by rememberSaveable { mutableStateOf(MarketplaceFilter.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(MarketplaceSortOrder.NAME_ASC) }

    var pendingToggle by remember { mutableStateOf<PendingListingToggle?>(null) }
    var associateTarget by remember { mutableStateOf<MarketplaceListingEntry?>(null) }
    var associateInput by remember { mutableStateOf("") }
    var associateError by remember { mutableStateOf<String?>(null) }

    val directDeliveryAvailable = host.session.directDeliveryAvailable()
    val defaultLoadError = stringResource(R.string.marketplace_error_load_failed)
    val defaultUpdateError = stringResource(R.string.marketplace_error_update_failed)

    fun openExternalUrl(url: String) {
        try {
            val intent = Intent(Intent.ACTION_VIEW, url.toUri()).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            ctx.startActivity(intent)
        } catch (_: Exception) {
            // Ignore if no browser activity is installed in test/headless environment.
        }
    }

    fun showNotice(message: String) {
        scope.launch {
            snack.currentSnackbarData?.dismiss()
            val _ = snack.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    suspend fun reloadMarketplaceData() {
        if (!host.session.directDeliveryAvailable()) {
            merchantStatus = MarketplaceMerchantStatus.UNKNOWN
            slmListings = emptyList()
            errorMessage = null
            return
        }
        loading = true
        errorMessage = null
        try {
            val status = host.session.checkMarketplaceMerchantStatus()
            merchantStatus = status
            if (status == MarketplaceMerchantStatus.MERCHANT) {
                slmListings = host.session.fetchMarketplaceListings()
            } else {
                slmListings = emptyList()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: DirectDeliveryHttpException) {
            errorMessage = e.message ?: defaultLoadError
        } catch (e: Exception) {
            errorMessage = e.toUserFacingError(ctx, fallbackMessage = defaultLoadError)
        } finally {
            loading = false
        }
    }

    LaunchedEffect(host.session, directDeliveryAvailable, reloadNonce) {
        reloadMarketplaceData()
    }

    val allEntries = remember(inv, slmListings) {
        MarketplaceListingsLogic.buildMarketplaceEntries(state = inv, slmListings = slmListings)
    }
    val visibleEntries = remember(allEntries, activeFilter, searchQuery, sortOrder) {
        MarketplaceListingsLogic.filterAndSortMarketplaceEntries(
            entries = allEntries,
            filter = activeFilter,
            query = searchQuery,
            sortOrder = sortOrder,
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .testTag("marketplace_listings_section"),
    ) {
        // Header row: Inventory / listing count + Refresh button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(start = 4.dp),
            ) {
                Text(
                    text = stringResource(R.string.inventory_section_marketplace),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (loading || mutating) {
                    LinkpointLoadingState(
                        layout = LinkpointLoadingLayout.Inline,
                        size = 14.dp,
                        label = stringResource(R.string.marketplace_loading),
                    )
                } else if (merchantStatus == MarketplaceMerchantStatus.MERCHANT || allEntries.isNotEmpty()) {
                    Text(
                        text = pluralStringResource(
                            R.plurals.marketplace_listings_count,
                            allEntries.size,
                            allEntries.size,
                        ),
                        style = MaterialTheme.typography.labelSmall,
                        color = cs.onSurfaceVariant,
                        modifier = Modifier.testTag("marketplace_listings_count"),
                    )
                }
            }
            ThemedIconButton(
                onClick = {
                    val mktId = inv.marketplaceListingsFolderId()
                    if (mktId != null) {
                        scope.launch {
                            try {
                                host.session.fetchInventoryFolder(mktId, force = true)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: Exception) {
                                // Handled by SLM reload or existing folder state.
                            }
                        }
                    }
                    reloadNonce++
                },
                enabled = !loading && !mutating,
                modifier = Modifier
                    .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                    .testTag("marketplace_refresh_button"),
            ) {
                Icon(
                    imageVector = Icons.Filled.Refresh,
                    contentDescription = stringResource(R.string.commerce_linden_payment_modal_refresh),
                )
            }
        }

        if (!directDeliveryAvailable) {
            LinkpointStateBlock(
                message = stringResource(R.string.marketplace_unavailable_body),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("marketplace_unavailable_state"),
            )
            return
        }

        if (merchantStatus == MarketplaceMerchantStatus.NOT_MERCHANT) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(24.dp)
                    .testTag("marketplace_not_merchant_prompt"),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = stringResource(R.string.marketplace_not_merchant_title),
                    style = MaterialTheme.typography.titleMedium,
                    color = cs.onSurface,
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = stringResource(R.string.marketplace_not_merchant_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = cs.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                ThemedButton(
                    onClick = { openExternalUrl(MARKETPLACE_SETUP_URL) },
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("marketplace_register_button"),
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.marketplace_not_merchant_action))
                }
            }
            return
        }

        // Single-line Search Bar
        ThemedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text(stringResource(R.string.marketplace_search_placeholder)) },
            leadingIcon = {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = cs.onSurfaceVariant,
                )
            },
            trailingIcon = if (searchQuery.isNotEmpty()) {
                {
                    ThemedIconButton(
                        onClick = { searchQuery = "" },
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Clear,
                            contentDescription = stringResource(R.string.inventory_share_clear_search_cd),
                        )
                    }
                }
            } else {
                null
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
                .testTag("marketplace_search_input"),
        )

        // Compact Horizontal Chip Row: All, Active, Inactive, Unassociated | Stock sort
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MarketplaceFilterChip(
                label = stringResource(R.string.marketplace_filter_all),
                selected = activeFilter == MarketplaceFilter.ALL,
                enabled = !mutating,
                testTag = "marketplace_filter_all",
                onClick = { activeFilter = MarketplaceFilter.ALL },
            )
            MarketplaceFilterChip(
                label = stringResource(R.string.marketplace_filter_active),
                selected = activeFilter == MarketplaceFilter.ACTIVE,
                enabled = !mutating,
                testTag = "marketplace_filter_active",
                onClick = { activeFilter = MarketplaceFilter.ACTIVE },
            )
            MarketplaceFilterChip(
                label = stringResource(R.string.marketplace_filter_inactive),
                selected = activeFilter == MarketplaceFilter.INACTIVE,
                enabled = !mutating,
                testTag = "marketplace_filter_inactive",
                onClick = { activeFilter = MarketplaceFilter.INACTIVE },
            )
            MarketplaceFilterChip(
                label = stringResource(R.string.marketplace_filter_unassociated),
                selected = activeFilter == MarketplaceFilter.UNASSOCIATED,
                enabled = !mutating,
                testTag = "marketplace_filter_unassociated",
                onClick = { activeFilter = MarketplaceFilter.UNASSOCIATED },
            )

            Box(
                modifier = Modifier
                    .width(1.dp)
                    .height(20.dp)
                    .background(cs.outlineVariant.copy(alpha = 0.5f)),
            )

            val stockSortLabel = when (sortOrder) {
                MarketplaceSortOrder.NAME_ASC -> stringResource(R.string.marketplace_sort_stock)
                MarketplaceSortOrder.STOCK_ASC -> stringResource(R.string.marketplace_sort_stock_asc)
                MarketplaceSortOrder.STOCK_DESC -> stringResource(R.string.marketplace_sort_stock_desc)
            }
            ThemedChip(
                selected = sortOrder != MarketplaceSortOrder.NAME_ASC,
                enabled = !mutating,
                onClick = {
                    sortOrder = when (sortOrder) {
                        MarketplaceSortOrder.NAME_ASC -> MarketplaceSortOrder.STOCK_ASC
                        MarketplaceSortOrder.STOCK_ASC -> MarketplaceSortOrder.STOCK_DESC
                        MarketplaceSortOrder.STOCK_DESC -> MarketplaceSortOrder.NAME_ASC
                    }
                },
                label = { Text(stockSortLabel, maxLines = 1) },
                leadingIcon = {
                    Icon(
                        imageVector = Icons.Filled.SwapVert,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                    )
                },
                shape = look.badgeShape,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_sort_stock"),
            )
        }

        // Error Banner
        errorMessage?.let { err ->
            ThemedSurface(
                containerColor = cs.errorContainer,
                contentColor = cs.onErrorContainer,
                shape = look.cardShape,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .testTag("marketplace_error_banner"),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = cs.onErrorContainer,
                        modifier = Modifier.weight(1f),
                    )
                    ThemedButton(
                        onClick = { errorMessage = null },
                        variant = ThemedButtonVariant.TEXT,
                        modifier = Modifier.defaultMinSize(minHeight = 48.dp),
                    ) {
                        Text(stringResource(R.string.social_info_dismiss))
                    }
                }
            }
        }

        // Main Listing Cards
        if (visibleEntries.isEmpty() && !loading) {
            val emptyMessage = if (searchQuery.isNotBlank() || activeFilter != MarketplaceFilter.ALL) {
                stringResource(R.string.marketplace_empty_filtered)
            } else {
                stringResource(R.string.marketplace_empty_none)
            }
            LinkpointStateBlock(
                message = emptyMessage,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("marketplace_empty_state"),
            )
        } else {
            LazyColumn(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                verticalArrangement = Arrangement.spacedBy(look.listSpacing),
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .testTag("marketplace_listings_list"),
            ) {
                items(visibleEntries, key = { it.key }) { entry ->
                    MarketplaceListingCard(
                        entry = entry,
                        busy = mutating,
                        onRequestToggleListed = { targetListed ->
                            pendingToggle = PendingListingToggle(entry, targetListed)
                        },
                        onSyncStock = {
                            val listingId = entry.listingId ?: return@MarketplaceListingCard
                            val stockCount = entry.localStockCount ?: entry.stockCount ?: 0
                            scope.launch {
                                mutating = true
                                errorMessage = null
                                try {
                                    val updated = host.session.updateMarketplaceListing(
                                        listingId = listingId,
                                        isListed = entry.status == MarketplaceListingStatus.ACTIVE,
                                        versionFolderId = entry.versionFolderId,
                                        countOnHand = stockCount,
                                    )
                                    slmListings = replaceOrAppendListing(slmListings, updated)
                                    showNotice(
                                        ctx.getString(
                                            R.string.marketplace_sync_stock_success,
                                            LocaleFormatters.isolateBidi(entry.title),
                                            updated.countOnHand ?: stockCount,
                                        ),
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: DirectDeliveryHttpException) {
                                    errorMessage = e.message ?: defaultUpdateError
                                } catch (e: Exception) {
                                    errorMessage = e.toUserFacingError(ctx, fallbackMessage = defaultUpdateError)
                                } finally {
                                    mutating = false
                                }
                            }
                        },
                        onOpenWeb = {
                            entry.resolvedWebUrl()?.let(::openExternalUrl)
                        },
                        onAssociate = {
                            associateTarget = entry
                            associateInput = ""
                            associateError = null
                        },
                    )
                }
            }
        }
    }

    // Confirmation Dialog for Activate / Unlist
    pendingToggle?.let { pending ->
        MarketplaceToggleListingDialog(
            pending = pending,
            onDismiss = { pendingToggle = null },
            onConfirm = {
                val listingId = pending.entry.listingId
                pendingToggle = null
                if (listingId != null) {
                    scope.launch {
                        mutating = true
                        errorMessage = null
                        try {
                            val updated = host.session.updateMarketplaceListing(
                                listingId = listingId,
                                isListed = pending.targetListed,
                                versionFolderId = pending.entry.versionFolderId,
                                countOnHand = pending.entry.localStockCount ?: pending.entry.stockCount,
                            )
                            slmListings = replaceOrAppendListing(slmListings, updated)
                            val noticeRes = if (pending.targetListed) {
                                R.string.marketplace_update_activated
                            } else {
                                R.string.marketplace_update_unlisted
                            }
                            showNotice(ctx.getString(noticeRes, LocaleFormatters.isolateBidi(pending.entry.title)))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: DirectDeliveryHttpException) {
                            errorMessage = e.message ?: defaultUpdateError
                        } catch (e: Exception) {
                            errorMessage = e.toUserFacingError(ctx, fallbackMessage = defaultUpdateError)
                        } finally {
                            mutating = false
                        }
                    }
                }
            },
        )
    }

    // Associate Listing ID Dialog
    associateTarget?.let { target ->
        MarketplaceAssociateListingDialog(
            target = target,
            input = associateInput,
            error = associateError,
            mutating = mutating,
            onInputChange = { next ->
                associateInput = next.filter { it.isDigit() }
                associateError = null
            },
            onValidationError = { associateError = it },
            onDismiss = {
                associateTarget = null
                associateError = null
            },
            onConfirm = { parsedId, folderId ->
                associateTarget = null
                associateError = null
                scope.launch {
                    mutating = true
                    errorMessage = null
                    try {
                        val associated = host.session.associateMarketplaceListing(
                            listingId = parsedId,
                            listingFolderId = folderId,
                            versionFolderId = target.versionFolderId,
                        )
                        slmListings = replaceOrAppendListing(slmListings, associated)
                        showNotice(
                            ctx.getString(
                                R.string.marketplace_associate_success,
                                LocaleFormatters.isolateBidi(target.title),
                                parsedId,
                            ),
                        )
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: DirectDeliveryHttpException) {
                        errorMessage = e.message ?: defaultUpdateError
                    } catch (e: Exception) {
                        errorMessage = e.toUserFacingError(ctx, fallbackMessage = defaultUpdateError)
                    } finally {
                        mutating = false
                    }
                }
            },
        )
    }
}

@Composable
private fun MarketplaceToggleListingDialog(
    pending: PendingListingToggle,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val titleRes = if (pending.targetListed) {
        R.string.marketplace_confirm_activate_title
    } else {
        R.string.marketplace_confirm_unlist_title
    }
    val bodyRes = if (pending.targetListed) {
        R.string.marketplace_confirm_activate_body
    } else {
        R.string.marketplace_confirm_unlist_body
    }
    val confirmLabelRes = if (pending.targetListed) {
        R.string.marketplace_action_activate
    } else {
        R.string.marketplace_action_unlist
    }
    ThemedDialog(
        title = stringResource(titleRes),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_confirm_toggle_button"),
            ) {
                Text(stringResource(confirmLabelRes))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Text(
            text = stringResource(bodyRes, LocaleFormatters.isolateBidi(pending.entry.title)),
            style = MaterialTheme.typography.bodyMedium,
        )
    }
}

@Composable
private fun MarketplaceAssociateListingDialog(
    target: MarketplaceListingEntry,
    input: String,
    error: String?,
    mutating: Boolean,
    onInputChange: (String) -> Unit,
    onValidationError: (String) -> Unit,
    onDismiss: () -> Unit,
    onConfirm: (listingId: Long, folderId: UUID) -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val invalidMsg = stringResource(R.string.marketplace_associate_dialog_invalid)
    ThemedDialog(
        title = stringResource(R.string.marketplace_associate_dialog_title),
        onDismissRequest = onDismiss,
        confirmButton = {
            ThemedButton(
                onClick = {
                    val parsedId = input.trim().toLongOrNull()
                    val folderId = target.folderId
                    if (parsedId == null || parsedId <= 0L) {
                        onValidationError(invalidMsg)
                        return@ThemedButton
                    }
                    if (folderId == null) {
                        onDismiss()
                        return@ThemedButton
                    }
                    onConfirm(parsedId, folderId)
                },
                enabled = input.isNotBlank() && !mutating,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_associate_confirm_button"),
            ) {
                Text(stringResource(R.string.marketplace_associate_confirm))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(R.string.action_cancel))
            }
        },
    ) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                text = stringResource(
                    R.string.marketplace_associate_dialog_body,
                    LocaleFormatters.isolateBidi(target.title),
                ),
                style = MaterialTheme.typography.bodyMedium,
            )
            ThemedTextField(
                value = input,
                onValueChange = onInputChange,
                placeholder = { Text(stringResource(R.string.marketplace_associate_dialog_hint)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("marketplace_associate_id_input"),
            )
            error?.let { err ->
                Text(
                    text = err,
                    style = MaterialTheme.typography.labelSmall,
                    color = cs.error,
                )
            }
        }
    }
}

@Composable
private fun MarketplaceFilterChip(
    label: String,
    selected: Boolean,
    enabled: Boolean,
    testTag: String,
    onClick: () -> Unit,
) {
    ThemedChip(
        selected = selected,
        enabled = enabled,
        onClick = onClick,
        label = { Text(label, maxLines = 1) },
        leadingIcon = if (selected) {
            {
                Icon(
                    imageVector = Icons.Filled.Check,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            }
        } else {
            null
        },
        shape = LocalLinkpointLook.current.badgeShape,
        modifier = Modifier
            .defaultMinSize(minHeight = 48.dp)
            .testTag(testTag),
    )
}

@Composable
private fun MarketplaceListingCard(
    entry: MarketplaceListingEntry,
    busy: Boolean,
    onRequestToggleListed: (Boolean) -> Unit,
    onSyncStock: () -> Unit,
    onOpenWeb: () -> Unit,
    onAssociate: () -> Unit,
) {
    val cs = MaterialTheme.colorScheme
    val look = LocalLinkpointLook.current
    val statusBadgeBg: Color
    val statusBadgeFg: Color
    val statusLabel: String
    when (entry.status) {
        MarketplaceListingStatus.ACTIVE -> {
            statusBadgeBg = cs.secondary.copy(alpha = 0.15f)
            statusBadgeFg = cs.secondary
            statusLabel = stringResource(R.string.marketplace_status_active)
        }

        MarketplaceListingStatus.INACTIVE -> {
            statusBadgeBg = cs.subtleContainerTint(ContainerTone.TERTIARY)
            statusBadgeFg = cs.tertiary
            statusLabel = stringResource(R.string.marketplace_status_inactive)
        }

        MarketplaceListingStatus.UNASSOCIATED -> {
            statusBadgeBg = cs.surfaceVariant
            statusBadgeFg = cs.onSurfaceVariant
            statusLabel = stringResource(R.string.marketplace_status_unassociated)
        }
    }

    val subtitleText = if (entry.listingId != null) {
        val stockLabel = entry.displayStockCount?.let { count ->
            stringResource(R.string.marketplace_stock_in_stock, count)
        } ?: stringResource(R.string.marketplace_stock_unlimited)
        stringResource(R.string.marketplace_subtitle_associated, entry.listingId, stockLabel)
    } else {
        val versionsLabel = pluralStringResource(
            R.plurals.marketplace_version_folder_count,
            entry.versionFolderCount,
            entry.versionFolderCount,
        )
        stringResource(R.string.marketplace_subtitle_unassociated, versionsLabel)
    }

    ThemedCard(
        containerColor = cs.surfaceContainerLow,
        shape = look.cardShape,
        modifier = Modifier
            .fillMaxWidth()
            .testTag("marketplace_card_${entry.key}"),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.Top,
            ) {
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = entry.title,
                        style = MaterialTheme.typography.titleMedium,
                        color = cs.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitleText,
                        style = MaterialTheme.typography.bodyMedium,
                        color = cs.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier
                        .clip(look.badgeShape)
                        .background(statusBadgeBg)
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(look.badgeShape)
                            .background(statusBadgeFg),
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.Medium,
                        color = statusBadgeFg,
                        maxLines = 1,
                    )
                }
            }

            when (entry.status) {
                MarketplaceListingStatus.ACTIVE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedButton(
                            onClick = { onRequestToggleListed(false) },
                            enabled = !busy,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("marketplace_unlist_${entry.key}"),
                        ) {
                            Text(stringResource(R.string.marketplace_action_unlist))
                        }
                        if (entry.displayStockCount != null) {
                            ThemedButton(
                                onClick = onSyncStock,
                                enabled = !busy,
                                variant = ThemedButtonVariant.OUTLINED,
                                modifier = Modifier
                                    .defaultMinSize(minHeight = 48.dp)
                                    .testTag("marketplace_sync_stock_${entry.key}"),
                            ) {
                                Text(stringResource(R.string.marketplace_action_sync_stock))
                            }
                        }
                        ThemedButton(
                            onClick = onOpenWeb,
                            enabled = !busy && entry.resolvedWebUrl() != null,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("marketplace_web_${entry.key}"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.marketplace_action_open_web))
                        }
                    }
                }

                MarketplaceListingStatus.INACTIVE -> {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedButton(
                            onClick = { onRequestToggleListed(true) },
                            enabled = !busy,
                            variant = ThemedButtonVariant.PRIMARY,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("marketplace_activate_${entry.key}"),
                        ) {
                            Text(stringResource(R.string.marketplace_action_activate))
                        }
                        ThemedButton(
                            onClick = onSyncStock,
                            enabled = !busy,
                            variant = ThemedButtonVariant.OUTLINED,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("marketplace_sync_stock_${entry.key}"),
                        ) {
                            Text(stringResource(R.string.marketplace_action_sync_stock))
                        }
                        ThemedButton(
                            onClick = onOpenWeb,
                            enabled = !busy && entry.resolvedWebUrl() != null,
                            variant = ThemedButtonVariant.TEXT,
                            modifier = Modifier
                                .defaultMinSize(minHeight = 48.dp)
                                .testTag("marketplace_web_${entry.key}"),
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.OpenInNew,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.marketplace_action_open_web))
                        }
                    }
                }

                MarketplaceListingStatus.UNASSOCIATED -> {
                    ThemedButton(
                        onClick = onAssociate,
                        enabled = !busy && entry.folderId != null,
                        variant = ThemedButtonVariant.OUTLINED,
                        modifier = Modifier
                            .fillMaxWidth()
                            .defaultMinSize(minHeight = 48.dp)
                            .testTag("marketplace_associate_${entry.key}"),
                    ) {
                        Text(stringResource(R.string.marketplace_action_associate))
                    }
                }
            }
        }
    }
}

private fun replaceOrAppendListing(
    existing: List<MarketplaceListing>,
    updated: MarketplaceListing,
): List<MarketplaceListing> {
    val idx = existing.indexOfFirst { it.listingId == updated.listingId }
    return if (idx >= 0) {
        existing.toMutableList().apply { this[idx] = updated }
    } else {
        existing + updated
    }
}
