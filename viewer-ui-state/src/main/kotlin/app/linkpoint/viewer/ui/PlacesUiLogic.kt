package app.linkpoint.viewer.ui

import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.InventoryState
import app.linkpoint.core.model.LandmarkFolderNode
import app.linkpoint.core.model.LandmarkFolderTree
import app.linkpoint.core.model.MaturityRating
import app.linkpoint.core.model.PlacesInventorySnapshot
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.net.MapBlockInfo
import app.linkpoint.core.net.Messages
import app.linkpoint.core.tools.LandmarkAssetData
import app.linkpoint.core.tools.LandmarkAssetParser
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.ResolvedLandmark
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import kotlinx.coroutines.CancellationException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

enum class WebSearchCategory(val secondLifeCollection: String) {
    ALL("all"),
    PLACES("places"),
    EVENTS("events"),
    GROUPS("groups"),
    PEOPLE("people"),
    LAND("land"),
    CLASSIFIEDS("classifieds"),
}

object PlacesUiLogic {
    private const val SECOND_LIFE_SEARCH_HOST = "search.secondlife.com"

    fun destinationsUrlForGrid(grid: Grid): String = selectHttpsSplashUrl(grid.destinationsUrl)

    fun searchUrlForGrid(grid: Grid): String = selectHttpsSplashUrl(grid.searchUrl)

    fun buildWebSearchUrl(
        baseUrl: String,
        query: String = "",
        category: WebSearchCategory = WebSearchCategory.ALL,
        includeGeneral: Boolean = true,
        includeModerate: Boolean = true,
        includeAdult: Boolean = false,
        accountMaturity: MaturityRating? = null,
    ): String {
        val sanitizedBase = selectHttpsSplashUrl(baseUrl)
        if (sanitizedBase.isEmpty()) return ""

        val moderateAllowed = accountMaturity?.allows(MaturityRating.MODERATE) ?: true
        val adultAllowed = accountMaturity?.allows(MaturityRating.ADULT) ?: true
        val effModerate = includeModerate && moderateAllowed
        val effAdult = includeAdult && adultAllowed
        val effGeneral = if (!includeGeneral && !effModerate && !effAdult) true else includeGeneral
        val maturityParam = buildString {
            if (effGeneral) append('g')
            if (effModerate) append('m')
            if (effAdult) append('a')
        }

        val trimmedQuery = query.trim()
        val encodedQuery = if (trimmedQuery.isNotEmpty()) {
            URLEncoder.encode(trimmedQuery, StandardCharsets.UTF_8.name())
        } else {
            ""
        }

        val built = when {
            sanitizedBase.contains("[QUERY]") ||
                sanitizedBase.contains("[COLLECTION]") ||
                sanitizedBase.contains("[MATURITY]") -> {
                sanitizedBase
                    .replace("[QUERY]", encodedQuery)
                    .replace("[COLLECTION]", category.secondLifeCollection)
                    .replace("[MATURITY]", maturityParam)
            }

            isSecondLifeSearchHost(sanitizedBase) -> {
                val params = buildList {
                    if (encodedQuery.isNotEmpty()) {
                        add("query_term=$encodedQuery")
                    }
                    add("collection_chosen=${category.secondLifeCollection}")
                    add("maturity=$maturityParam")
                }
                appendQueryParams(sanitizedBase, params)
            }

            trimmedQuery.isNotEmpty() -> appendQueryParams(sanitizedBase, listOf("q=$encodedQuery"))

            else -> sanitizedBase
        }

        return selectHttpsSplashUrl(built)
    }

    private fun isSecondLifeSearchHost(url: String): Boolean {
        val host = runCatching { URI(url).host }.getOrNull() ?: return false
        return host.equals(SECOND_LIFE_SEARCH_HOST, ignoreCase = true)
    }

    private fun appendQueryParams(baseUrl: String, params: List<String>): String {
        if (params.isEmpty()) return baseUrl
        val hashIndex = baseUrl.indexOf('#')
        val beforeFragment = if (hashIndex >= 0) baseUrl.substring(0, hashIndex) else baseUrl
        val fragment = if (hashIndex >= 0) baseUrl.substring(hashIndex) else ""
        val separator = when {
            !beforeFragment.contains('?') -> "?"
            beforeFragment.endsWith("?") || beforeFragment.endsWith("&") -> ""
            else -> "&"
        }
        return beforeFragment + separator + params.joinToString("&") + fragment
    }

