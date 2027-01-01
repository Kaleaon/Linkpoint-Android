package app.linkpoint.core

import app.linkpoint.core.ViewerSession.Companion.AT_LINK
import app.linkpoint.core.inventory.AisClient
import app.linkpoint.core.inventory.AisHttpException
import app.linkpoint.core.inventory.HttpAisTransport
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.LlsdDate
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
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

internal fun ViewerSession.parseInventoryType(value: Any?, nameToType: (String) -> Int): Int = when (value) {
    is Number -> value.toInt()
    is String -> value.trim().let { it.toIntOrNull() ?: nameToType(it.lowercase()) }
    else -> -1
}

internal fun ViewerSession.inventoryAssetType(value: String): Int = when (value) {
    "texture" -> 0
    "sound" -> 1
    "callcard" -> 2
    "landmark" -> 3
    "clothing" -> 5
    "object" -> 6
    "notecard" -> 7
    "category" -> 8
    "lsltext" -> 10
    "lslbyte" -> 11
    "txtr_tga" -> 12
    "bodypart" -> 13
    "snapshot" -> 15
    "jpeg" -> 19
    "animatn", "animation" -> 20
    "gesture" -> 21
    "simstate" -> 22
    "link" -> 24
    "link_f" -> 25
    "mesh" -> 49
    "settings" -> 56
    "material" -> 57
    else -> -1
}

internal fun ViewerSession.inventoryType(value: String): Int = when (value) {
    "texture" -> 0
    "sound" -> 1
    "callcard" -> 2
    "landmark" -> 3
    "object" -> 6
    "notecard" -> 7
    "category" -> 8
    "root" -> 9
    "script" -> 10
    "snapshot" -> 15
    "attach" -> 17
    "wearable" -> 18
    "animation" -> 19
    "gesture" -> 20
    "mesh" -> 22
    "settings" -> 25
    "material" -> 26
    else -> -1
}

private fun ViewerSession.defaultInventoryType(assetType: Int): Int = when (assetType) {
    0, 12 -> 0
    1, 17 -> 1
    2, 3, 6, 7 -> assetType
    4, 10, 11 -> 10
    5, 13 -> 18
    in 8..16 -> 8
    20 -> 19
    21 -> 20
    40 -> 23
    45 -> 24
    49 -> 22
    56 -> 25
    57 -> 26
    58 -> 27
    59 -> 28
    else -> -1
}

private fun ViewerSession.jsonElementToAny(element: JsonElement): Any? = when (element) {
    is JsonNull -> null

    is JsonPrimitive -> when {
        element.isString -> element.content
        element.booleanOrNull != null -> element.booleanOrNull
        element.longOrNull != null -> element.longOrNull
        element.doubleOrNull != null -> element.doubleOrNull
        else -> element.content
    }

    is JsonObject -> element.mapValues { (_, v) -> jsonElementToAny(v) }

    is JsonArray -> element.map { jsonElementToAny(it) }
}

internal fun ViewerSession.parseLlsdUuid(value: Any?): UUID? = when (value) {
    is UUID -> value

    is String -> value.trim().takeIf { it.isNotEmpty() }?.let { raw ->
        runCatching { UUID.fromString(raw) }.getOrNull()
    }

    else -> null
}

internal fun ViewerSession.firstPresentLlsdUuid(map: Map<String, Any?>, vararg keys: String): UUID? {
    for (key in keys) {
        val candidate = parseLlsdUuid(map[key])
        if (candidate != null) return candidate
    }
    return null
}

internal fun ViewerSession.firstNonNilLlsdUuid(map: Map<String, Any?>, vararg keys: String): UUID? {
    for (key in keys) {
        val candidate = parseLlsdUuid(map[key])?.takeUnless { it == Llsd.NIL_UUID }
        if (candidate != null) return candidate
    }
    return null
}

internal enum class DispositionSeverity {
    BENIGN,
    REPAIRED,
    DROPPED,
}

