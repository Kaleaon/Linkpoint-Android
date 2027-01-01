package app.linkpoint.core

import app.linkpoint.core.inventory.InventoryFetchException
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.llsd.asLlsdList
import app.linkpoint.core.llsd.asLlsdMap
import app.linkpoint.core.model.InventoryDeliveryEvent
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.net.HttpStatusException
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.LocaleCollation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import java.util.UUID

internal data class ParsedFolderBatch(
    val folderUpdates: List<InventoryFolder>,
    val newItems: Map<UUID, List<InventoryItem>>,
    val fetchedFolderVersions: Map<UUID, Int> = emptyMap(),
    val childCategoriesWithVersion: Set<UUID> = emptySet(),
    val childCategoriesWithThumbnail: Set<UUID> = emptySet(),
    val fetchedFolderMeta: Map<UUID, FetchedFolderMeta> = emptyMap(),
    val skippedRecords: Int = 0,
    val refreshedParents: Set<UUID> = newItems.keys,
    val preserveOmittedItemMetadata: Boolean = false,
)

private fun ViewerSession.preserveOmittedItemMetadata(
    incoming: InventoryItem,
    prior: InventoryItem?,
): InventoryItem {
    if (prior == null) return incoming
    val effectiveThumbnailId = incoming.thumbnailId ?: prior.thumbnailId
    val effectiveLastOwnerId = if (incoming.lastOwnerId != Messages.NULL_UUID) {
        incoming.lastOwnerId
    } else {
        prior.lastOwnerId
    }
    if (effectiveThumbnailId == incoming.thumbnailId && effectiveLastOwnerId == incoming.lastOwnerId) {
        return incoming
    }
    return incoming.copy(
        thumbnailId = effectiveThumbnailId,
        lastOwnerId = effectiveLastOwnerId,
    )
}

internal data class ApplyFolderBatchResult(
    val addedFolders: List<InventoryFolder>,
    val skeletonStructureChanged: Boolean,
    val evictedFolderCount: Int = 0,
    val preApplySkeletonVersion: Long = 0L,
    val postApplySkeletonVersion: Long = 0L,
)

