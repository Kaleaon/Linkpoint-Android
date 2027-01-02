package app.linkpoint.core.inventory

import app.linkpoint.core.ViewerSession
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.Caps
import app.linkpoint.core.net.EndpointPolicy
import app.linkpoint.core.net.GridCapabilityProfile
import app.linkpoint.core.net.GridPlatform
import app.linkpoint.core.net.Http
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.UUID

/**
 * Session delegate owning Second Life Marketplace (SLM) DirectDelivery operations and state
 * updates so [app.linkpoint.core.ViewerSession] stays focused on core lifecycle orchestration.
 */
internal class DirectDeliverySessionDelegate(
    private val http: Http,
    private val endpointPolicy: EndpointPolicy,
    private val gridCapabilityProfile: () -> GridCapabilityProfile,
    private val transportOverride: () -> DirectDeliveryTransport?,
    private val state: MutableStateFlow<MarketplaceListingsState>,
    private val inventoryState: () -> InventoryState,
    private val fetchInventoryFolder: suspend (UUID, Boolean) -> Unit,
) {
    private fun requireClient(): DirectDeliveryClient {
        val profile = gridCapabilityProfile()
        if (profile.platform == GridPlatform.LOCAL || profile.platform == GridPlatform.OPENSIM) {
            throw DirectDeliveryUnavailableException(
                statusCode = 403,
                message = "DirectDelivery Marketplace is not supported on ${profile.platform.name} grids",
                error = DirectDeliveryError.UnsupportedGrid(profile.platform),
            )
        }
        val capUrl = profile.capability(Caps.CAP_DIRECT_DELIVERY)
            ?: throw DirectDeliveryUnavailableException(
                statusCode = 404,
                message = "DirectDelivery capability is not available on this region",
                error = DirectDeliveryError.MissingCapability,
            )
        val transport = transportOverride() ?: HttpDirectDeliveryTransport(
            http = http,
            endpointPolicy = endpointPolicy,
            maxResponseBytes = Caps.MAX_CAPABILITY_RESPONSE_BYTES,
        )
        return DirectDeliveryClient(
            transport = transport,
            capabilityUrl = capUrl,
        )
    }

    suspend fun refreshMarketplaceListings(force: Boolean = false) {
        val profile = gridCapabilityProfile()
        if (profile.platform == GridPlatform.LOCAL || profile.platform == GridPlatform.OPENSIM) {
            state.value = MarketplaceListingsState()
            return
        }
        val current = state.value
        if (!force && current.isLoading) return
        state.value = current.copy(isLoading = true, error = null)
        try {
            val client = requireClient()
            val merchantStatus = client.getMerchantStatus()
            if (merchantStatus == MarketplaceMerchantStatus.NOT_MERCHANT) {
                state.value = MarketplaceListingsState(
                    merchantStatus = MarketplaceMerchantStatus.NOT_MERCHANT,
                    listings = emptyList(),
                    isLoading = false,
                    error = null,
                    lastSyncedEpochMs = System.currentTimeMillis(),
                )
                return
            }
            val listings = client.getListings()
            state.value = MarketplaceListingsState(
                merchantStatus = merchantStatus,
                listings = listings,
                isLoading = false,
                error = null,
                lastSyncedEpochMs = System.currentTimeMillis(),
            )
        } catch (e: CancellationException) {
            state.value = state.value.copy(isLoading = false)
            throw e
        } catch (e: DirectDeliveryHttpException) {
            state.value = state.value.copy(
                isLoading = false,
                error = e.error,
            )
        } catch (_: Exception) {
            state.value = state.value.copy(
                isLoading = false,
                error = DirectDeliveryError.LoadFailed,
            )
        }
    }

    suspend fun setMarketplaceListingActive(
        listingId: Int,
        active: Boolean,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing {
        val client = requireClient()
        val updated = client.updateListing(
            listingId = listingId,
            isListed = active,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
        )
        upsertMarketplaceListing(updated)
        return updated
    }

    suspend fun syncMarketplaceListingStock(
        listingId: Int,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing {
        val client = requireClient()
        val existing = state.value.listings.firstOrNull { it.listingId == listingId }
        val resolvedListingFolderId = listingFolderId ?: existing?.listingUuid
        var resolvedVersionFolderId = versionFolderId ?: existing?.versionFolderUuid
        if (resolvedListingFolderId == null && resolvedVersionFolderId == null) {
            throw DirectDeliveryHttpException(
                statusCode = 0,
                message = "Listing $listingId has no local inventory folder for stock sync",
                error = DirectDeliveryError.MissingStockFolder,
            )
        }

        var inv = inventoryState()
        if (resolvedListingFolderId != null) {
            inv = fetchAndVerifyFolderLoaded(resolvedListingFolderId)
            if (resolvedVersionFolderId == null) {
                val listingChildren = inv.folders.values.filter { it.parentId == resolvedListingFolderId }
                resolvedVersionFolderId = listingChildren.firstOrNull {
                    it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION
                }?.id ?: listingChildren.firstOrNull {
                    it.typeDefault == -1
                }?.id
            }
        }
        if (resolvedVersionFolderId != null && resolvedVersionFolderId != resolvedListingFolderId) {
            inv = fetchAndVerifyFolderLoaded(resolvedVersionFolderId)
        }

        val stockFolder = resolvedVersionFolderId?.let { versionId ->
            inv.folders.values.firstOrNull {
                it.parentId == versionId && it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK
            }
        } ?: resolvedListingFolderId?.let { folderId ->
            inv.folders.values.firstOrNull {
                it.parentId == folderId && it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK
            }
        } ?: throw DirectDeliveryHttpException(
            statusCode = 0,
            message = "No FT_MARKETPLACE_STOCK folder found for listing $listingId",
            error = DirectDeliveryError.MissingStockFolder,
        )

        inv = fetchAndVerifyFolderLoaded(stockFolder.id)
        val verifiedStockCount = countNonLinkItems(inv, stockFolder.id)

        val updated = client.updateListing(
            listingId = listingId,
            isListed = existing?.isListed,
            listingFolderId = resolvedListingFolderId,
            versionFolderId = resolvedVersionFolderId,
            countOnHand = verifiedStockCount,
        )
        val resolved = updated.copy(countOnHand = updated.countOnHand ?: verifiedStockCount)
        upsertMarketplaceListing(resolved)
        return resolved
    }

    private fun countNonLinkItems(inv: InventoryState, folderId: UUID): Int = inv.items[folderId].orEmpty().count { !it.isLink }

    private suspend fun ensureFolderLoaded(
        folderId: UUID,
        operation: String,
    ): InventoryState {
        val current = inventoryState()
        if (folderId in current.loaded) {
            return current
        }
        return fetchAndVerifyFolderLoaded(folderId, operation)
    }

    private suspend fun fetchAndVerifyFolderLoaded(
        folderId: UUID,
        operation: String = "Marketplace stock sync",
    ): InventoryState {
        try {
            fetchInventoryFolder(folderId, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw DirectDeliveryHttpException(
                statusCode = 0,
                message = "Failed to fetch inventory folder $folderId before $operation: ${e.message}",
                cause = e,
                error = DirectDeliveryError.StockFolderFetchFailed,
            )
        }
        val updated = inventoryState()
        if (folderId !in updated.loaded) {
            throw DirectDeliveryHttpException(
                statusCode = 0,
                message = "Inventory folder $folderId was not marked loaded after fetch",
                error = DirectDeliveryError.StockFolderFetchFailed,
            )
        }
        return updated
    }

    suspend fun associateMarketplaceListing(
        listingId: Int,
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceListing {
        val client = requireClient()
        val updated = client.associateInventory(
            listingId = listingId,
            listingFolderId = listingFolderId,
            versionFolderId = versionFolderId,
        )
        upsertMarketplaceListing(updated)
        return updated
    }

    suspend fun createMarketplaceListing(
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
        title: String? = null,
    ): MarketplaceListing {
        val client = requireClient()
        var inv = ensureFolderLoaded(listingFolderId, "Marketplace listing creation")
        val listingFolder = inv.folders[listingFolderId]
        val resolvedTitle = title?.trim()?.takeIf { it.isNotEmpty() }
            ?: listingFolder?.name?.trim()?.takeIf { it.isNotEmpty() }
        val resolvedVersionFolderId = versionFolderId ?: run {
            val children = inv.folders.values.filter { it.parentId == listingFolderId }
            children.firstOrNull { it.typeDefault == ViewerSession.FT_MARKETPLACE_VERSION }?.id
                ?: children.firstOrNull { it.typeDefault == -1 }?.id
        }
        if (resolvedVersionFolderId != null && resolvedVersionFolderId != listingFolderId) {
            inv = ensureFolderLoaded(resolvedVersionFolderId, "Marketplace listing creation")
        }
        val stockFolder = resolvedVersionFolderId?.let { versionId ->
            inv.folders.values.firstOrNull {
                it.parentId == versionId && it.typeDefault == ViewerSession.FT_MARKETPLACE_STOCK
            }
        }
        val stockCount = stockFolder?.let { sf ->
            inv = ensureFolderLoaded(sf.id, "Marketplace listing creation")
            countNonLinkItems(inv, sf.id)
        }
        val created = client.createListing(
            listingFolderId = listingFolderId,
            versionFolderId = resolvedVersionFolderId,
            title = resolvedTitle,
            countOnHand = stockCount,
        )
        upsertMarketplaceListing(created)
        return created
    }

    suspend fun disassociateMarketplaceListing(listingId: Int) {
        val client = requireClient()
        client.deleteListing(listingId)
        val current = state.value
        state.value = current.copy(
            listings = current.listings.filterNot { it.listingId == listingId },
            error = null,
            lastSyncedEpochMs = System.currentTimeMillis(),
        )
    }

    suspend fun validateMarketplaceListingFolder(
        listingFolderId: UUID,
        versionFolderId: UUID? = null,
    ): MarketplaceValidationReport = MarketplaceListingValidator.validate(
        listingFolderId = listingFolderId,
        versionFolderId = versionFolderId,
        inventoryState = inventoryState,
        fetchInventoryFolder = fetchInventoryFolder,
    )

    private fun upsertMarketplaceListing(updated: MarketplaceListing) {
        val current = state.value
        val existingIndex = current.listings.indexOfFirst { it.listingId == updated.listingId }
        val nextListings = if (existingIndex >= 0) {
            current.listings.toMutableList().apply {
                val prior = this[existingIndex]
                this[existingIndex] = updated.copy(
                    listingUuid = updated.listingUuid ?: prior.listingUuid,
                    versionFolderUuid = updated.versionFolderUuid ?: prior.versionFolderUuid,
                    editUrl = updated.editUrl ?: prior.editUrl,
                    countOnHand = updated.countOnHand ?: prior.countOnHand,
                    title = updated.title ?: prior.title,
                )
            }
        } else {
            current.listings + updated
        }
        state.value = current.copy(
            merchantStatus = MarketplaceMerchantStatus.MERCHANT,
            listings = nextListings,
            error = null,
            lastSyncedEpochMs = System.currentTimeMillis(),
        )
    }
}