internal enum class RecordDisposition(
    val key: String,
    val severity: DispositionSeverity,
) {
    // Known-benign shapes handled quietly without data loss
    BENIGN_FOLDER_NIL_PLACEHOLDER("folder_nil_placeholder", DispositionSeverity.BENIGN),
    BENIGN_CATEGORY_NIL_PLACEHOLDER("category_nil_placeholder", DispositionSeverity.BENIGN),
    BENIGN_CATEGORY_SELF_ECHO("category_self_echo", DispositionSeverity.BENIGN),
    BENIGN_CATEGORY_ROOT_RECORD("category_root_record", DispositionSeverity.BENIGN),
    BENIGN_ITEM_NIL_PLACEHOLDER("item_nil_placeholder", DispositionSeverity.BENIGN),
    BENIGN_ITEM_OTHER_KNOWN_PARENT("item_other_known_parent", DispositionSeverity.BENIGN),

    // Real user records repaired and loaded into the inventory model
    REPAIRED_CATEGORY_NIL_PARENT("category_nil_parent_reparented", DispositionSeverity.REPAIRED),
    REPAIRED_CATEGORY_SELF_PARENT("category_self_parent_reparented", DispositionSeverity.REPAIRED),
    REPAIRED_CATEGORY_KNOWN_PARENT("category_known_parent_preserved", DispositionSeverity.REPAIRED),
    REPAIRED_CATEGORY_UNKNOWN_PARENT("category_unknown_parent_reparented", DispositionSeverity.REPAIRED),
    REPAIRED_ITEM_NIL_PARENT("item_nil_parent_reparented", DispositionSeverity.REPAIRED),

    // Malformed / unusable records dropped (potential data loss)
    DROPPED_FOLDER_NOT_MAP("folder_not_map", DispositionSeverity.DROPPED),
    DROPPED_FOLDER_MISSING_ID("folder_missing_id", DispositionSeverity.DROPPED),
    DROPPED_FOLDER_NIL_ID("folder_nil_id", DispositionSeverity.DROPPED),
    DROPPED_CATEGORY_NOT_MAP("category_not_map", DispositionSeverity.DROPPED),
    DROPPED_CATEGORY_MISSING_ID("category_missing_id", DispositionSeverity.DROPPED),
    DROPPED_CATEGORY_NIL_ID("category_nil_id", DispositionSeverity.DROPPED),
    DROPPED_ITEM_NOT_MAP("item_not_map", DispositionSeverity.DROPPED),
    DROPPED_ITEM_MISSING_ID("item_missing_id", DispositionSeverity.DROPPED),
    DROPPED_ITEM_NIL_ID("item_nil_id", DispositionSeverity.DROPPED),
    DROPPED_ITEM_PARENT_MISMATCH("item_parent_mismatch", DispositionSeverity.DROPPED),
}

internal fun ViewerSession.inventoryAssetId(item: Map<String, Any?>): UUID? {
    firstNonNilLlsdUuid(item, "linked_id", "asset_id")?.let { return it }
    return firstNonNilLlsdUuid(item, "shadow_id")
        ?.let {
            val key = UUID.fromString("3c115e51-04f4-523c-9fa6-98aff1034730")
            UUID(it.mostSignificantBits xor key.mostSignificantBits, it.leastSignificantBits xor key.leastSignificantBits)
        }
        ?.takeUnless { it == Llsd.NIL_UUID }
}

internal data class FetchedFolderMeta(
    val version: Int?,
    val descendents: Int?,
    val returnedCount: Int,
    val hasThumbnail: Boolean = false,
    val thumbnailId: UUID? = null,
)