internal suspend fun ViewerSession.fetchAndParseInventoryFolderBatch(
    cap: String,
    requestedIds: List<UUID>,
    throwOnSingleBadFolder: Boolean = false,
    isLibrary: Boolean = false,
    allowCapRefreshRetry: Boolean = true,
): Pair<ViewerSession.InventoryBatchFetchResult, ParsedFolderBatch?> {
    return run {
        val inv = _inventory.value
        val folderRequests = requestedIds.map { folderId ->
            mapOf(
                "folder_id" to folderId,
                "owner_id" to folderOwnerId(folderId, inv),
                "fetch_folders" to true,
                "fetch_items" to true,
                "sort_order" to 1,
            )
        }
        val request = Llsd.toXml(mapOf("folders" to folderRequests))
        val fallbackPersonalCap = if (isLibrary) {
            _capabilities.value["FetchInventoryDescendents2"]?.takeIf { it.isNotBlank() && it != cap }
        } else {
            null
        }
        val maxAttempts = inventoryHttpFetchMaxAttempts.coerceAtLeast(1)
        val baseDelayMs = inventoryHttpFetchRetryBaseDelayMs.coerceAtLeast(0L)
        var lastHttpResponse: HttpResponse? = null
        var lastIoError: java.io.IOException? = null
        var lastRetryable = true

        for (attempt in 1..maxAttempts) {
            lastHttpResponse = null
            lastIoError = null
            val responseAttempt = try {
                http.post(cap, request.toByteArray(), "application/llsd+xml", mapOf("Accept" to "application/llsd+xml"), 60_000)
            } catch (e: java.io.IOException) {
                lastIoError = e
                lastRetryable = if (e is HttpStatusException) !e.isPermanentClientError else true
                if (attempt < maxAttempts && lastRetryable) {
                    if (baseDelayMs > 0L) {
                        val backoffMs = (baseDelayMs * (1L shl (attempt - 1).coerceAtMost(3))).coerceAtMost(1_000L)
                        delay(backoffMs)
                    }
                    continue
                }
                break
            }
            lastHttpResponse = responseAttempt
            if (responseAttempt.ok) {
                break
            }
            lastRetryable = isRetryableInventoryHttpStatus(responseAttempt.status)
            if (attempt < maxAttempts && lastRetryable) {
                if (baseDelayMs > 0L) {
                    val backoffMs = (baseDelayMs * (1L shl (attempt - 1).coerceAtMost(3))).coerceAtMost(1_000L)
                    delay(backoffMs)
                }
                continue
            }
            break
        }

        val r = lastHttpResponse
        if (r == null || !r.ok) {
            if (fallbackPersonalCap != null) {
                return fetchAndParseInventoryFolderBatch(
                    cap = fallbackPersonalCap,
                    requestedIds = requestedIds,
                    throwOnSingleBadFolder = throwOnSingleBadFolder,
                    isLibrary = false,
                    allowCapRefreshRetry = allowCapRefreshRetry,
                )
            }
            if (allowCapRefreshRetry) {
                awaitCapabilitiesIfPending()
                val refreshedCap = folderFetchCap(isLibrary)
                if (refreshedCap != null && refreshedCap != cap) {
                    return fetchAndParseInventoryFolderBatch(
                        cap = refreshedCap,
                        requestedIds = requestedIds,
                        throwOnSingleBadFolder = throwOnSingleBadFolder,
                        isLibrary = isLibrary,
                        allowCapRefreshRetry = false,
                    )
                }
            }
            if (_gridCapabilityProfile.value.supportsUdpInventoryFolderFetch) {
                for (folderId in requestedIds) {
                    fetchInventoryFolderViaUdp(folderId)
                }
                return ViewerSession.InventoryBatchFetchResult(loadedIds = requestedIds.toSet()) to null
            }
            val capName = if (isLibrary) "FetchLibDescendents2" else "FetchInventoryDescendents2"
            if (lastIoError != null) {
                val statusCode = (lastIoError as? HttpStatusException)?.status
                val detail = lastIoError.message?.takeIf { it.isNotBlank() } ?: lastIoError::class.java.simpleName
                val message = if (statusCode != null) {
                    "$capName failed with HTTP $statusCode: $detail"
                } else {
                    "$capName network error: $detail"
                }
                throw InventoryFetchException(
                    message = message,
                    statusCode = statusCode,
                    retryable = lastRetryable,
                    cause = lastIoError,
                )
            }
            val statusCode = r?.status
            throw InventoryFetchException(
                message = if (statusCode != null) {
                    "$capName failed with HTTP $statusCode"
                } else {
                    "$capName failed"
                },
                statusCode = statusCode,
                retryable = lastRetryable,
            )
        }
        val response = try {
            Llsd.parseXml(r.body).asLlsdMap()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw java.io.IOException("Inventory service returned an invalid response.", e)
        } ?: throw java.io.IOException("Inventory service returned an invalid response.")
        val badFolderErrors = LinkedHashMap<UUID, String>()
        val badFoldersRaw = response["bad_folders"].asLlsdList().orEmpty()
        for (entry in badFoldersRaw) {
            val bm = entry.asLlsdMap()
            val badId = if (bm != null) parseLlsdUuid(bm["folder_id"]) else parseLlsdUuid(entry)
            if (badId != null) {
                badFolderErrors[badId] = bm?.get("error")?.toString()?.takeIf { it.isNotBlank() } ?: "bad folder"
            }
        }
        if (badFoldersRaw.isNotEmpty()) {
            errorRecoveryManager?.logTelemetry(
                "inventory",
                "INVENTORY_BAD_FOLDERS",
                "FetchInventoryDescendents2 reported ${badFoldersRaw.size} bad folder(s): ${badFolderErrors.entries.joinToString { "${it.key}=${it.value}" }}",
            )
        }
        val folderRecords = response["folders"].asLlsdList()
            ?: run {
                val badReason = requestedIds.firstNotNullOfOrNull { badFolderErrors[it] }
                if (badReason != null) {
                    throw java.io.IOException("Inventory service reported bad folder: $badReason")
                } else {
                    throw java.io.IOException("Inventory service returned no folder list.")
                }
            }
        val folderUpdates = ArrayList<InventoryFolder>()
        val folderVersions = HashMap<UUID, Int>()
        val childCategoriesWithVersion = HashSet<UUID>()
        val childCategoriesWithThumbnail = HashSet<UUID>()
        val newItems = HashMap<UUID, List<InventoryItem>>()
        val fetchedFolderMeta = HashMap<UUID, FetchedFolderMeta>()
        // One malformed record must not kill the whole fetch (2.0.36 fatal, fingerprint
        // 5f65089e…: a single item without an ID threw out of the folder load). Classify every
        // non-standard record as benign, repaired, or dropped so known-benign shapes (self-echo,
        // root records, empty nil placeholders) do not trigger false-alarm skips, real records
        // with nil/stale parents are repaired into the inventory model, and genuine drops emit
        // a privacy-safe breakdown by reason/record type.
        val dispositionCounts = java.util.EnumMap<RecordDisposition, Int>(RecordDisposition::class.java)
        fun recordDisposition(disposition: RecordDisposition) {
            dispositionCounts[disposition] = (dispositionCounts[disposition] ?: 0) + 1
        }
        val batchFolderIds = HashSet<UUID>(folderRecords.size)
        for (record in folderRecords) {
            val candidateId = record.asLlsdMap()?.let { firstNonNilLlsdUuid(it, "folder_id", "category_id", "id") }
            if (candidateId != null && candidateId !in badFolderErrors) {
                val _ = batchFolderIds.add(candidateId)
            }
        }
        val rootFolderIds = setOfNotNull(inv.rootId, inv.libraryRootId)
        for (record in folderRecords) {
            val fm = record.asLlsdMap()
            if (fm == null) {
                recordDisposition(RecordDisposition.DROPPED_FOLDER_NOT_MAP)
                continue
            }
            val fid = firstNonNilLlsdUuid(fm, "folder_id", "category_id", "id")
            if (fid == null) {
                val rawId = firstPresentLlsdUuid(fm, "folder_id", "category_id", "id")
                val hasChildRecords = fm["categories"].asLlsdList().orEmpty().isNotEmpty() ||
                    fm["items"].asLlsdList().orEmpty().isNotEmpty()
                when {
                    rawId == Llsd.NIL_UUID && !hasChildRecords ->
                        recordDisposition(RecordDisposition.BENIGN_FOLDER_NIL_PLACEHOLDER)

                    rawId == Llsd.NIL_UUID ->
                        recordDisposition(RecordDisposition.DROPPED_FOLDER_NIL_ID)

                    else ->
                        recordDisposition(RecordDisposition.DROPPED_FOLDER_MISSING_ID)
                }
                continue
            }
            if (fid in badFolderErrors) continue
            (fm["version"] as? Number)?.toInt()?.let { ver ->
                folderVersions[fid] = ver
            }
            val categories = fm["categories"].asLlsdList().orEmpty()
            val items = fm["items"].asLlsdList().orEmpty()
            var validCategoriesForFid = 0
            for (category in categories) {
                val cm = category.asLlsdMap()
                if (cm == null) {
                    recordDisposition(RecordDisposition.DROPPED_CATEGORY_NOT_MAP)
                    continue
                }
                val categoryId = firstNonNilLlsdUuid(cm, "category_id", "folder_id", "id")
                if (categoryId == null) {
                    val rawId = firstPresentLlsdUuid(cm, "category_id", "folder_id", "id")
                    val hasName = cm["name"]?.toString()?.isNotBlank() == true
                    when {
                        rawId == Llsd.NIL_UUID && !hasName ->
                            recordDisposition(RecordDisposition.BENIGN_CATEGORY_NIL_PLACEHOLDER)

                        rawId == Llsd.NIL_UUID ->
                            recordDisposition(RecordDisposition.DROPPED_CATEGORY_NIL_ID)

                        else ->
                            recordDisposition(RecordDisposition.DROPPED_CATEGORY_MISSING_ID)
                    }
                    continue
                }
                if (categoryId == fid) {
                    recordDisposition(RecordDisposition.BENIGN_CATEGORY_SELF_ECHO)
                    continue
                }
                val rawParentId = parseLlsdUuid(cm["parent_id"])
                if (categoryId in rootFolderIds && (rawParentId == null || rawParentId == Llsd.NIL_UUID)) {
                    recordDisposition(RecordDisposition.BENIGN_CATEGORY_ROOT_RECORD)
                    continue
                }
                val categoryParentId: UUID = when {
                    rawParentId == null -> fid

                    rawParentId == Llsd.NIL_UUID -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_NIL_PARENT)
                        fid
                    }

                    rawParentId == fid -> fid

                    rawParentId == categoryId -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_SELF_PARENT)
                        fid
                    }

                    rawParentId in inv.folders || rawParentId in batchFolderIds -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_KNOWN_PARENT)
                        rawParentId
                    }

                    else -> {
                        recordDisposition(RecordDisposition.REPAIRED_CATEGORY_UNKNOWN_PARENT)
                        fid
                    }
                }
                val typeValue = if ("type_default" in cm) cm["type_default"] else cm["preferred_type"]
                val childVersion = (cm["version"] as? Number)?.toInt()
                if (childVersion != null) {
                    childCategoriesWithVersion += categoryId
                }
                if ("thumbnail" in cm) {
                    childCategoriesWithThumbnail += categoryId
                }
                folderUpdates += InventoryFolder(
                    id = categoryId,
                    parentId = categoryParentId,
                    name = cm["name"]?.toString() ?: "",
                    typeDefault = parseInventoryType(typeValue, ::inventoryAssetType),
                    version = childVersion ?: 0,
                    descendents = (cm["descendents"] as? Number)?.toInt() ?: -1,
                    thumbnailId = app.linkpoint.core.inventory.parseLlsdThumbnailId(cm["thumbnail"]),
                )
                if (categoryParentId == fid) {
                    validCategoriesForFid++
                }
            }
            val parsedItems = items.mapNotNull { item ->
                val im = item.asLlsdMap()
                if (im == null) {
                    recordDisposition(RecordDisposition.DROPPED_ITEM_NOT_MAP)
                    return@mapNotNull null
                }
                val itemId = firstNonNilLlsdUuid(im, "item_id", "id")
                if (itemId == null) {
                    val rawId = firstPresentLlsdUuid(im, "item_id", "id")
                    val hasName = im["name"]?.toString()?.isNotBlank() == true
                    val hasAsset = inventoryAssetId(im) != null
                    when {
                        rawId == Llsd.NIL_UUID && !hasName && !hasAsset ->
                            recordDisposition(RecordDisposition.BENIGN_ITEM_NIL_PLACEHOLDER)

                        rawId == Llsd.NIL_UUID ->
                            recordDisposition(RecordDisposition.DROPPED_ITEM_NIL_ID)

                        else ->
                            recordDisposition(RecordDisposition.DROPPED_ITEM_MISSING_ID)
                    }
                    return@mapNotNull null
                }
                val rawParentId = parseLlsdUuid(im["parent_id"])
                val parsed = parseLlsdInventoryItem(im, requiredParentId = fid)
                if (parsed == null) {
                    if (rawParentId != null && (rawParentId in inv.folders || rawParentId in batchFolderIds)) {
                        recordDisposition(RecordDisposition.BENIGN_ITEM_OTHER_KNOWN_PARENT)
                    } else {
                        recordDisposition(RecordDisposition.DROPPED_ITEM_PARENT_MISMATCH)
                    }
                    return@mapNotNull null
                }
                if (rawParentId == Llsd.NIL_UUID) {
                    recordDisposition(RecordDisposition.REPAIRED_ITEM_NIL_PARENT)
                }
                parsed
            }.sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
            newItems[fid] = parsedItems
            fetchedFolderMeta[fid] = FetchedFolderMeta(
                version = (fm["version"] as? Number)?.toInt(),
                descendents = (fm["descendents"] as? Number)?.toInt(),
                returnedCount = validCategoriesForFid + parsedItems.size,
                hasThumbnail = "thumbnail" in fm,
                thumbnailId = app.linkpoint.core.inventory.parseLlsdThumbnailId(fm["thumbnail"]),
            )
        }
        val droppedTotal = dispositionCounts.entries
            .filter { it.key.severity == DispositionSeverity.DROPPED }
            .sumOf { it.value }
        val repairedTotal = dispositionCounts.entries
            .filter { it.key.severity == DispositionSeverity.REPAIRED }
            .sumOf { it.value }
        val benignTotal = dispositionCounts.entries
            .filter { it.key.severity == DispositionSeverity.BENIGN }
            .sumOf { it.value }
        fun formatBreakdown(severity: DispositionSeverity): String = dispositionCounts.entries
            .filter { it.key.severity == severity && it.value > 0 }
            .sortedBy { it.key.ordinal }
            .joinToString(", ") { "${it.key.key}=${it.value}" }
        fun buildDispositionDetails(): Map<String, Any?> = buildMap {
            put("dropped_total", droppedTotal)
            put("repaired_total", repairedTotal)
            put("benign_total", benignTotal)
            for ((disposition, count) in dispositionCounts.entries.sortedBy { it.key.ordinal }) {
                if (count > 0) {
                    put("${disposition.severity.name.lowercase()}.${disposition.key}", count)
                }
            }
        }
        if (droppedTotal > 0) {
            val parts = buildList {
                add("dropped: ${formatBreakdown(DispositionSeverity.DROPPED)}")
                if (repairedTotal > 0) add("repaired: $repairedTotal (${formatBreakdown(DispositionSeverity.REPAIRED)})")
                if (benignTotal > 0) add("benign: $benignTotal (${formatBreakdown(DispositionSeverity.BENIGN)})")
            }
            errorRecoveryManager?.logTelemetry(
                "inventory",
                "INVENTORY_RECORD_SKIPPED",
                "Skipped $droppedTotal malformed inventory record(s) [${parts.joinToString("; ")}]",
                details = buildDispositionDetails(),
            )
        } else if (repairedTotal > 0) {
            val parts = buildList {
                add("repaired: ${formatBreakdown(DispositionSeverity.REPAIRED)}")
                if (benignTotal > 0) add("benign: $benignTotal (${formatBreakdown(DispositionSeverity.BENIGN)})")
            }
            errorRecoveryManager?.logTelemetry(
                "inventory",
                "INVENTORY_RECORD_REPAIRED",
                "Repaired $repairedTotal inventory record(s) [${parts.joinToString("; ")}]",
                details = buildDispositionDetails(),
            )
        }
        val skippedRecords = droppedTotal
        val returnedIds = newItems.keys.toSet()
        val badFolderIds = badFolderErrors.keys.toSet()
        if (requestedIds.none { it in returnedIds }) {
            if (throwOnSingleBadFolder && requestedIds.size == 1) {
                val badReason = badFolderErrors[requestedIds[0]]
                if (badReason != null) {
                    throw java.io.IOException("Inventory service reported bad folder: $badReason")
                }
            }
            return ViewerSession.InventoryBatchFetchResult(loadedIds = emptySet(), badFolderIds = badFolderIds) to null
        }
        val parsedBatch = ParsedFolderBatch(
            folderUpdates = folderUpdates,
            newItems = newItems,
            fetchedFolderVersions = folderVersions,
            childCategoriesWithVersion = childCategoriesWithVersion,
            childCategoriesWithThumbnail = childCategoriesWithThumbnail,
            fetchedFolderMeta = fetchedFolderMeta,
            skippedRecords = skippedRecords,
            refreshedParents = returnedIds,
        )
        return ViewerSession.InventoryBatchFetchResult(loadedIds = returnedIds, badFolderIds = badFolderIds) to parsedBatch
    }
}

