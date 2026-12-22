package app.linkpoint.core.inventory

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
        stockCount: Int,
        listingFolderId: UUID? = null,
        versionFolderId: UUID? = null,
    ): MarketplaceListing {
        val client = requireClient()
        val existing = state.value.listings.firstOrNull { it.listingId == listingId }
        val updated = client.updateListing(
            listingId = listingId,
            isListed = existing?.isListed,
            listingFolderId = listingFolderId ?: existing?.listingUuid,
            versionFolderId = versionFolderId ?: existing?.versionFolderUuid,
            countOnHand = stockCount,
        )
        upsertMarketplaceListing(updated)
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