    fun destinationsUrlForSubView(
        baseUrl: String,
        subViewId: String,
    ): String {
        val trimmed = baseUrl.trim()
        if (trimmed.isEmpty()) return ""
        if (subViewId != "categories") return trimmed
        val normalized = trimmed.trimEnd('/')
        return if (normalized.equals("https://secondlife.com/destinations", ignoreCase = true)) {
            "$normalized/categories"
        } else {
            trimmed
        }
    }

    fun availableTabs(
        @Suppress("UNUSED_PARAMETER") destinationsUrl: String = "",
    ): List<PlacesTab> = listOf(PlacesTab.FAVORITES, PlacesTab.LANDMARKS, PlacesTab.HISTORY, PlacesTab.DESTINATIONS)

    fun resolveSelectedTab(
        current: PlacesTab,
        @Suppress("UNUSED_PARAMETER") destinationsUrl: String = "",
    ): PlacesTab = current

    fun parseQuickTeleportInput(raw: String): QuickTeleportTarget? {
        val parsed = SlurlParser.parse(raw) ?: return null
        return QuickTeleportTarget(
            region = parsed.region,
            x = parsed.x.toFloat(),
            y = parsed.y.toFloat(),
            z = parsed.z.toFloat(),
        )
    }

    fun canExecuteLocationTeleport(
        connectionState: ConnectionState,
        rlvaEnabled: Boolean,
        canTeleportLocation: Boolean,
    ): Boolean = connectionState == ConnectionState.CONNECTED && (!rlvaEnabled || canTeleportLocation)

    fun shouldShowFavoritesBar(
        isZen: Boolean,
        showFavoritesBarPref: Boolean,
        rlvaEnabled: Boolean,
        canTeleportLandmark: Boolean,
        destination: NavDestination? = null,
        showFavoritesBarOnChatPref: Boolean = false,
    ): Boolean = !isZen &&
        showFavoritesBarPref &&
        (destination != NavDestination.CHAT || showFavoritesBarOnChatPref) &&
        (!rlvaEnabled || canTeleportLandmark)

    fun isLandmarkPinned(
        item: InventoryItem,
        favorites: List<InventoryItem>,
        inv: InventoryState,
    ): Boolean {
        val targetAsset = inv.resolveItem(item).assetId
        return favorites.any { fav ->
            val favAsset = inv.resolveItem(fav).assetId
            fav.id == item.id ||
                (targetAsset != null && favAsset == targetAsset) ||
                (
                    fav.name.equals(item.name, ignoreCase = true) &&
                        fav.description.equals(item.description, ignoreCase = true)
                    )
        }
    }

    fun isLandmarkPinned(
        item: InventoryItem,
        favorites: List<InventoryItem>,
        placesSnapshot: PlacesInventorySnapshot,
    ): Boolean {
        val targetAsset = placesSnapshot.resolvedTarget(item).assetId
        return favorites.any { fav ->
            val favAsset = placesSnapshot.resolvedTarget(fav).assetId
            fav.id == item.id ||
                (targetAsset != null && favAsset == targetAsset) ||
                (
                    fav.name.equals(item.name, ignoreCase = true) &&
                        fav.description.equals(item.description, ignoreCase = true)
                    )
        }
    }

    fun filterLandmarks(landmarks: List<InventoryItem>, query: String): List<InventoryItem> {
        val q = query.trim()
        if (q.isEmpty()) return landmarks
        return landmarks.filter {
            it.name.contains(q, ignoreCase = true) || it.description.contains(q, ignoreCase = true)
        }
    }

    const val MAX_LANDMARK_NAME_LENGTH = 63
    const val MAX_LANDMARK_DESCRIPTION_LENGTH = 127

    fun sanitizeLandmarkName(raw: String): String = raw.trim().take(MAX_LANDMARK_NAME_LENGTH)

    fun sanitizeLandmarkDescription(raw: String): String = raw.trim().take(MAX_LANDMARK_DESCRIPTION_LENGTH)

    fun defaultLandmarkName(
        regionName: String,
        parcelName: String?,
        x: Int,
        y: Int,
        z: Int,
    ): String {
        val cleanParcel = parcelName?.trim()?.takeIf { it.isNotEmpty() }
        val base = if (cleanParcel != null) {
            "$cleanParcel, $regionName ($x, $y, $z)"
        } else {
            "$regionName ($x, $y, $z)"
        }
        return base.take(MAX_LANDMARK_NAME_LENGTH)
    }

