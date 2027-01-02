package app.linkpoint.viewer.ui

import android.content.Context
import android.content.Intent
import androidx.compose.foundation.background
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
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.linkpoint.core.inventory.MarketplaceListing
import app.linkpoint.core.inventory.MarketplaceListingStatus
import app.linkpoint.core.inventory.MarketplaceListingsState
import app.linkpoint.core.inventory.MarketplaceMerchantStatus
import app.linkpoint.core.inventory.MarketplaceValidationReport
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.util.runCatchingCancellable
import app.linkpoint.viewer.ViewerHost
import app.linkpoint.viewer.host.ViewerResourceBridge
import app.linkpoint.viewer.theme.ContainerTone
import app.linkpoint.viewer.theme.LinkpointIcons
import app.linkpoint.viewer.theme.LocalLinkpointDensity
import app.linkpoint.viewer.theme.LocalLinkpointLook
import app.linkpoint.viewer.theme.themedSubtleContainerTint
import app.linkpoint.viewer.ui.components.EntityActionButtonStyle
import app.linkpoint.viewer.ui.components.LinkpointStateBlock
import app.linkpoint.viewer.ui.components.SkeletonCardList
import app.linkpoint.viewer.ui.components.StatusBadgeTone
import app.linkpoint.viewer.ui.components.ThemedAlertDialog
import app.linkpoint.viewer.ui.components.ThemedButton
import app.linkpoint.viewer.ui.components.ThemedButtonVariant
import app.linkpoint.viewer.ui.components.ThemedCard
import app.linkpoint.viewer.ui.components.ThemedChip
import app.linkpoint.viewer.ui.components.ThemedEntityActionButton
import app.linkpoint.viewer.ui.components.ThemedFlowActionRow
import app.linkpoint.viewer.ui.components.ThemedIconButton
import app.linkpoint.viewer.ui.components.ThemedInlineStatusBanner
import app.linkpoint.viewer.ui.components.ThemedSearchTextField
import app.linkpoint.viewer.ui.components.ThemedSurface
import app.linkpoint.viewer.ui.components.ThemedSurfaceRole
import app.linkpoint.viewer.ui.components.ThemedTextField
import app.linkpoint.viewer.ui.components.ThemedVerticalDivider
import app.linkpoint.viewer.ui.components.resolveThemedCardHorizontalPadding
import app.linkpoint.viewer.ui.components.worldTextInputFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.util.Locale
import app.linkpoint.feature.inventory.R as FeatureInventoryR