internal suspend fun ViewerSession.fetchInventoryFolderViaUdp(folderId: UUID) {
    val activeCircuit = circuit ?: throw java.io.IOException("Not connected to simulator")
    val pending = PendingUdpFolderFetch()
    val existing = inventoryState.pendingUdpFolderFetches.putIfAbsent(folderId, pending)
    val activeFetch = existing ?: pending
    try {
        if (existing == null) {
            activeCircuit.send(
                Messages.fetchInventoryDescendents(
                    agentId = agentId,
                    sessionId = sessionId,
                    folderId = folderId,
                    ownerId = folderOwnerId(folderId),
                    sortOrder = 1,
                    fetchFolders = true,
                    fetchItems = true,
                ),
            )
        }
        val udpResult = withTimeoutOrNull(udpFolderFetchTimeoutMs) { activeFetch.deferred.await() }
            ?: throw java.io.IOException("Timed out waiting for UDP InventoryDescendents for folder $folderId")
        val validFolders = udpResult.folders.filter { it.parentId == folderId }
        val validItems = udpResult.items
            .filter { it.parentId == folderId }
            .sortedWith(compareBy(LocaleCollation.stringComparator()) { it.name })
        val fetchedVersions = udpResult.version?.let { mapOf(folderId to it) } ?: emptyMap()
        val fetchedMeta = mapOf(
            folderId to FetchedFolderMeta(
                version = udpResult.version,
                descendents = udpResult.descendents,
                returnedCount = validFolders.size + validItems.size,
            ),
        )
        applyFetchedInventoryFolders(
            folderUpdates = validFolders,
            newItems = mapOf(folderId to validItems),
            fetchedFolderVersions = fetchedVersions,
            fetchedFolderMeta = fetchedMeta,
            refreshedParents = setOf(folderId),
            preserveOmittedItemMetadata = true,
        )
    } finally {
        if (existing == null) {
            inventoryState.pendingUdpFolderFetches.remove(folderId, pending)
        }
    }
}