internal fun ViewerSession.parseLlsdInventoryItem(
    im: Map<String, Any?>,
    requiredParentId: UUID? = null,
    fallbackItemId: UUID? = null,
): InventoryItem? {
    return run {
        val itemId = firstNonNilLlsdUuid(im, "item_id", "id")
            ?: fallbackItemId?.takeUnless { it == Llsd.NIL_UUID }
            ?: return null
        val itemParentId = parseLlsdUuid(im["parent_id"])?.takeUnless { it == Llsd.NIL_UUID }
            ?: requiredParentId
            ?: parseLlsdUuid(im["category_id"])?.takeUnless { it == Llsd.NIL_UUID }
            ?: _inventory.value.rootId
            ?: Messages.NULL_UUID
        if (requiredParentId != null && itemParentId != requiredParentId) {
            return null
        }
        val assetType = parseInventoryType(im["type"], ::inventoryAssetType)
        val inventoryType = parseInventoryType(im["inv_type"], ::inventoryType)
            .takeIf { it >= 0 } ?: defaultInventoryType(assetType)
        val perms = im["permissions"].asLlsdMap()
        val sale = im["sale_info"].asLlsdMap()
        val creatorId = parseLlsdUuid(perms?.get("creator_id")) ?: Messages.NULL_UUID
        val ownerId = parseLlsdUuid(perms?.get("owner_id"))
            ?: parseLlsdUuid(im["owner_id"])
            ?: if (requiredParentId != null && _inventory.value.isLibraryFolder(requiredParentId)) {
                _inventory.value.libraryOwnerId ?: agentId
            } else {
                agentId
            }
        val lastOwnerId = parseLlsdUuid(perms?.get("last_owner_id")) ?: Messages.NULL_UUID
        val groupId = parseLlsdUuid(perms?.get("group_id")) ?: Messages.NULL_UUID
        val groupOwned = (perms?.get("is_owner_group") as? Boolean) ?: false
        val baseMask = ((perms?.get("base_mask") as? Number)?.toLong() ?: 0x7FFFFFFFL) and 0xFFFFFFFFL
        val ownerMask = ((perms?.get("owner_mask") as? Number)?.toLong() ?: 0x7FFFFFFFL) and 0xFFFFFFFFL
        val groupMask = ((perms?.get("group_mask") as? Number)?.toLong() ?: 0L) and 0xFFFFFFFFL
        val everyoneMask = ((perms?.get("everyone_mask") as? Number)?.toLong() ?: 0L) and 0xFFFFFFFFL
        val nextOwnerMask = ((perms?.get("next_owner_mask") as? Number)?.toLong() ?: 0x7FFFFFFFL) and 0xFFFFFFFFL
        val saleType = parseSaleType(sale?.get("sale_type"))
        val salePrice = (sale?.get("sale_price") as? Number)?.toInt() ?: 0
        val creationDate = parseCreationDate(im["created_at"])
        val flags = (im["flags"] as? Number)?.toInt() ?: 0
        val assetId = inventoryAssetId(im)
        val parsedCrc = ((im["crc"] as? Number)?.toLong() ?: 0L) and 0xFFFFFFFFL
        val computedCrc = if (parsedCrc != 0L) {
            parsedCrc
        } else {
            InventoryItem.computeCrc32(
                itemId = itemId,
                parentId = itemParentId,
                creatorId = creatorId,
                ownerId = ownerId,
                lastOwnerId = lastOwnerId,
                groupId = groupId,
                baseMask = baseMask,
                ownerMask = ownerMask,
                everyoneMask = everyoneMask,
                groupMask = groupMask,
                nextOwnerMask = nextOwnerMask,
                assetId = assetId ?: Messages.NULL_UUID,
                assetType = assetType,
                invType = inventoryType,
                flags = flags,
                salePrice = salePrice,
                saleType = saleType,
                creationDate = creationDate,
            )
        }
        return InventoryItem(
            id = itemId,
            parentId = itemParentId,
            name = im["name"]?.toString() ?: "",
            assetType = assetType,
            invType = inventoryType,
            description = im["desc"]?.toString() ?: "",
            assetId = assetId,
            flags = flags,
            creatorId = creatorId,
            ownerId = ownerId,
            lastOwnerId = lastOwnerId,
            groupId = groupId,
            groupOwned = groupOwned,
            baseMask = baseMask,
            ownerMask = ownerMask,
            groupMask = groupMask,
            everyoneMask = everyoneMask,
            nextOwnerMask = nextOwnerMask,
            saleType = saleType,
            salePrice = salePrice,
            creationDate = creationDate,
            crc32 = computedCrc,
            thumbnailId = app.linkpoint.core.inventory.parseLlsdThumbnailId(im["thumbnail"]),
        )
    }
}