@Composable
fun MarketplaceListingsView(
    host: ViewerHost,
    inv: InventoryState,
    isConnected: Boolean,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    uiScope: CoroutineScope,
    snack: SnackbarHostState,
    onOpenWebUrl: ((String) -> Unit)? = null,
) {
    val ctx = LocalContext.current
    val config = LocalConfiguration.current
    val activeLocaleTags = config.locales.toLanguageTags()
    val activeLocale = config.locales.get(0) ?: Locale.getDefault()
    val localizedCtx = remember(ctx, config) { ctx.createConfigurationContext(config) }
    val openWeb = onOpenWebUrl ?: { url -> openMarketplaceExternalUrl(ctx, url) }
    val marketplaceState by host.session.marketplaceListings.collectAsStateWithLifecycle()
    var activeFilter by rememberSaveable { mutableStateOf(MarketplaceListingFilter.ALL) }
    var sortOrder by rememberSaveable { mutableStateOf(MarketplaceSortOrder.NAME_ASC) }
    var actionBusy by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<UiText?>(null) }
    var pendingStatusChange by remember { mutableStateOf<Pair<MarketplaceListingRow, Boolean>?>(null) }
    var pendingAssociateRow by remember { mutableStateOf<MarketplaceListingRow?>(null) }
    var pendingDisassociateRow by remember { mutableStateOf<MarketplaceListingRow?>(null) }
    var complianceSheetRow by remember { mutableStateOf<MarketplaceListingRow?>(null) }
    var complianceReport by remember { mutableStateOf<MarketplaceValidationReport?>(null) }
    var isCheckingCompliance by remember { mutableStateOf(false) }

    LaunchedEffect(isConnected) {
        if (isConnected && marketplaceState.merchantStatus == MarketplaceMerchantStatus.UNKNOWN && !marketplaceState.isLoading) {
            host.session.refreshMarketplaceListings()
        }
    }

    val allRows = remember(inv, marketplaceState.listings, activeLocaleTags, activeLocale, localizedCtx) {
        MarketplaceListingsLogic.buildMarketplaceListingRows(
            state = inv,
            slmListings = marketplaceState.listings,
            locale = activeLocale,
            fallbackListingTitle = { listingId ->
                localizedCtx.getString(ViewerResourceBridge.stringResByName("inventory_marketplace_fallback_listing_title", "Listing #%1\$d"), listingId)
            },
        )
    }
    val visibleRows = remember(allRows, activeFilter, searchQuery, sortOrder, activeLocaleTags, activeLocale) {
        MarketplaceListingsLogic.filterAndSortMarketplaceListings(
            rows = allRows,
            filter = activeFilter,
            query = searchQuery,
            sortOrder = sortOrder,
            locale = activeLocale,
        )
    }

    fun showNotice(message: String) {
        uiScope.launch {
            snack.currentSnackbarData?.dismiss()
            val _ = snack.showSnackbar(message = message, duration = SnackbarDuration.Short)
        }
    }

    fun refreshAll() {
        uiScope.launch {
            actionError = null
            inv.marketplaceListingsFolderId()?.let { folderId ->
                val _ = runCatchingCancellable { host.session.fetchInventoryFolder(folderId, force = true) }
            }
            host.session.refreshMarketplaceListings(force = true)
        }
    }

    fun createListingForRow(row: MarketplaceListingRow) {
        val folderId = row.folderId ?: return
        uiScope.launch {
            actionBusy = true
            actionError = null
            try {
                val created = host.session.createMarketplaceListing(
                    listingFolderId = folderId,
                    versionFolderId = row.versionFolderId,
                    title = row.folderName,
                )
                complianceSheetRow = null
                complianceReport = null
                showNotice(
                    localizedCtx.getString(
                        FeatureInventoryR.string.inventory_marketplace_created_notice,
                        row.folderName,
                        created.listingId,
                    ),
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                actionError = e.toDirectDeliveryErrorUiText()
            } finally {
                actionBusy = false
            }
        }
    }

    fun checkListingForRow(row: MarketplaceListingRow) {
        val folderId = row.folderId ?: return
        complianceSheetRow = row
        complianceReport = null
        isCheckingCompliance = true
        uiScope.launch {
            try {
                complianceReport = host.session.validateMarketplaceListingFolder(
                    listingFolderId = folderId,
                    versionFolderId = row.versionFolderId,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                complianceSheetRow = null
                actionError = e.toDirectDeliveryErrorUiText()
            } finally {
                isCheckingCompliance = false
            }
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .testTag("marketplace_listings_view"),
    ) {
        MarketplaceSearchAndFilterHeader(
            host = host,
            searchQuery = searchQuery,
            onSearchQueryChange = onSearchQueryChange,
            activeFilter = activeFilter,
            onSelectFilter = { activeFilter = it },
            sortOrder = sortOrder,
            onCycleSortOrder = {
                sortOrder = when (sortOrder) {
                    MarketplaceSortOrder.NAME_ASC -> MarketplaceSortOrder.STOCK_ASC
                    MarketplaceSortOrder.STOCK_ASC -> MarketplaceSortOrder.STOCK_DESC
                    MarketplaceSortOrder.STOCK_DESC -> MarketplaceSortOrder.NAME_ASC
                }
            },
            isLoading = marketplaceState.isLoading,
            actionBusy = actionBusy,
            onRefresh = ::refreshAll,
        )

        val bannerError = actionError ?: marketplaceState.error?.toUiText()
        if (bannerError != null) {
            MarketplaceErrorBanner(
                message = bannerError.asString(localizedCtx),
                enabled = !actionBusy && !marketplaceState.isLoading,
                onRetry = ::refreshAll,
            )
        }

        MarketplaceListingsBody(
            marketplaceState = marketplaceState,
            allRows = allRows,
            visibleRows = visibleRows,
            actionBusy = actionBusy,
            onOpenRegister = { openWeb(MarketplaceListing.MERCHANT_REGISTRATION_URL) },
            onRequestActivate = { row -> pendingStatusChange = row to true },
            onRequestUnlist = { row -> pendingStatusChange = row to false },
            onSyncStock = { row ->
                val listingId = row.listingId ?: return@MarketplaceListingsBody
                uiScope.launch {
                    actionBusy = true
                    actionError = null
                    try {
                        val updated = host.session.syncMarketplaceListingStock(
                            listingId = listingId,
                            listingFolderId = row.folderId,
                            versionFolderId = row.versionFolderId,
                        )
                        updated.countOnHand?.let { syncedCount ->
                            showNotice(localizedCtx.getString(ViewerResourceBridge.stringResByName("inventory_marketplace_stock_synced_notice", "Synced stock for \\\"%1\$s\\\" (%2\$d in stock)."), row.folderName, syncedCount))
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        actionError = e.toDirectDeliveryErrorUiText()
                    } finally {
                        actionBusy = false
                    }
                }
            },
            onOpenWeb = { row ->
                val url = row.editUrl ?: row.listingId?.let {
                    "${MarketplaceListing.DEFAULT_MARKETPLACE_WEB_BASE}/merchants/store/products/$it/edit"
                } ?: MarketplaceListing.DEFAULT_MARKETPLACE_WEB_BASE
                openWeb(url)
            },
            onRequestAssociate = { row -> pendingAssociateRow = row },
            onRequestCreate = ::createListingForRow,
            onRequestCheck = ::checkListingForRow,
            onRequestDisassociate = { row -> pendingDisassociateRow = row },
        )
    }

    pendingStatusChange?.let { (row, activate) ->
        val listingId = row.listingId
        if (listingId != null) {
            MarketplaceConfirmStatusDialog(
                row = row,
                listingId = listingId,
                activate = activate,
                busy = actionBusy,
                onDismiss = { pendingStatusChange = null },
                onConfirm = {
                    pendingStatusChange = null
                    uiScope.launch {
                        actionBusy = true
                        actionError = null
                        try {
                            val _ = host.session.setMarketplaceListingActive(
                                listingId = listingId,
                                active = activate,
                                listingFolderId = row.folderId,
                                versionFolderId = row.versionFolderId,
                            )
                            val msgRes = if (activate) {
                                FeatureInventoryR.string.inventory_marketplace_activated_notice
                            } else {
                                FeatureInventoryR.string.inventory_marketplace_unlisted_notice
                            }
                            showNotice(localizedCtx.getString(msgRes, row.folderName))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionError = e.toDirectDeliveryErrorUiText()
                        } finally {
                            actionBusy = false
                        }
                    }
                },
            )
        }
    }

    pendingAssociateRow?.let { row ->
        val folderId = row.folderId
        if (folderId != null) {
            MarketplaceAssociateListingDialog(
                row = row,
                busy = actionBusy,
                onDismiss = { pendingAssociateRow = null },
                onConfirm = { listingId ->
                    pendingAssociateRow = null
                    uiScope.launch {
                        actionBusy = true
                        actionError = null
                        try {
                            val _ = host.session.associateMarketplaceListing(
                                listingId = listingId,
                                listingFolderId = folderId,
                                versionFolderId = row.versionFolderId,
                            )
                            showNotice(localizedCtx.getString(FeatureInventoryR.string.inventory_marketplace_associated_notice, row.folderName, listingId))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionError = e.toDirectDeliveryErrorUiText()
                        } finally {
                            actionBusy = false
                        }
                    }
                },
            )
        }
    }

    pendingDisassociateRow?.let { row ->
        val listingId = row.listingId
        if (listingId != null) {
            MarketplaceConfirmDisassociateDialog(
                row = row,
                listingId = listingId,
                busy = actionBusy,
                onDismiss = { pendingDisassociateRow = null },
                onConfirm = {
                    pendingDisassociateRow = null
                    uiScope.launch {
                        actionBusy = true
                        actionError = null
                        try {
                            host.session.disassociateMarketplaceListing(listingId)
                            showNotice(
                                localizedCtx.getString(
                                    FeatureInventoryR.string.inventory_marketplace_disassociated_notice,
                                    row.folderName,
                                ),
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            actionError = e.toDirectDeliveryErrorUiText()
                        } finally {
                            actionBusy = false
                        }
                    }
                },
            )
        }
    }

    complianceSheetRow?.let { row ->
        MarketplaceComplianceReportSheet(
            row = row,
            report = complianceReport,
            isChecking = isCheckingCompliance,
            busy = actionBusy,
            onCreateListing = { createListingForRow(row) },
            onDismiss = {
                complianceSheetRow = null
                complianceReport = null
            },
        )
    }
}

@Composable
private fun MarketplaceSearchAndFilterHeader(
    host: ViewerHost,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    activeFilter: MarketplaceListingFilter,
    onSelectFilter: (MarketplaceListingFilter) -> Unit,
    sortOrder: MarketplaceSortOrder,
    onCycleSortOrder: () -> Unit,
    isLoading: Boolean,
    actionBusy: Boolean,
    onRefresh: () -> Unit,
) {
    val look = LocalLinkpointLook.current
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = LocalLinkpointDensity.current.screenPadding, end = LocalLinkpointDensity.current.microSpacing, top = LocalLinkpointDensity.current.menuItemVerticalPadding, bottom = LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        ThemedSearchTextField(
            value = searchQuery,
            onValueChange = onSearchQueryChange,
            enabled = !actionBusy,
            singleLine = true,
            accessibilityLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_search_placeholder),
            placeholder = {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_marketplace_search_placeholder),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            leadingIcon = { Icon(LinkpointIcons.Action.Search, contentDescription = null) },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    ThemedIconButton(
                        onClick = { onSearchQueryChange("") },
                        enabled = !actionBusy,
                        modifier = Modifier.defaultMinSize(minWidth = 48.dp, minHeight = 48.dp),
                    ) {
                        Icon(
                            LinkpointIcons.Action.ClearInput,
                            contentDescription = stringResource(ViewerResourceBridge.stringResByName("inventory_share_clear_search_cd", "Clear search")),
                        )
                    }
                }
            },
            modifier = Modifier
                .weight(1f)
                .worldTextInputFocus(host.worldInput)
                .testTag("marketplace_search_input"),
        )
        ThemedIconButton(
            onClick = onRefresh,
            enabled = !isLoading && !actionBusy,
            modifier = Modifier
                .defaultMinSize(minWidth = 48.dp, minHeight = 48.dp)
                .testTag("marketplace_refresh_button"),
        ) {
            Icon(
                LinkpointIcons.Action.Refresh,
                contentDescription = stringResource(ViewerResourceBridge.stringResByName("commerce_linden_payment_modal_refresh", "Refresh")),
            )
        }
    }

    FocusableHorizontalStrip(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("marketplace_filter_row"),
        contentPadding = PaddingValues(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
    ) {
        val stripScope = this
        Row(
            modifier = Modifier
                .selectableGroup()
                .testTag("marketplace_filter_radio_group"),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            for (filter in MarketplaceListingFilter.entries) {
                val selected = activeFilter == filter
                ThemedChip(
                    selected = selected,
                    enabled = !actionBusy,
                    role = Role.RadioButton,
                    onClick = { onSelectFilter(filter) },
                    label = { Text(stringResource(filter.labelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                    leadingIcon = if (selected) {
                        {
                            Icon(
                                imageVector = LinkpointIcons.Status.Confirm,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp),
                            )
                        }
                    } else {
                        null
                    },
                    shape = look.badgeShape,
                    modifier = with(stripScope) { Modifier.stripFocusableItem() }
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("marketplace_filter_${filter.name.lowercase()}"),
                )
            }
        }
        ThemedVerticalDivider(
            modifier = Modifier.height(20.dp),
        )
        val stockSortLabelRes = when (sortOrder) {
            MarketplaceSortOrder.NAME_ASC -> ViewerResourceBridge.stringResByName("inventory_marketplace_sort_stock", "Stock")
            MarketplaceSortOrder.STOCK_ASC -> ViewerResourceBridge.stringResByName("inventory_marketplace_sort_stock_asc", "Stock ↑")
            MarketplaceSortOrder.STOCK_DESC -> ViewerResourceBridge.stringResByName("inventory_marketplace_sort_stock_desc", "Stock ↓")
        }
        ThemedChip(
            selected = sortOrder != MarketplaceSortOrder.NAME_ASC,
            enabled = !actionBusy,
            onClick = onCycleSortOrder,
            label = { Text(stringResource(stockSortLabelRes), maxLines = 1, overflow = TextOverflow.Ellipsis) },
            leadingIcon = {
                Icon(
                    imageVector = LinkpointIcons.Action.SwapVertical,
                    contentDescription = null,
                    modifier = Modifier.size(16.dp),
                )
            },
            shape = look.badgeShape,
            modifier = Modifier
                .stripFocusableItem()
                .defaultMinSize(minHeight = 48.dp)
                .testTag("marketplace_sort_stock"),
        )
    }
}

@Composable
private fun MarketplaceErrorBanner(
    message: String,
    enabled: Boolean,
    onRetry: () -> Unit,
) {
    ThemedInlineStatusBanner(
        message = message,
        tone = StatusBadgeTone.ERROR,
        icon = null,
        liveRegionMode = LiveRegionMode.Polite,
        modifier = Modifier
            .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.microSpacing)
            .testTag("marketplace_error_banner"),
        trailingAction = {
            ThemedButton(
                onClick = onRetry,
                enabled = enabled,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_error_retry"),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_retry", "Retry")))
            }
        },
    )
}