internal fun ViewerSession.applyFetchedInventoryBatchForTest(
    folderUpdates: List<InventoryFolder>,
    newItems: Map<UUID, List<InventoryItem>>,
    refreshedParents: Set<UUID> = newItems.keys,
    preserveOmittedItemMetadata: Boolean = false,
) {
    applyFetchedInventoryFolders(
        folderUpdates = folderUpdates,
        newItems = newItems,
        refreshedParents = refreshedParents,
        preserveOmittedItemMetadata = preserveOmittedItemMetadata,
    )
}

private fun ViewerSession.applyFetchedInventoryFolders(
    folderUpdates: List<InventoryFolder>,
    newItems: Map<UUID, List<InventoryItem>>,
    fetchedFolderVersions: Map<UUID, Int> = emptyMap(),
    childCategoriesWithVersion: Set<UUID> = emptySet(),
    fetchedFolderMeta: Map<UUID, FetchedFolderMeta> = emptyMap(),
    skippedRecords: Int = 0,
    refreshedParents: Set<UUID> = newItems.keys,
    preserveOmittedItemMetadata: Boolean = false,
) {
    val ignored = applyFetchedInventoryFolderBatches(
        listOf(
            ParsedFolderBatch(
                folderUpdates = folderUpdates,
                newItems = newItems,
                fetchedFolderVersions = fetchedFolderVersions,
                childCategoriesWithVersion = childCategoriesWithVersion,
                fetchedFolderMeta = fetchedFolderMeta,
                skippedRecords = skippedRecords,
                refreshedParents = refreshedParents,
                preserveOmittedItemMetadata = preserveOmittedItemMetadata,
            ),
        ),
    )
    if (ignored.skeletonStructureChanged) {
        // Skeleton version already updated under inventoryLock.
    }
}