private fun ViewerSession.parseAisItemResponse(body: String, requestedItemId: UUID): InventoryItem? {
    return run {
        val trimmed = body.trimStart()
        if (trimmed.isEmpty()) return null
        val root: Map<String, Any?> = when {
            trimmed.startsWith("<") -> runCatching {
                Llsd.parseXml(trimmed.toByteArray(Charsets.UTF_8)).asLlsdMap()
            }.getOrNull() ?: return null

            trimmed.startsWith("{") -> runCatching {
                val parsed = Json.parseToJsonElement(trimmed)
                (parsed as? JsonObject)?.let { jsonElementToAny(it).asLlsdMap() }
            }.getOrNull() ?: return null

            else -> return null
        }
        val candidateMaps = ArrayList<Map<String, Any?>>()
        if ("item_id" in root || "asset_id" in root || "type" in root) {
            candidateMaps += root
        }
        root["items"].asLlsdList()?.forEach { it.asLlsdMap()?.let(candidateMaps::add) }
        val embedded = root["_embedded"].asLlsdMap()
        when (val embeddedItems = embedded?.get("items")) {
            is List<*> -> embeddedItems.forEach { it.asLlsdMap()?.let(candidateMaps::add) }

            is Map<*, *> -> {
                embeddedItems[requestedItemId.toString()].asLlsdMap()?.let(candidateMaps::add)
                embeddedItems.values.forEach { it.asLlsdMap()?.let(candidateMaps::add) }
            }
        }
        val parsedItems = candidateMaps.mapNotNull {
            parseLlsdInventoryItem(it, requiredParentId = null, fallbackItemId = requestedItemId)
        }
        return parsedItems.firstOrNull { it.id == requestedItemId } ?: parsedItems.firstOrNull()
    }
}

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
                val stagedFolders = HashMap<UUID, LinkedHashMap<UUID, InventoryItem>>()
                val foldersToSort = LinkedHashSet<UUID>()
                fun stageExistingFolder(folderId: UUID): LinkedHashMap<UUID, InventoryItem>? = stagedFolders[folderId] ?: st.items[folderId]?.let { existing ->
                    LinkedHashMap<UUID, InventoryItem>(existing.size).also { map ->
                        for (entry in existing) {
                            map[entry.id] = entry
                        }
                        stagedFolders[folderId] = map
                    }
                }

                fun stageFolder(folderId: UUID): LinkedHashMap<UUID, InventoryItem> = stagedFolders.getOrPut(folderId) {
                    val existing = st.items[folderId]
                    val map = LinkedHashMap<UUID, InventoryItem>((existing?.size ?: 0) + 1)
                    if (existing != null) {
                        for (entry in existing) {
                            map[entry.id] = entry
                        }
                    }
                    map
                }

                for (item in fetched) {
                    if (item.id == Messages.NULL_UUID) continue
                    val priorFolder = index[item.id]
                    if (priorFolder != null && priorFolder != item.parentId) {
                        val _ = stageExistingFolder(priorFolder)?.remove(item.id)
                    }
                    val destMap = stageFolder(item.parentId)
                    destMap[item.id] = item
                    foldersToSort += item.parentId
                    index[item.id] = item.parentId
                }
                if (stagedFolders.isEmpty()) {
                    return@updateInventoryState st
                }
                val updatedFolders = LinkedHashMap<UUID, List<InventoryItem>>(stagedFolders.size)
                val nameComparator = LocaleCollation.stringComparator()
                for ((folderId, stagedMap) in stagedFolders) {
                    val list = ArrayList(stagedMap.values)
                    if (folderId in foldersToSort) {
                        list.sortWith(compareBy(nameComparator) { it.name })
                    }
                    updatedFolders[folderId] = list
                }
                val nextItems = LinkedHashMap<UUID, List<InventoryItem>>(st.items).apply {
                    putAll(updatedFolders)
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

/** Summary of folders loaded and explicitly rejected in a `FetchInventoryDescendents2` batch fetch. */

private fun ViewerSession.parseSaleType(raw: Any?): Int = when (raw) {
    is Number -> raw.toInt()

    is String -> when (raw.trim().lowercase()) {
        "not", "none", "0" -> 0
        "orig", "original", "1" -> 1
        "copy", "2" -> 2
        "cntn", "contents", "3" -> 3
        else -> raw.trim().toIntOrNull() ?: 0
    }

    else -> 0
}

private fun ViewerSession.parseCreationDate(raw: Any?): Int = when (raw) {
    is Number -> raw.toInt()
    is Instant -> raw.epochSecond.toInt()
    is LlsdDate -> parseCreationDateString(raw.iso)
    is String -> parseCreationDateString(raw)
    else -> 0
}

private fun ViewerSession.parseCreationDateString(raw: String): Int {
    val trimmed = raw.trim()
    if (trimmed.isEmpty()) return 0
    val intValue = trimmed.toIntOrNull()
    if (intValue != null) return intValue
    val doubleValue = trimmed.toDoubleOrNull()
    if (doubleValue != null && doubleValue.isFinite()) return doubleValue.toLong().toInt()
    return runCatching { Instant.parse(trimmed).epochSecond.toInt() }.getOrDefault(0)
}