    fun canSaveLandmarkHere(
        isConnected: Boolean,
        regionName: String?,
        hideLocation: Boolean = false,
    ): Boolean = isConnected && !hideLocation && !regionName.isNullOrBlank()

    fun canShareCurrentLocationQr(
        regionName: String?,
        hideLocation: Boolean = false,
    ): Boolean = !hideLocation && !regionName.isNullOrBlank()

    fun formatCurrentLocationLabel(
        regionName: String?,
        x: Int?,
        y: Int?,
        z: Int?,
        hideLocation: Boolean,
        hiddenLabel: String,
    ): String? {
        val cleanRegion = regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        if (hideLocation) return hiddenLabel
        return if (x != null && y != null && z != null) {
            "$cleanRegion ($x, $y, $z)"
        } else {
            cleanRegion
        }
    }

    fun hasTrashFolder(inv: InventoryState): Boolean = inv.trashFolderId() != null

    fun isPendingResolution(resolved: ResolvedLandmark?): Boolean = resolved?.status == ResolvedLandmark.Status.PENDING

    /**
     * Resolve a Favorites inventory link (`assetType == 24`) to its underlying landmark item
     * so edits and deletes operate cleanly on the backing inventory entry.
     */
    fun resolveEditableLandmarkTarget(
        item: InventoryItem,
        inv: InventoryState,
    ): InventoryItem = if (item.assetType == 3 || item.assetType == 24) {
        inv.resolveLandmarkItem(item)
    } else {
        inv.resolveItem(item)
    }

    /**
     * Returns `true` when [item] (and its resolved target if it is an inventory link) resides in
     * the resident's writable personal inventory rather than the read-only grid Library, a
     * user-protected subtree, or the Current Outfit Folder.
     */
    fun canMutateLandmark(
        item: InventoryItem,
        inv: InventoryState,
    ): Boolean {
        val resolved = resolveEditableLandmarkTarget(item, inv)
        return !inv.isLibraryItem(item) &&
            !inv.isLibraryItem(resolved) &&
            !inv.isItemInUserProtectedSubtree(item) &&
            !inv.isItemInUserProtectedSubtree(resolved) &&
            !inv.isItemInCurrentOutfit(item) &&
            !inv.isItemInCurrentOutfit(resolved)
    }

    /**
     * Format a `(displayLabel, slurl)` pair from a [ResolvedLandmark] (or fallback name/description
     * location hint on [fallbackItem]). Returns `null` when the region name is unavailable or fails
     * SLurl validation.
     */
    fun formatLandmarkSlurl(
        resolved: ResolvedLandmark?,
        fallbackItem: InventoryItem? = null,
        gridHost: String? = null,
    ): Pair<String, String>? {
        val regionName = resolved?.regionName?.takeIf { it.isNotBlank() }
        if (regionName != null) {
            val sx = resolved.localX.toInt()
            val sy = resolved.localY.toInt()
            val sz = resolved.localZ.toInt()
            val slurl = PairingPayloadCodec.encodeSlurl(
                regionName = regionName,
                x = sx,
                y = sy,
                z = sz,
                gridHost = gridHost,
            ) ?: return null
            return "$regionName ($sx, $sy, $sz)" to slurl
        }
        val hint = fallbackItem?.let { LandmarkAssetParser.parseLocationHint(it.name, it.description) }
            ?: return null
        val sx = hint.localX.toInt()
        val sy = hint.localY.toInt()
        val sz = hint.localZ.toInt()
        val slurl = PairingPayloadCodec.encodeSlurl(
            regionName = hint.regionName,
            x = sx,
            y = sy,
            z = sz,
            gridHost = gridHost,
        ) ?: return null
        return "${hint.regionName} ($sx, $sy, $sz)" to slurl
    }

    fun reorderFavoriteIds(
        currentIds: List<UUID>,
        itemId: UUID,
        delta: Int,
    ): List<UUID> {
        if (currentIds.size < 2 || delta == 0) return currentIds
        val index = currentIds.indexOf(itemId)
        if (index < 0) return currentIds
        val target = (index + delta).coerceIn(0, currentIds.lastIndex)
        if (target == index) return currentIds
        val mutable = currentIds.toMutableList()
        val moved = mutable.removeAt(index)
        mutable.add(target, moved)
        return mutable
    }

