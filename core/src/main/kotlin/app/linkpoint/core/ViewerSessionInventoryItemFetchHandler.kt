package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.ViewerSession.Companion.INVENTORY_FETCH_BATCH_SIZE
import app.linkpoint.core.ViewerSession.Companion.MAX_SUBTREE_PREFETCH_ITERATIONS
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.Incoming
import app.linkpoint.core.net.Messages
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.longOrNull
import java.time.Instant
import java.util.UUID
import java.util.concurrent.atomic.AtomicBoolean

private data class ItemFetchBatch(
    val capUrl: String,
    val itemIds: List<UUID>,
    val ownerId: UUID,
    val isLibrary: Boolean,
)

/**
 * Fetch individual unloaded inventory items by ID through `FetchInventory2` (batched), falling
 * back to AISv3 `GET /item/{id}` when `FetchInventory2` is unavailable or leaves items unresolved.
 * Merges fetched items into [_inventory] without marking their parent folders as loaded.
 */
internal suspend fun ViewerSession.fetchInventoryItemsImpl(
    itemIds: Collection<UUID>,
    forceRefresh: Boolean = false,
): List<InventoryItem> {
    return run {
        requireConnected()
        val inv = _inventory.value
        val missingIds = itemIds
            .asSequence()
            .filter { it != Messages.NULL_UUID && (forceRefresh || inv.findItem(it) == null) }
            .distinct()
            .toList()
        if (missingIds.isEmpty()) return emptyList()

        val remaining = LinkedHashSet<UUID>(missingIds)
        val queriedPersonalAuthoritatively = HashSet<UUID>()
        val queriedLibraryAuthoritatively = HashSet<UUID>()
        val fetched = ArrayList<InventoryItem>()

        suspend fun postItemFetchBatch(capUrl: String, batch: List<UUID>, ownerId: UUID): Pair<List<InventoryItem>, Boolean> {
            val request = Llsd.toXml(
                mapOf(
                    "agent_id" to agentId,
                    "items" to batch.map { id ->
                        mapOf("item_id" to id, "owner_id" to ownerId)
                    },
                ),
            )
            return try {
                val r = http.post(
                    capUrl,
                    request.toByteArray(),
                    "application/llsd+xml",
                    mapOf("Accept" to "application/llsd+xml"),
                    60_000,
                )
                if (!r.ok) {
                    emptyList<InventoryItem>() to false
                } else {
                    val response = Llsd.parseXml(r.body).asLlsdMap()
                    if (response == null) {
                        emptyList<InventoryItem>() to false
                    } else {
                        val items = response["items"].asLlsdList().orEmpty().mapNotNull { entry ->
                            entry.asLlsdMap()?.let { parseLlsdInventoryItem(it, requiredParentId = null) }
                        }
                        items to true
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList<InventoryItem>() to false
            }
        }

        val (knownLibraryIds, knownPersonalOrUnknownIds) = missingIds.partition { id ->
            inv.findItem(id)?.let { inv.isLibraryItem(it) } == true
        }
        val fetchCap = _capabilities.value["FetchInventory2"]?.takeIf { it.isNotBlank() }
        val fetchLibCap = _capabilities.value["FetchLib2"]?.takeIf { it.isNotBlank() }
        val libraryOwner = inv.libraryOwnerId
        val semaphore = Semaphore(INVENTORY_FETCH_CONCURRENCY)

        val initialBatches = buildList {
            if (knownLibraryIds.isNotEmpty() && libraryOwner != null) {
                val libCap = fetchLibCap ?: fetchCap
                if (libCap != null) {
                    for (batch in knownLibraryIds.chunked(50)) {
                        this += ItemFetchBatch(libCap, batch, libraryOwner, isLibrary = true)
                    }
                }
            }
            if (fetchCap != null && knownPersonalOrUnknownIds.isNotEmpty()) {
                for (batch in knownPersonalOrUnknownIds.chunked(50)) {
                    this += ItemFetchBatch(fetchCap, batch, agentId, isLibrary = false)
                }
            }
        }
        if (initialBatches.isNotEmpty()) {
            val initialResults = coroutineScope {
                initialBatches.map { fetchBatch ->
                    async {
                        semaphore.withPermit {
                            fetchBatch to postItemFetchBatch(fetchBatch.capUrl, fetchBatch.itemIds, fetchBatch.ownerId)
                        }
                    }
                }.awaitAll()
            }
            for ((fetchBatch, result) in initialResults) {
                val (batchItems, succeeded) = result
                if (succeeded) {
                    if (fetchBatch.isLibrary) {
                        queriedLibraryAuthoritatively.addAll(fetchBatch.itemIds)
                    } else {
                        queriedPersonalAuthoritatively.addAll(fetchBatch.itemIds)
                    }
                }
                for (item in batchItems) {
                    fetched += item
                    remaining.remove(item.id)
                }
            }
        }

        if (remaining.isNotEmpty() && libraryOwner != null) {
            val libCap = fetchLibCap ?: fetchCap
            if (libCap != null) {
                val retryResults = coroutineScope {
                    remaining.toList().chunked(50).map { batch ->
                        async {
                            semaphore.withPermit {
                                batch to postItemFetchBatch(libCap, batch, libraryOwner)
                            }
                        }
                    }.awaitAll()
                }
                for ((batch, result) in retryResults) {
                    val (batchItems, succeeded) = result
                    if (succeeded) {
                        queriedLibraryAuthoritatively.addAll(batch)
                    }
                    for (item in batchItems) {
                        fetched += item
                        remaining.remove(item.id)
                    }
                }
            }
        }

        if (remaining.isNotEmpty()) {
            val aisUrl = _capabilities.value["InventoryAPIv3"]?.takeIf { it.isNotBlank() }
            if (aisUrl != null) {
                val aisClient = AisClient(HttpAisTransport(http), aisUrl)
                val aisResults = coroutineScope {
                    remaining.toList().map { id ->
                        async {
                            semaphore.withPermit {
                                try {
                                    val body = aisClient.getItem(id.toString())
                                    Triple(id, parseAisItemResponse(body, id), false)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: AisHttpException) {
                                    Triple(id, null, e.statusCode == 404 || e.statusCode == 410)
                                } catch (_: Exception) {
                                    Triple(id, null, false)
                                }
                            }
                        }
                    }.awaitAll()
                }
                for ((id, parsed, authoritativeMissing) in aisResults) {
                    if (authoritativeMissing) {
                        queriedPersonalAuthoritatively.add(id)
                    }
                    if (parsed != null) {
                        fetched += parsed
                        remaining.remove(id)
                    }
                }
            }
        }

        for (item in fetched) {
            confirmedMissingInventoryItemIds.remove(item.id)
        }
        val knownLibraryIdSet = if (knownLibraryIds.isEmpty()) emptySet() else knownLibraryIds.toHashSet()
        val hasLibrary = libraryOwner != null || inv.libraryRootId != null
        for (id in remaining) {
            val confirmedMissing = when {
                id in knownLibraryIdSet -> id in queriedLibraryAuthoritatively
                hasLibrary -> id in queriedPersonalAuthoritatively && id in queriedLibraryAuthoritatively
                else -> id in queriedPersonalAuthoritatively
            }
            if (confirmedMissing) {
                confirmedMissingInventoryItemIds.add(id)
            }
        }

        if (fetched.isNotEmpty()) {
            updateInventoryState { st, index ->
                val nextItems = LinkedHashMap<UUID, List<InventoryItem>>(st.items)
                val updatedFolders = LinkedHashMap<UUID, List<InventoryItem>>()
                for (item in fetched) {
                    if (item.id == Messages.NULL_UUID) continue
                    val priorFolder = index[item.id]
                    if (priorFolder != null && priorFolder != item.parentId) {
                        nextItems[priorFolder]?.let { priorList ->
                            val filtered = priorList.filterNot { it.id == item.id }
                            nextItems[priorFolder] = filtered
                            updatedFolders[priorFolder] = filtered
                        }
                    }
                    val existing = nextItems[item.parentId].orEmpty()
                    val updatedList = (existing.filterNot { it.id == item.id } + item)
                        .sortedBy { it.name.lowercase() }
                    nextItems[item.parentId] = updatedList
                    updatedFolders[item.parentId] = updatedList
                    index[item.id] = item.parentId
                }
                st.copyWithFolderItemsDelta(
                    items = nextItems,
                    updatedFolders = updatedFolders,
                )
            }
            val fetchedIds = fetched.asSequence()
                .map { it.id }
                .filter { it != Messages.NULL_UUID }
                .distinct()
                .toList()
            if (fetchedIds.isNotEmpty()) {
                recordKnownInventoryIds(fetchedIds)
                trashPendingDeclinedOffers(fetchedIds, fromFetchedInventory = true)
            }
        }
        return fetched
    }
}

internal suspend fun ViewerSession.ensureLinkTargetsLoaded(items: Collection<InventoryItem>) {
    if (items.isEmpty() || !hasItemFetchCapability()) return
    val visited = HashSet<UUID>()
    var current = items.toList()
    repeat(3) {
        val inv = _inventory.value
        val missing = ArrayList<UUID>()
        for (item in current) {
            if (item.assetType != AT_LINK) continue
            val targetId = item.assetId ?: continue
            if (targetId == Messages.NULL_UUID) continue
            if (inv.findItem(targetId) == null && visited.add(targetId)) {
                missing += targetId
            }
        }
        if (missing.isEmpty()) return
        val fetched = fetchInventoryItems(missing)
        if (fetched.isEmpty()) return
        current = fetched
    }
}