@Composable
private fun MarketplaceListingsBody(
    marketplaceState: MarketplaceListingsState,
    allRows: List<MarketplaceListingRow>,
    visibleRows: List<MarketplaceListingRow>,
    actionBusy: Boolean,
    onOpenRegister: () -> Unit,
    onRequestActivate: (MarketplaceListingRow) -> Unit,
    onRequestUnlist: (MarketplaceListingRow) -> Unit,
    onSyncStock: (MarketplaceListingRow) -> Unit,
    onOpenWeb: (MarketplaceListingRow) -> Unit,
    onRequestAssociate: (MarketplaceListingRow) -> Unit,
    onRequestCreate: (MarketplaceListingRow) -> Unit,
    onRequestCheck: (MarketplaceListingRow) -> Unit,
    onRequestDisassociate: (MarketplaceListingRow) -> Unit,
) {
    when {
        marketplaceState.merchantStatus == MarketplaceMerchantStatus.NOT_MERCHANT -> {
            MarketplaceNotMerchantCard(
                onRegister = onOpenRegister,
            )
        }

        marketplaceState.isLoading && allRows.isEmpty() -> {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .shellOverlayBottomPadding()
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = LocalLinkpointDensity.current.screenPadding, vertical = LocalLinkpointDensity.current.menuItemVerticalPadding)
                    .testTag("marketplace_loading_indicator"),
            ) {
                SkeletonCardList(
                    contentDescription = stringResource(FeatureInventoryR.string.inventory_marketplace_loading),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        visibleRows.isEmpty() -> {
            val emptyMessage = if (allRows.isEmpty()) {
                stringResource(FeatureInventoryR.string.inventory_empty_marketplace)
            } else {
                stringResource(FeatureInventoryR.string.inventory_marketplace_no_matches)
            }
            LinkpointStateBlock(
                message = emptyMessage,
                applyShellOverlayBottomPadding = true,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("marketplace_empty_state"),
            )
        }

        else -> {
            LazyColumn(
                contentPadding = PaddingValues(
                    horizontal = LocalLinkpointDensity.current.screenPadding,
                    vertical = LocalLinkpointDensity.current.menuItemVerticalPadding,
                ).withShellOverlayBottom(),
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.sectionCardStackSpacing),
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("marketplace_listings_list"),
            ) {
                items(visibleRows, key = { it.stableKey }) { row ->
                    MarketplaceListingCard(
                        row = row,
                        busy = actionBusy,
                        onActivate = { onRequestActivate(row) },
                        onUnlist = { onRequestUnlist(row) },
                        onSyncStock = { onSyncStock(row) },
                        onOpenWeb = { onOpenWeb(row) },
                        onAssociate = { onRequestAssociate(row) },
                        onCreateListing = { onRequestCreate(row) },
                        onCheckListing = { onRequestCheck(row) },
                        onDisassociate = { onRequestDisassociate(row) },
                    )
                }
            }
        }
    }
}