    fun filterHistory(
        entries: List<TeleportHistoryEntry>,
        query: String,
    ): List<TeleportHistoryEntry> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return entries
        return entries.filter { it.matchesQuery(trimmed) }
    }

    fun groupHistoryByDate(
        entries: List<TeleportHistoryEntry>,
        nowMs: Long = System.currentTimeMillis(),
        zoneId: ZoneId = ZoneId.systemDefault(),
    ): List<HistoryDateSection> {
        if (entries.isEmpty()) return emptyList()
        val todayDate = Instant.ofEpochMilli(nowMs).atZone(zoneId).toLocalDate()
        val startOfTodayMs = todayDate.atStartOfDay(zoneId).toInstant().toEpochMilli()
        val startOfYesterdayMs = todayDate.minusDays(1).atStartOfDay(zoneId).toInstant().toEpochMilli()

        val today = ArrayList<TeleportHistoryEntry>()
        val yesterday = ArrayList<TeleportHistoryEntry>()
        val earlier = ArrayList<TeleportHistoryEntry>()
        for (entry in entries) {
            when {
                entry.timestampMs >= startOfTodayMs -> today += entry
                entry.timestampMs >= startOfYesterdayMs -> yesterday += entry
                else -> earlier += entry
            }
        }
        return buildList {
            if (today.isNotEmpty()) add(HistoryDateSection(HistoryDateBucket.TODAY, today))
            if (yesterday.isNotEmpty()) add(HistoryDateSection(HistoryDateBucket.YESTERDAY, yesterday))
            if (earlier.isNotEmpty()) add(HistoryDateSection(HistoryDateBucket.EARLIER, earlier))
        }
    }

    fun flattenLandmarkTreeForDisplay(
        tree: LandmarkFolderTree,
        expandedFolderIds: Set<UUID>,
        otherExpanded: Boolean,
    ): List<LandmarkTreeDisplayRow> {
        val rows = ArrayList<LandmarkTreeDisplayRow>()
        for (item in tree.rootLandmarks) {
            rows += LandmarkTreeDisplayRow.LandmarkItemRow(
                item = item,
                indentLevel = 0,
                folderPath = tree.folderPathByItemId[item.id],
            )
        }
        fun visit(node: LandmarkFolderNode) {
            val isExpanded = node.folderId != null && node.folderId in expandedFolderIds
            rows += LandmarkTreeDisplayRow.FolderRow(node = node, expanded = isExpanded)
            if (isExpanded) {
                for (item in node.directLandmarks) {
                    rows += LandmarkTreeDisplayRow.LandmarkItemRow(
                        item = item,
                        indentLevel = node.depth + 1,
                        folderPath = node.path,
                    )
                }
                for (child in node.subfolders) {
                    visit(child)
                }
            }
        }
        for (folder in tree.subfolders) {
            visit(folder)
        }
        tree.otherFoldersNode?.let { otherNode ->
            rows += LandmarkTreeDisplayRow.FolderRow(node = otherNode, expanded = otherExpanded)
            if (otherExpanded) {
                for (item in otherNode.directLandmarks) {
                    rows += LandmarkTreeDisplayRow.LandmarkItemRow(
                        item = item,
                        indentLevel = 1,
                        folderPath = tree.folderPathByItemId[item.id],
                    )
                }
            }
        }
        return rows
    }

    /**
     * Returns `true` when [item] belongs to [inv] and is not an embedded notecard landmark
     * (`parentId == Messages.NULL_UUID`), so `pinLandmarkToFavorites` / `unpinLandmarkFromFavorites`
     * can safely operate on it.
     */
    fun canToggleLandmarkFavorite(
        item: InventoryItem,
        inv: InventoryState,
    ): Boolean = item.parentId != Messages.NULL_UUID && inv.findItem(item.id) != null

    /**
     * Synchronously resolve a cached [ResolvedLandmarkDestination] from [resolvedLandmarks] for
     * [item] (or its resolved inventory link target).
     */
    fun resolveCachedLandmarkDestination(
        item: InventoryItem,
        inv: InventoryState,
        resolvedLandmarks: Map<UUID, ResolvedLandmark>,
        gridHost: String? = null,
    ): ResolvedLandmarkDestination? = resolveCachedLandmarkDestinationForTarget(
        item = item,
        target = resolveEditableLandmarkTarget(item, inv),
        resolvedLandmarks = resolvedLandmarks,
        gridHost = gridHost,
    )

    fun resolveCachedLandmarkDestination(
        item: InventoryItem,
        placesSnapshot: PlacesInventorySnapshot,
        resolvedLandmarks: Map<UUID, ResolvedLandmark>,
        gridHost: String? = null,
    ): ResolvedLandmarkDestination? = resolveCachedLandmarkDestinationForTarget(
        item = item,
        target = placesSnapshot.resolvedTarget(item),
        resolvedLandmarks = resolvedLandmarks,
        gridHost = gridHost,
    )

    private fun resolveCachedLandmarkDestinationForTarget(
        item: InventoryItem,
        target: InventoryItem,
        resolvedLandmarks: Map<UUID, ResolvedLandmark>,
        gridHost: String? = null,
    ): ResolvedLandmarkDestination? {
        val cached = resolvedLandmarks[item.id] ?: resolvedLandmarks[target.id] ?: return null
        val regionName = cached.regionName?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        val formatted = formatLandmarkSlurl(cached, fallbackItem = null, gridHost = gridHost) ?: return null
        return ResolvedLandmarkDestination(
            destination = SlurlDestination(
                region = regionName,
                x = cached.localX.toInt(),
                y = cached.localY.toInt(),
                z = cached.localZ.toInt(),
                gridHost = gridHost,
            ),
            slurl = formatted.second,
            regionId = cached.regionId,
            regionHandle = cached.regionHandle,
        )
    }

    /**
     * Resolve a landmark's [SlurlDestination] and formatted SLurl using the shared fallback chain:
     * 1. Cached [resolvedLandmarks] entry for [item] or its resolved link target.
     * 2. Live [fetchLandmarkAsset] matched against [mapBlocks], [currentRegion], or name/description hint.
     * 3. Direct [LandmarkAssetParser.parseLocationHint] on [item] or its resolved link target.
     */
    suspend fun resolveLandmarkDestination(
        item: InventoryItem,
        inv: InventoryState,
        resolvedLandmarks: Map<UUID, ResolvedLandmark>,
        mapBlocks: Map<Pair<Int, Int>, MapBlockInfo>,
        currentRegion: RegionInfo?,
        fetchLandmarkAsset: suspend (UUID) -> LandmarkAssetData?,
        gridHost: String? = null,
    ): ResolvedLandmarkDestination? {
        resolveCachedLandmarkDestination(
            item = item,
            inv = inv,
            resolvedLandmarks = resolvedLandmarks,
            gridHost = gridHost,
        )?.let { return it }

        val target = resolveEditableLandmarkTarget(item, inv)
        val assetId = target.assetId ?: item.assetId
        if (assetId != null) {
            val assetData = try {
                fetchLandmarkAsset(assetId)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            if (assetData != null) {
                val blockName = if (assetData.gridX != null && assetData.gridY != null) {
                    mapBlocks[assetData.gridX to assetData.gridY]?.name?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
                val currentRegionName = currentRegion?.takeIf { it.handle == assetData.regionHandle }
                    ?.name
                    ?.takeIf { it.isNotBlank() }
                val hintRegion = LandmarkAssetParser.parseLocationHint(item.name, item.description)?.regionName
                    ?: LandmarkAssetParser.parseLocationHint(target.name, target.description)?.regionName
                val regionName = blockName ?: currentRegionName ?: hintRegion
                if (regionName != null) {
                    val sx = assetData.localX.toInt()
                    val sy = assetData.localY.toInt()
                    val sz = assetData.localZ.toInt()
                    val slurl = PairingPayloadCodec.encodeSlurl(
                        regionName = regionName,
                        x = sx,
                        y = sy,
                        z = sz,
                        gridHost = gridHost,
                    )
                    if (slurl != null) {
                        return ResolvedLandmarkDestination(
                            destination = SlurlDestination(
                                region = regionName,
                                x = sx,
                                y = sy,
                                z = sz,
                                gridHost = gridHost,
                            ),
                            slurl = slurl,
                            regionId = assetData.regionId,
                            regionHandle = assetData.regionHandle,
                        )
                    }
                }
            }
        }

        val fallbackItem = if (LandmarkAssetParser.parseLocationHint(item.name, item.description) != null) {
            item
        } else {
            target
        }
        val hint = LandmarkAssetParser.parseLocationHint(fallbackItem.name, fallbackItem.description) ?: return null
        val formatted = formatLandmarkSlurl(resolved = null, fallbackItem = fallbackItem, gridHost = gridHost)
            ?: return null
        return ResolvedLandmarkDestination(
            destination = SlurlDestination(
                region = hint.regionName,
                x = hint.localX.toInt(),
                y = hint.localY.toInt(),
                z = hint.localZ.toInt(),
                gridHost = gridHost,
            ),
            slurl = formatted.second,
        )
    }
}