internal fun ViewerSession.applyFetchedInventoryFolderBatches(
    batches: List<ParsedFolderBatch>,
): ApplyFolderBatchResult {
    return run {
        if (batches.isEmpty()) {
            val currentVersion = folderSkeletonVersion
            return ApplyFolderBatchResult(
                addedFolders = emptyList(),
                skeletonStructureChanged = false,
                preApplySkeletonVersion = currentVersion,
                postApplySkeletonVersion = currentVersion,
            )
        }
        val addedFolders = ArrayList<InventoryFolder>()
        var skeletonStructureChanged = false
        var evictedFolderCount = 0
        var preApplySkeletonVersion = 0L
        var postApplySkeletonVersion = 0L
        val allRefreshedParents = LinkedHashSet<UUID>()
        val allFetchedFolderVersions = HashMap<UUID, Int>()
        val allFolderUpdateIds = ArrayList<UUID>()
        val allNewItemIds = ArrayList<UUID>()

        updateInventoryState(folderIndexMaintained = true) { st, index ->
            preApplySkeletonVersion = folderSkeletonVersion
            ensureFolderChildrenIndexLocked(st.folders)

            val mergedFolders = LinkedHashMap<UUID, InventoryFolder>()
            val returnedChildren = HashMap<UUID, HashSet<UUID>>()
            val combinedNewItems = LinkedHashMap<UUID, List<InventoryItem>>()
            val combinedMeta = HashMap<UUID, FetchedFolderMeta>()
            val removedFolders = LinkedHashSet<UUID>()

            for (batch in batches) {
                allRefreshedParents.addAll(batch.refreshedParents)
                allFetchedFolderVersions.putAll(batch.fetchedFolderVersions)
                combinedMeta.putAll(batch.fetchedFolderMeta)
                for ((fid, list) in batch.newItems) {
                    combinedNewItems[fid] = if (!batch.preserveOmittedItemMetadata || list.isEmpty()) {
                        list
                    } else {
                        val priorList = combinedNewItems[fid] ?: st.items[fid]
                        val priorById = if (priorList.isNullOrEmpty()) {
                            emptyMap()
                        } else {
                            HashMap<UUID, InventoryItem>(priorList.size).also { map ->
                                for (priorItem in priorList) {
                                    map[priorItem.id] = priorItem
                                }
                            }
                        }
                        list.map { incoming ->
                            val priorItem = priorById[incoming.id] ?: index[incoming.id]
                                ?.takeIf { it != fid }
                                ?.let { prevFid ->
                                    (combinedNewItems[prevFid] ?: st.items[prevFid])?.firstOrNull { it.id == incoming.id }
                                }
                            val merged = preserveOmittedItemMetadata(incoming, priorItem)
                            if (merged.crc32 != 0L || merged === incoming) {
                                merged
                            } else {
                                merged.copy(crc32 = merged.computeCrc32())
                            }
                        }
                    }
                }
                for (fetched in batch.folderUpdates) {
                    val prior = mergedFolders[fetched.id] ?: st.folders[fetched.id]
                    val effectiveType = if (fetched.typeDefault != -1) fetched.typeDefault else (prior?.typeDefault ?: -1)
                    val effectiveVersion = if (fetched.id in batch.childCategoriesWithVersion) fetched.version else (prior?.version ?: fetched.version)
                    val effectiveDescendents = if (fetched.descendents >= 0) fetched.descendents else (prior?.descendents ?: -1)
                    val effectiveThumbnailId = if (fetched.id in batch.childCategoriesWithThumbnail) {
                        fetched.thumbnailId
                    } else {
                        fetched.thumbnailId ?: prior?.thumbnailId
                    }
                    mergedFolders[fetched.id] = fetched.copy(
                        typeDefault = effectiveType,
                        version = effectiveVersion,
                        descendents = effectiveDescendents,
                        thumbnailId = effectiveThumbnailId,
                    )
                    allFolderUpdateIds.add(fetched.id)
                }
            }

            // Apply parent-child updates from the final post-merge mergedFolders map before
            // pruning missing children so reparented folders are already detached from their
            // old parents and each folder maps to one authoritative post-merge parent.
            var skeletonChanged = false
            for ((fid, updatedFolder) in mergedFolders) {
                val prior = st.folders[fid]
                val oldParent = folderParentIndex[fid]
                val newParent = updatedFolder.parentId?.takeIf { it != fid }
                if (newParent != null) {
                    val _ = returnedChildren.getOrPut(newParent) { HashSet() }.add(fid)
                }
                if (oldParent != newParent) {
                    if (oldParent != null) {
                        val _ = folderChildrenIndex[oldParent]?.remove(fid)
                    }
                    if (newParent != null) {
                        folderParentIndex[fid] = newParent
                        val _ = folderChildrenIndex.getOrPut(newParent) { LinkedHashSet() }.add(fid)
                    } else {
                        val _ = folderParentIndex.remove(fid)
                    }
                }
                if (prior == null) {
                    val _ = addedFolders.add(updatedFolder)
                    skeletonChanged = true
                } else if (
                    prior.parentId != updatedFolder.parentId ||
                    prior.name != updatedFolder.name ||
                    prior.typeDefault != updatedFolder.typeDefault
                ) {
                    skeletonChanged = true
                    skeletonStructureChanged = true
                }
            }

            // Resolve removed direct children and their subtrees using the updated session-owned
            // folderChildrenIndex instead of triggering InventoryState.childrenByParent rebuilds.
            for (batch in batches) {
                if (batch.skippedRecords > 0) continue
                for (parentId in batch.refreshedParents) {
                    val meta = batch.fetchedFolderMeta[parentId]
                    val expected = meta?.descendents
                    if (expected != null && expected >= 0 && meta.returnedCount < expected) continue
                    val existingChildren = folderChildrenIndex[parentId] ?: continue
                    val returnedSet = returnedChildren[parentId]
                    for (childId in existingChildren) {
                        if (childId in allRefreshedParents) continue
                        if (returnedSet == null || childId !in returnedSet) {
                            collectSubtreeFolderIdsLocked(childId, removedFolders, allRefreshedParents)
                        }
                    }
                }
            }

            for (fid in removedFolders) {
                st.items[fid]?.forEach { item ->
                    if (index[item.id] == fid) {
                        val _ = index.remove(item.id)
                    }
                }
                val _ = folderAccessOrder.remove(fid)
                val oldParent = folderParentIndex.remove(fid)
                if (oldParent != null) {
                    val _ = folderChildrenIndex[oldParent]?.remove(fid)
                }
                val _ = folderChildrenIndex.remove(fid)
            }
            for (fid in combinedNewItems.keys) {
                st.items[fid]?.forEach { item ->
                    if (index[item.id] == fid) {
                        val _ = index.remove(item.id)
                    }
                }
            }
            val staleItemIdsByPriorFolder = HashMap<UUID, HashSet<UUID>>()
            for ((fid, list) in combinedNewItems) {
                for (item in list) {
                    if (item.id == Messages.NULL_UUID) continue
                    val priorFolder = index[item.id]
                    if (priorFolder != null && priorFolder != fid && priorFolder !in removedFolders) {
                        val _ = staleItemIdsByPriorFolder.getOrPut(priorFolder) { HashSet() }.add(item.id)
                    }
                    index[item.id] = fid
                    val _ = allNewItemIds.add(item.id)
                    val _ = confirmedMissingInventoryItemIds.remove(item.id)
                }
            }
            val strippedPriorFolders = if (staleItemIdsByPriorFolder.isEmpty()) {
                emptyMap()
            } else {
                LinkedHashMap<UUID, List<InventoryItem>>(staleItemIdsByPriorFolder.size).apply {
                    for ((priorFolder, staleIds) in staleItemIdsByPriorFolder) {
                        val sourceList = combinedNewItems[priorFolder] ?: st.items[priorFolder] ?: continue
                        val filtered = sourceList.filterNot { it.id in staleIds }
                        if (filtered.size != sourceList.size) {
                            this[priorFolder] = filtered
                        }
                    }
                }
            }
            val updatedFolders: Map<UUID, List<InventoryItem>> = if (strippedPriorFolders.isEmpty()) {
                combinedNewItems
            } else {
                LinkedHashMap<UUID, List<InventoryItem>>(combinedNewItems.size + strippedPriorFolders.size).apply {
                    putAll(combinedNewItems)
                    putAll(strippedPriorFolders)
                }
            }

            if (removedFolders.isNotEmpty()) {
                skeletonChanged = true
                skeletonStructureChanged = true
            }
            if (skeletonChanged) {
                folderSkeletonVersion++
            }
            postApplySkeletonVersion = folderSkeletonVersion

            val needsFolderCopy = removedFolders.isNotEmpty() ||
                mergedFolders.isNotEmpty() ||
                combinedMeta.any { (fid, meta) ->
                    val existing = st.folders[fid] ?: return@any false
                    val nextVer = meta.version ?: allFetchedFolderVersions[fid] ?: existing.version
                    val nextDesc = meta.descendents ?: existing.descendents
                    val nextThumb = if (meta.hasThumbnail) meta.thumbnailId else existing.thumbnailId
                    nextVer != existing.version || nextDesc != existing.descendents || nextThumb != existing.thumbnailId
                } ||
                allFetchedFolderVersions.any { (fid, ver) ->
                    fid !in combinedMeta && st.folders[fid]?.let { it.version != ver } == true
                }

            val nextFolders = if (!needsFolderCopy) {
                st.folders
            } else {
                LinkedHashMap<UUID, InventoryFolder>(st.folders.size + mergedFolders.size).apply {
                    putAll(st.folders)
                    for (fid in removedFolders) remove(fid)
                    putAll(mergedFolders)
                    // Persist version and descendents metadata reported on the fetched parent folder record(s).
                    for ((fid, meta) in combinedMeta) {
                        val existing = this[fid] ?: continue
                        val nextVer = meta.version ?: allFetchedFolderVersions[fid] ?: existing.version
                        val nextDesc = meta.descendents ?: existing.descendents
                        val nextThumb = if (meta.hasThumbnail) meta.thumbnailId else existing.thumbnailId
                        if (nextVer != existing.version || nextDesc != existing.descendents || nextThumb != existing.thumbnailId) {
                            this[fid] = existing.copy(
                                version = nextVer,
                                descendents = nextDesc,
                                thumbnailId = nextThumb,
                            )
                        }
                    }
                    for ((fid, ver) in allFetchedFolderVersions) {
                        if (fid in combinedMeta) continue
                        this[fid]?.let { existing ->
                            if (existing.version != ver) {
                                this[fid] = existing.copy(version = ver)
                            }
                        }
                    }
                }
            }

            val nextItems = if (removedFolders.isEmpty() && updatedFolders.isEmpty()) {
                st.items
            } else {
                LinkedHashMap<UUID, List<InventoryItem>>(st.items.size + updatedFolders.size).apply {
                    putAll(st.items)
                    for (fid in removedFolders) remove(fid)
                    putAll(updatedFolders)
                }
            }

            val nextLoaded = if (removedFolders.isEmpty() && allRefreshedParents.all { it in st.loaded }) {
                st.loaded
            } else {
                LinkedHashSet<UUID>(st.loaded.size + allRefreshedParents.size).apply {
                    addAll(st.loaded)
                    removeAll(removedFolders)
                    addAll(allRefreshedParents)
                }
            }

            for (fid in allRefreshedParents) {
                touchFolderAccessLocked(fid)
            }
            for (fid in combinedNewItems.keys) {
                touchFolderAccessLocked(fid)
            }

            val updatedState = st.copyWithFolderItemsDelta(
                folders = nextFolders,
                items = nextItems,
                loaded = nextLoaded,
                removedFolderIds = removedFolders,
                updatedFolders = updatedFolders,
                removedTreeFolderIds = removedFolders,
                updatedTreeFolderIds = mergedFolders.keys,
                addedLoadedIds = allRefreshedParents,
            )
            // Clear pending no-copy rez guards before publishing the refreshed folder state
            // so observers reacting to the reloaded folder can retry immediately without racing.
            clearPendingNoCopyRezzesForFolders(allRefreshedParents)
            if (index.size > inventoryMaxLoadedItems || nextLoaded.size > inventoryMaxLoadedFolders) {
                val (evictedState, evicted) = evictColdFoldersLocked(
                    st = updatedState,
                    index = index,
                    targetMaxItems = inventoryMaxLoadedItems,
                    targetMaxFolders = inventoryMaxLoadedFolders,
                    extraProtectedIds = allRefreshedParents,
                )
                evictedFolderCount = evicted
                evictedState
            } else {
                updatedState
            }
        }
        val cofId = currentOutfitFolderId()
        if (cofId != null && cofId in allFetchedFolderVersions) {
            appearanceBakeCoordinator.markCofVersionFresh()
        }
        if (cofId != null && (cofId in allFetchedFolderVersions || cofId in allRefreshedParents)) {
            reconcileWornWearablesWithCof()
            flushDeferredCofRemovals()
        }
        recordKnownInventoryIds(
            buildList(allRefreshedParents.size + allFetchedFolderVersions.size + allFolderUpdateIds.size + allNewItemIds.size) {
                addAll(allRefreshedParents)
                addAll(allFetchedFolderVersions.keys)
                addAll(allFolderUpdateIds)
                addAll(allNewItemIds)
            },
        )
        if (allFolderUpdateIds.isNotEmpty() || allNewItemIds.isNotEmpty()) {
            trashPendingDeclinedOffers(
                candidateIds = buildList(allFolderUpdateIds.size + allNewItemIds.size) {
                    addAll(allFolderUpdateIds)
                    addAll(allNewItemIds)
                },
                fromFetchedInventory = true,
            )
        }
        return ApplyFolderBatchResult(
            addedFolders = addedFolders,
            skeletonStructureChanged = skeletonStructureChanged,
            evictedFolderCount = evictedFolderCount,
            preApplySkeletonVersion = preApplySkeletonVersion,
            postApplySkeletonVersion = postApplySkeletonVersion,
        )
    }
}