@Composable
private fun MarketplaceNotMerchantCard(
    onRegister: () -> Unit,
) {
    val density = LocalLinkpointDensity.current
    Column(
        modifier = Modifier
            .fillMaxSize()
            .shellOverlayBottomPadding()
            .verticalScroll(rememberScrollState()),
    ) {
        ThemedCard(
            contentPadding = PaddingValues(
                horizontal = resolveThemedCardHorizontalPadding(
                    look = LocalLinkpointLook.current,
                    defaultHorizontal = density.screenPadding,
                ),
                vertical = density.screenPadding,
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(density.sectionSpacing)
                .testTag("marketplace_not_merchant_card"),
        ) {
            Column(
                verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
            ) {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_marketplace_not_merchant_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_marketplace_not_merchant_body),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                ThemedButton(
                    onClick = onRegister,
                    variant = ThemedButtonVariant.PRIMARY,
                    modifier = Modifier
                        .fillMaxWidth()
                        .defaultMinSize(minHeight = 48.dp)
                        .testTag("marketplace_register_button"),
                ) {
                    Icon(
                        imageVector = LinkpointIcons.Action.OpenExternal,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                    Spacer(Modifier.width(LocalLinkpointDensity.current.itemSpacing))
                    Text(stringResource(FeatureInventoryR.string.inventory_marketplace_not_merchant_action))
                }
            }
        }
    }
}

@Composable
private fun MarketplaceListingCard(
    row: MarketplaceListingRow,
    busy: Boolean,
    onActivate: () -> Unit,
    onUnlist: () -> Unit,
    onSyncStock: () -> Unit,
    onOpenWeb: () -> Unit,
    onAssociate: () -> Unit,
    onCreateListing: () -> Unit,
    onCheckListing: () -> Unit,
    onDisassociate: () -> Unit,
) {
    val cardTag = "marketplace_card_${row.stableKey}"
    ThemedCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag(cardTag),
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.sectionSpacing),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
                ) {
                    Text(
                        text = row.folderName,
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    val stockCount = row.effectiveStockCount
                    val listingId = row.listingId
                    val subtitle = when {
                        listingId != null && stockCount != null ->
                            stringResource(FeatureInventoryR.string.inventory_marketplace_id_stock_subtitle, listingId, stockCount)

                        listingId != null ->
                            stringResource(FeatureInventoryR.string.inventory_marketplace_id_unlimited_subtitle, listingId)

                        else ->
                            pluralStringResource(
                                FeatureInventoryR.plurals.inventory_marketplace_unassociated_subtitle,
                                row.versionFolderCount,
                                row.versionFolderCount,
                            )
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                MarketplaceStatusBadge(status = row.status)
            }

            when (row.status) {
                MarketplaceListingStatus.ACTIVE -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_unlist),
                            entityName = row.folderName,
                            onClick = onUnlist,
                            enabled = !busy,
                            style = EntityActionButtonStyle.OUTLINED,
                            modifier = Modifier.testTag("marketplace_unlist_${row.stableKey}"),
                        )
                        if (row.folderId != null) {
                            ThemedEntityActionButton(
                                actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_check_listing),
                                entityName = row.folderName,
                                onClick = onCheckListing,
                                enabled = !busy,
                                style = EntityActionButtonStyle.OUTLINED,
                                modifier = Modifier.testTag("marketplace_check_${row.stableKey}"),
                            )
                        }
                        if (row.hasStockTracking) {
                            ThemedEntityActionButton(
                                actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_sync_stock),
                                entityName = row.folderName,
                                onClick = onSyncStock,
                                enabled = !busy,
                                style = EntityActionButtonStyle.OUTLINED,
                                modifier = Modifier.testTag("marketplace_sync_stock_${row.stableKey}"),
                            )
                        }
                        ThemedEntityActionButton(
                            actionLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_marketplace_action_web", "Web")),
                            entityName = row.folderName,
                            onClick = onOpenWeb,
                            enabled = !busy,
                            style = EntityActionButtonStyle.TEXT,
                            icon = LinkpointIcons.Action.OpenExternal,
                            modifier = Modifier.testTag("marketplace_web_${row.stableKey}"),
                        )
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_disassociate),
                            entityName = row.folderName,
                            onClick = onDisassociate,
                            enabled = !busy && row.listingId != null,
                            style = EntityActionButtonStyle.TEXT,
                            modifier = Modifier.testTag("marketplace_disassociate_${row.stableKey}"),
                        )
                    }
                }

                MarketplaceListingStatus.INACTIVE -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_activate),
                            entityName = row.folderName,
                            onClick = onActivate,
                            enabled = !busy,
                            style = EntityActionButtonStyle.FILLED,
                            modifier = Modifier.testTag("marketplace_activate_${row.stableKey}"),
                        )
                        if (row.folderId != null) {
                            ThemedEntityActionButton(
                                actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_check_listing),
                                entityName = row.folderName,
                                onClick = onCheckListing,
                                enabled = !busy,
                                style = EntityActionButtonStyle.OUTLINED,
                                modifier = Modifier.testTag("marketplace_check_${row.stableKey}"),
                            )
                        }
                        if (row.hasStockTracking) {
                            ThemedEntityActionButton(
                                actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_sync_stock),
                                entityName = row.folderName,
                                onClick = onSyncStock,
                                enabled = !busy,
                                style = EntityActionButtonStyle.OUTLINED,
                                modifier = Modifier.testTag("marketplace_sync_stock_${row.stableKey}"),
                            )
                        }
                        ThemedEntityActionButton(
                            actionLabel = stringResource(ViewerResourceBridge.stringResByName("inventory_marketplace_action_web", "Web")),
                            entityName = row.folderName,
                            onClick = onOpenWeb,
                            enabled = !busy,
                            style = EntityActionButtonStyle.TEXT,
                            icon = LinkpointIcons.Action.OpenExternal,
                            modifier = Modifier.testTag("marketplace_web_${row.stableKey}"),
                        )
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_disassociate),
                            entityName = row.folderName,
                            onClick = onDisassociate,
                            enabled = !busy && row.listingId != null,
                            style = EntityActionButtonStyle.TEXT,
                            modifier = Modifier.testTag("marketplace_disassociate_${row.stableKey}"),
                        )
                    }
                }

                MarketplaceListingStatus.UNASSOCIATED -> {
                    ThemedFlowActionRow(
                        horizontalSpacing = 8.dp,
                        verticalSpacing = 8.dp,
                        itemVerticalAlignment = Alignment.CenterVertically,
                    ) {
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_create_listing),
                            entityName = row.folderName,
                            onClick = onCreateListing,
                            enabled = !busy && row.folderId != null,
                            style = EntityActionButtonStyle.FILLED,
                            modifier = Modifier.testTag("marketplace_create_${row.stableKey}"),
                        )
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_check_listing),
                            entityName = row.folderName,
                            onClick = onCheckListing,
                            enabled = !busy && row.folderId != null,
                            style = EntityActionButtonStyle.OUTLINED,
                            modifier = Modifier.testTag("marketplace_check_${row.stableKey}"),
                        )
                        ThemedEntityActionButton(
                            actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_associate_id),
                            entityName = row.folderName,
                            onClick = onAssociate,
                            enabled = !busy && row.folderId != null,
                            style = EntityActionButtonStyle.TEXT,
                            modifier = Modifier.testTag("marketplace_associate_${row.stableKey}"),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun MarketplaceStatusBadge(status: MarketplaceListingStatus) {
    val (bgColor, fgColor, labelRes) = when (status) {
        MarketplaceListingStatus.ACTIVE -> Triple(
            MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.SECONDARY),
            MaterialTheme.colorScheme.secondary,
            ViewerResourceBridge.stringResByName("inventory_marketplace_status_active", "Active"),
        )

        MarketplaceListingStatus.INACTIVE -> Triple(
            MaterialTheme.colorScheme.themedSubtleContainerTint(ContainerTone.TERTIARY),
            MaterialTheme.colorScheme.tertiary,
            ViewerResourceBridge.stringResByName("inventory_marketplace_status_inactive", "Inactive"),
        )

        MarketplaceListingStatus.UNASSOCIATED -> Triple(
            MaterialTheme.colorScheme.surfaceVariant,
            MaterialTheme.colorScheme.onSurfaceVariant,
            FeatureInventoryR.string.inventory_marketplace_status_unassociated,
        )
    }
    ThemedSurface(
        role = ThemedSurfaceRole.BADGE,
        containerColor = bgColor,
        useDefaultBorder = false,
        allowBorderlessInBrutalist = false,
    ) {
        Row(
            modifier = Modifier.padding(horizontal = LocalLinkpointDensity.current.listSpacing, vertical = LocalLinkpointDensity.current.microSpacing),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing),
        ) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(LocalLinkpointLook.current.hudStatusIndicatorShape)
                    .background(fgColor),
            )
            Text(
                text = stringResource(labelRes),
                style = MaterialTheme.typography.labelSmall,
                color = fgColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun MarketplaceConfirmStatusDialog(
    row: MarketplaceListingRow,
    listingId: Int,
    activate: Boolean,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val titleRes = if (activate) {
        FeatureInventoryR.string.inventory_marketplace_activate_confirm_title
    } else {
        FeatureInventoryR.string.inventory_marketplace_unlist_confirm_title
    }
    val bodyRes = if (activate) {
        FeatureInventoryR.string.inventory_marketplace_activate_confirm_body
    } else {
        FeatureInventoryR.string.inventory_marketplace_unlist_confirm_body
    }
    val actionRes = if (activate) {
        FeatureInventoryR.string.inventory_marketplace_action_activate
    } else {
        FeatureInventoryR.string.inventory_marketplace_action_unlist
    }
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(titleRes),
        text = { Text(stringResource(bodyRes, row.folderName, listingId)) },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = !busy,
                variant = if (activate) ThemedButtonVariant.PRIMARY else ThemedButtonVariant.OUTLINED,
                stateDescription = stringResource(actionRes),
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_confirm_status_action"),
            ) {
                Text(stringResource(actionRes))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                enabled = !busy,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    )
}

@Composable
private fun MarketplaceAssociateListingDialog(
    row: MarketplaceListingRow,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (Int) -> Unit,
) {
    var idText by rememberSaveable { mutableStateOf("") }
    var validationError by remember { mutableStateOf(false) }
    val parsedId = idText.trim().toIntOrNull()?.takeIf { it > 0 }

    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureInventoryR.string.inventory_marketplace_associate_dialog_title),
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(LocalLinkpointLook.current.densityTokens.listSpacing)) {
                Text(
                    text = stringResource(FeatureInventoryR.string.inventory_marketplace_associate_dialog_body, row.folderName),
                    style = MaterialTheme.typography.bodyMedium,
                )
                ThemedTextField(
                    value = idText,
                    onValueChange = {
                        idText = it.filter { ch -> ch.isDigit() }
                        validationError = false
                    },
                    enabled = !busy,
                    singleLine = true,
                    label = { Text(stringResource(FeatureInventoryR.string.inventory_marketplace_associate_id_label)) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("marketplace_associate_id_input"),
                )
                if (validationError) {
                    Text(
                        text = stringResource(FeatureInventoryR.string.inventory_marketplace_associate_invalid_id),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        },
        confirmButton = {
            ThemedButton(
                onClick = {
                    if (parsedId != null) {
                        onConfirm(parsedId)
                    } else {
                        validationError = true
                    }
                },
                enabled = !busy,
                variant = ThemedButtonVariant.PRIMARY,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_associate_confirm_button"),
            ) {
                Text(stringResource(FeatureInventoryR.string.inventory_marketplace_associate_confirm))
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                enabled = !busy,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    )
}

@Composable
private fun MarketplaceConfirmDisassociateDialog(
    row: MarketplaceListingRow,
    listingId: Int,
    busy: Boolean,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    val actionLabel = stringResource(FeatureInventoryR.string.inventory_marketplace_action_disassociate)
    ThemedAlertDialog(
        onDismissRequest = onDismiss,
        title = stringResource(FeatureInventoryR.string.inventory_marketplace_disassociate_confirm_title),
        text = { Text(stringResource(FeatureInventoryR.string.inventory_marketplace_disassociate_confirm_body, row.folderName, listingId)) },
        confirmButton = {
            ThemedButton(
                onClick = onConfirm,
                enabled = !busy,
                variant = ThemedButtonVariant.OUTLINED,
                stateDescription = actionLabel,
                modifier = Modifier
                    .defaultMinSize(minHeight = 48.dp)
                    .testTag("marketplace_confirm_disassociate_action"),
            ) {
                Text(actionLabel)
            }
        },
        dismissButton = {
            ThemedButton(
                onClick = onDismiss,
                enabled = !busy,
                variant = ThemedButtonVariant.TEXT,
                modifier = Modifier.defaultMinSize(minHeight = 48.dp),
            ) {
                Text(stringResource(ViewerResourceBridge.stringResByName("action_cancel", "Cancel")))
            }
        },
    )
}

fun openMarketplaceExternalUrl(
    context: Context,
    url: String,
) {
    val trimmed = url.trim()
    if (!trimmed.startsWith("https://", ignoreCase = true)) return
    val _ = runCatching {
        val intent = Intent(Intent.ACTION_VIEW, trimmed.toUri()).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        context.startActivity(intent)
    }
}