/**
 * Merge live simulator inventory updates (`UpdateCreateInventoryItem` Low 267 and
 * `BulkUpdateInventory` Low 281) into [_inventory] and broadcast an [InventoryDeliveryEvent].
 */
internal fun ViewerSession.mergeLiveInventoryUpdate(
    folders: List<InventoryFolder>,
    items: List<InventoryItem>,
    replaceItemIds: Set<UUID> = emptySet(),
) {
    if (folders.isEmpty() && items.isEmpty()) return
    val touchedFolders = LinkedHashSet<UUID>()
    updateInventoryState { st, index ->
        val nextFolders = if (folders.isNotEmpty()) {
            LinkedHashMap(st.folders).also { map ->
                for (folder in folders) {
                    if (folder.id == Messages.NULL_UUID) continue
                    val prior = map[folder.id]
                    val effectiveType = if (folder.typeDefault != -1) folder.typeDefault else (prior?.typeDefault ?: -1)
                    val effectiveParent = folder.parentId ?: prior?.parentId
                    map[folder.id] = folder.copy(
                        parentId = effectiveParent,
                        name = folder.name.ifBlank { prior?.name ?: "" },
                        typeDefault = effectiveType,
                        version = if (folder.version != 0) folder.version else (prior?.version ?: 0),
                        descendents = if (folder.descendents >= 0) folder.descendents else (prior?.descendents ?: -1),
                        thumbnailId = folder.thumbnailId ?: prior?.thumbnailId,
                    )
                    touchedFolders += folder.id
                    effectiveParent?.let { touchedFolders += it }
                }
            }
        } else {
            st.folders
        }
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

        if (replaceItemIds.isNotEmpty()) {
            for (replaceId in replaceItemIds) {
                val priorFolder = index.remove(replaceId) ?: continue
                val prevMap = stageExistingFolder(priorFolder)
                if (prevMap != null && prevMap.remove(replaceId) != null) {
                    touchedFolders += priorFolder
                }
            }
        }
        for (raw in items) {
            if (raw.id == Messages.NULL_UUID || raw.parentId == Messages.NULL_UUID) continue
            // Remove from any previous folder if the item was moved, resolved in O(1) via itemParentIndex.
            val priorFolder = index[raw.id]
            var priorItem: InventoryItem? = null
            if (priorFolder != null && priorFolder != raw.parentId) {
                priorItem = stageExistingFolder(priorFolder)?.remove(raw.id)
            }
            val destMap = stageFolder(raw.parentId)
            if (priorItem == null) {
                priorItem = destMap[raw.id]
            }
            val mergedMetadata = preserveOmittedItemMetadata(raw, priorItem)
            val item = if (mergedMetadata.crc32 != 0L) {
                mergedMetadata
            } else {
                mergedMetadata.copy(crc32 = mergedMetadata.computeCrc32())
            }
            destMap[item.id] = item
            index[item.id] = item.parentId
            val _ = confirmedMissingInventoryItemIds.remove(item.id)
            foldersToSort += item.parentId
            touchedFolders += item.parentId
        }
        val updatedFolders = if (stagedFolders.isNotEmpty()) {
            val nameComparator = LocaleCollation.stringComparator()
            LinkedHashMap<UUID, List<InventoryItem>>(stagedFolders.size).also { out ->
                for ((folderId, stagedMap) in stagedFolders) {
                    val list = ArrayList(stagedMap.values)
                    if (folderId in foldersToSort) {
                        list.sortWith(compareBy(nameComparator) { it.name })
                    }
                    out[folderId] = list
                }
            }
        } else {
            emptyMap()
        }
        val nextItems = if (updatedFolders.isNotEmpty()) {
            LinkedHashMap<UUID, List<InventoryItem>>(st.items).apply {
                putAll(updatedFolders)
            }
        } else {
            st.items
        }
        st.copyWithFolderItemsDelta(
            folders = nextFolders,
            items = nextItems,
            updatedFolders = updatedFolders,
        )
    }
    _inventoryDeliveries.tryEmit(
        InventoryDeliveryEvent(
            folderIds = touchedFolders,
            folders = folders,
            items = items,
        ),
    )
}
