package app.linkpoint.viewer.ui

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.login.DestinationKind
import app.linkpoint.core.login.Grid
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.model.TeleportHistoryEntry
import app.linkpoint.core.scene.SpatialPin
import app.linkpoint.core.tools.Contact
import app.linkpoint.core.tools.PairingPayloadCodec
import app.linkpoint.core.tools.SlurlDestination
import app.linkpoint.core.tools.SlurlParser
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.LoginUi
import app.linkpoint.viewer.data.CachedFavoriteLandmark
import app.linkpoint.viewer.data.CachedImPeer
import app.linkpoint.viewer.data.CachedNotecardIndexEntry
import app.linkpoint.viewer.data.ChatLogRecord
import app.linkpoint.viewer.data.ChatLogStore
import app.linkpoint.viewer.data.OfflineInventoryFolder
import app.linkpoint.viewer.data.OfflineInventoryItem
import app.linkpoint.viewer.data.OfflineInventorySnapshot
import app.linkpoint.viewer.data.OfflineInventorySnapshotStore
import app.linkpoint.viewer.data.OfflineOutboxStore
import app.linkpoint.viewer.data.OfflineOutfitEntry
import app.linkpoint.viewer.data.OutfitLookbookStore
import app.linkpoint.viewer.data.OutfitTag
import app.linkpoint.viewer.data.Prefs
import app.linkpoint.viewer.data.SavedAccountProfile
import app.linkpoint.viewer.data.SnapshotJournalEntry
import app.linkpoint.viewer.data.SnapshotJournalStore
import app.linkpoint.viewer.data.SpatialPinStore
import app.linkpoint.viewer.data.loadCachedFavoriteLandmarks
import app.linkpoint.viewer.search.AppSearchIndexManager
import app.linkpoint.viewer.search.LandmarkIndexEntry
import app.linkpoint.viewer.security.GateDecision
import java.util.Locale
import java.util.UUID
import kotlin.math.roundToInt

/**
 * Selectable account option inside the Offline Companion Hub, always scoped via
 * [Prefs.canonicalAccountScope] to guarantee strict multi-account and multi-grid isolation.
 */
data class OfflineHubAccountOption(
    val gridKey: String,
    val gridLabel: String,
    val residentName: String,
    val canonicalScope: String,
    val legacyAccountKey: String,
    val gridCacheKey: String = GridCacheKey.sanitize(gridKey),
) {
    val displayLabel: String
        get() = "$residentName · $gridLabel"
}

/**
 * Read-only landmark or recent-teleport destination ready for SLURL copying and
 * `Connect & Teleport` handoff back to [LoginScreen].
 */
data class OfflineLandmarkItem(
    val title: String,
    val regionName: String,
    val x: Int,
    val y: Int,
    val z: Int,
    val isFavorite: Boolean,
    val startLocationUri: String,
    val slurl: String,
    val destination: SlurlDestination,
) {
    val coordinatesLabel: String
        get() = "$regionName ($x, $y, $z)"
}

data class ResolvedOfflineImPeer(
    val peerId: UUID,
    val displayName: String,
)

data class OfflineJournalRegionGroup(
    val regionName: String?,
    val entries: List<SnapshotJournalEntry>,
)

data class OfflineSpatialPinRegionGroup(
    val regionName: String,
    val pins: List<SpatialPin>,
)

enum class OfflineInventoryAssetFilter {
    ALL,
    NOTECARDS,
    LANDMARKS,
    OUTFITS,
    OBJECTS,
    SCRIPTS,
    TEXTURES,
}

data class OfflineInventoryBreadcrumb(
    val folderId: String?,
    val label: String,
)

data class OfflineInventorySearchEntry(
    val item: OfflineInventoryItem,
    val folderPath: String,
    val inOutfitFolder: Boolean,
    val isNotecardCached: Boolean,
    val lastReadAtMs: Long? = null,
    val lowerName: String = item.name.lowercase(Locale.ROOT),
    val lowerDescription: String = item.description.lowercase(Locale.ROOT),
    val lowerFolderPath: String = folderPath.lowercase(Locale.ROOT),
) {
    val isNotecard: Boolean get() = item.assetType == ASSET_TYPE_NOTECARD

    companion object {
        const val ASSET_TYPE_TEXTURE: Int = 0
        const val ASSET_TYPE_LANDMARK: Int = 3
        const val ASSET_TYPE_CLOTHING: Int = 5
        const val ASSET_TYPE_OBJECT: Int = 6
        const val ASSET_TYPE_NOTECARD: Int = 7
        const val ASSET_TYPE_SCRIPT: Int = 10
        const val ASSET_TYPE_BODYPART: Int = 13
        const val ASSET_TYPE_MESH: Int = 49
        const val FOLDER_TYPE_OUTFIT: Int = 47
    }
}

data class OfflineInventoryFolderView(
    val currentFolderId: String?,
    val breadcrumbs: List<OfflineInventoryBreadcrumb>,
    val subfolders: List<OfflineInventoryFolder>,
    val items: List<OfflineInventorySearchEntry>,
)

data class OfflineInventoryIndex(
    val savedAtMs: Long?,
    val rootId: String?,
    val foldersById: Map<String, OfflineInventoryFolder>,
    val childFoldersByParent: Map<String?, List<OfflineInventoryFolder>>,
    val entriesByFolder: Map<String, List<OfflineInventorySearchEntry>>,
    val allEntries: List<OfflineInventorySearchEntry>,
    val truncated: Boolean = false,
) {
    val isEmpty: Boolean get() = foldersById.isEmpty() && allEntries.isEmpty()

    companion object {
        val EMPTY = OfflineInventoryIndex(
            savedAtMs = null,
            rootId = null,
            foldersById = emptyMap(),
            childFoldersByParent = emptyMap(),
            entriesByFolder = emptyMap(),
            allEntries = emptyList(),
        )
    }
}

/**
 * Pure-Kotlin account scoping, local data detection, landmark handoff URI generation, and
 * biometric/MFA login-gate evaluation for the Offline Companion Hub.
 */
object OfflineCompanionHubLogic {

    fun resolveCanonicalGridCacheKey(
        gridKey: String,
        customGrids: List<Grid>,
    ): String {
        val clean = gridKey.trim().lowercase(Locale.ROOT)
        if (clean.isEmpty() || clean == GridCacheKey.DEFAULT) return GridCacheKey.DEFAULT
        val custom = customGrids.firstOrNull { it.key.trim().lowercase(Locale.ROOT) == clean }
        if (custom != null) return GridCacheKey.fromGrid(custom)
        if (customGrids.any { GridCacheKey.fromGrid(it) == clean }) return clean
        return GridCacheKey.fromIdentity(clean)
    }

    fun buildAccountOptions(
        savedAccounts: List<SavedAccountProfile>,
        currentGridKey: String,
        currentResidentName: String,
        customGrids: List<Grid>,
        canonicalScopeResolver: (gridKey: String, residentName: String) -> String,
        gridCacheKeyResolver: (gridKey: String) -> String = { gKey ->
            resolveCanonicalGridCacheKey(gKey, customGrids)
        },
    ): List<OfflineHubAccountOption> {
        val out = ArrayList<OfflineHubAccountOption>()
        val seenScopes = HashSet<String>()

        fun addCandidate(gridKey: String, residentName: String, fallbackGridLabel: String? = null) {
            val cleanGrid = gridKey.trim()
            val cleanName = residentName.trim()
            if (cleanGrid.isEmpty() || cleanName.isEmpty()) return
            val scope = canonicalScopeResolver(cleanGrid, cleanName)
            if (!seenScopes.add(scope)) return
            val resolvedLabel = Grid.byKey(cleanGrid, customGrids).label
                .ifBlank { fallbackGridLabel?.takeIf { it.isNotBlank() } ?: cleanGrid }
            val canonicalGridCacheKey = GridCacheKey.sanitize(
                gridCacheKeyResolver(cleanGrid).trim().ifEmpty { cleanGrid },
            )
            out += OfflineHubAccountOption(
                gridKey = cleanGrid,
                gridLabel = resolvedLabel,
                residentName = cleanName,
                canonicalScope = scope,
                legacyAccountKey = ChatLogStore.sanitizeKey("${cleanGrid}_$cleanName"),
                gridCacheKey = canonicalGridCacheKey,
            )
        }

        for (profile in savedAccounts) {
            addCandidate(profile.gridKey, profile.residentName, profile.gridLabel)
        }
        addCandidate(currentGridKey, currentResidentName)
        return out
    }

    fun selectInitialAccount(
        options: List<OfflineHubAccountOption>,
        currentGridKey: String,
        currentResidentName: String,
        canonicalScopeResolver: (gridKey: String, residentName: String) -> String,
    ): OfflineHubAccountOption? {
        if (options.isEmpty()) return null
        val cleanGrid = currentGridKey.trim()
        val cleanName = currentResidentName.trim()
        if (cleanGrid.isNotEmpty() && cleanName.isNotEmpty()) {
            val currentScope = canonicalScopeResolver(cleanGrid, cleanName)
            options.firstOrNull { it.canonicalScope == currentScope }?.let { return it }
        }
        return options.first()
    }

    fun hasOfflineDataForAccount(
        account: OfflineHubAccountOption,
        prefs: Prefs,
        chatLogStore: ChatLogStore,
        outfitLookbookStore: OutfitLookbookStore,
        offlineOutboxStore: OfflineOutboxStore? = null,
        snapshotJournalStore: SnapshotJournalStore? = null,
        offlineInventorySnapshotStore: OfflineInventorySnapshotStore? = null,
        spatialPinStore: SpatialPinStore? = null,
    ): Boolean {
        if (chatLogStore.totalBytesOnDisk(account.canonicalScope) > 0L) return true
        if (account.legacyAccountKey != account.canonicalScope &&
            chatLogStore.totalBytesOnDisk(account.legacyAccountKey) > 0L
        ) {
            return true
        }
        if (prefs.loadCachedFavoriteLandmarks(account.gridKey, account.residentName).isNotEmpty()) return true
        if (prefs.loadRecentTeleportLocations(account.gridKey).isNotEmpty()) return true
        if (outfitLookbookStore.hasAnyOfflineOutfits(account.canonicalScope)) return true
        if (snapshotJournalStore?.hasAnyEntries(account.canonicalScope) == true) return true
        if (spatialPinStore?.hasAnyPins(account.canonicalScope) == true) return true
        if (offlineInventorySnapshotStore?.hasOfflineData(account.canonicalScope) == true) return true
        return offlineOutboxStore?.hasPendingItems(account.canonicalScope) == true
    }

    fun hasAnyOfflineData(
        accounts: List<OfflineHubAccountOption>,
        prefs: Prefs,
        chatLogStore: ChatLogStore,
        outfitLookbookStore: OutfitLookbookStore,
        offlineOutboxStore: OfflineOutboxStore? = null,
        snapshotJournalStore: SnapshotJournalStore? = null,
        offlineInventorySnapshotStore: OfflineInventorySnapshotStore? = null,
        spatialPinStore: SpatialPinStore? = null,
    ): Boolean = accounts.any { account ->
        hasOfflineDataForAccount(
            account = account,
            prefs = prefs,
            chatLogStore = chatLogStore,
            outfitLookbookStore = outfitLookbookStore,
            offlineOutboxStore = offlineOutboxStore,
            snapshotJournalStore = snapshotJournalStore,
            offlineInventorySnapshotStore = offlineInventorySnapshotStore,
            spatialPinStore = spatialPinStore,
        )
    }

    /**
     * Resolves a 1:1 IM target peer UUID for an offline chat log record from either the
     * per-account cached IM peer directory populated during live sessions or per-grid cached
     * contacts in [Prefs].
     */
    fun resolveImPeerForChatRecord(
        record: ChatLogRecord,
        cachedPeers: List<CachedImPeer>,
        cachedContacts: List<Contact>,
    ): ResolvedOfflineImPeer? {
        if (!record.channelKey.startsWith("im_")) return null

        val directPeer = cachedPeers.firstOrNull { it.channelKey == record.channelKey }
        directPeer?.peerUuidOrNull()?.let { uuid ->
            return ResolvedOfflineImPeer(
                peerId = uuid,
                displayName = directPeer.displayName.ifBlank { extractImPartnerName(record) },
            )
        }

        val candidateNames = buildList {
            val fromLabel = extractImPartnerName(record)
            if (fromLabel.isNotBlank()) add(fromLabel)
            if (!record.outgoing && record.senderName.isNotBlank()) add(record.senderName.trim())
        }.distinctBy { OfflineOutboxStore.normalizePeerName(it) }

        for (candidate in candidateNames) {
            val normalized = OfflineOutboxStore.normalizePeerName(candidate)
            val peerByName = cachedPeers.firstOrNull {
                OfflineOutboxStore.normalizePeerName(it.displayName) == normalized
            }
            peerByName?.peerUuidOrNull()?.let { uuid ->
                return ResolvedOfflineImPeer(
                    peerId = uuid,
                    displayName = peerByName.displayName.ifBlank { candidate },
                )
            }
            val contactByName = cachedContacts.firstOrNull {
                OfflineOutboxStore.normalizePeerName(it.name) == normalized
            }
            contactByName?.let { contact ->
                val uuid = runCatching { UUID.fromString(contact.id.trim()) }.getOrNull()
                if (uuid != null) {
                    return ResolvedOfflineImPeer(
                        peerId = uuid,
                        displayName = contact.name.ifBlank { candidate },
                    )
                }
            }
        }
        return null
    }

    fun extractImPartnerName(record: ChatLogRecord): String {
        val raw = record.channelLabel.trim()
        val stripped = when {
            raw.startsWith("IM · ") -> raw.removePrefix("IM · ")
            raw.startsWith("IM: ") -> raw.removePrefix("IM: ")
            raw.startsWith("IM ") -> raw.removePrefix("IM ")
            else -> raw
        }.trim()
        return stripped.ifBlank { if (!record.outgoing) record.senderName.trim() else "" }
    }

    fun favoriteToOfflineItem(landmark: CachedFavoriteLandmark): OfflineLandmarkItem? {
        val cleanName = landmark.name.trim()
        val cleanRegion = landmark.regionName.trim()
        if (cleanName.isEmpty() || cleanRegion.isEmpty()) return null
        val x = landmark.x.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = landmark.y.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = landmark.z.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val normalized = CachedFavoriteLandmark(
            name = cleanName,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
        )
        val startUri = runCatching { normalized.toStartLocationUri() }.getOrNull() ?: return null
        val slurl = PairingPayloadCodec.encodeSlurl(cleanRegion, x, y, z) ?: return null
        return OfflineLandmarkItem(
            title = cleanName,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            isFavorite = true,
            startLocationUri = startUri,
            slurl = slurl,
            destination = SlurlDestination(region = cleanRegion, x = x, y = y, z = z),
        )
    }

    fun recentToOfflineItem(entry: TeleportHistoryEntry): OfflineLandmarkItem? {
        val cleanRegion = entry.regionName.trim()
        if (cleanRegion.isEmpty()) return null
        val x = entry.x.roundToInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = entry.y.roundToInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = entry.z.roundToInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val asCached = CachedFavoriteLandmark(
            name = cleanRegion,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
        )
        val startUri = runCatching { asCached.toStartLocationUri() }.getOrNull() ?: return null
        val slurl = PairingPayloadCodec.encodeSlurl(cleanRegion, x, y, z) ?: return null
        return OfflineLandmarkItem(
            title = cleanRegion,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            isFavorite = false,
            startLocationUri = startUri,
            slurl = slurl,
            destination = SlurlDestination(region = cleanRegion, x = x, y = y, z = z),
        )
    }

    fun filterLandmarks(
        items: List<OfflineLandmarkItem>,
        query: String,
    ): List<OfflineLandmarkItem> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return items
        return items.filter { item ->
            item.title.lowercase(Locale.ROOT).contains(q) ||
                item.regionName.lowercase(Locale.ROOT).contains(q) ||
                item.coordinatesLabel.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun filterOutfits(
        entries: List<OfflineOutfitEntry>,
        query: String,
        pinnedOnly: Boolean,
        fallbackTitle: String,
        selectedTag: OutfitTag? = null,
        targetColorArgb: Int? = null,
        maxColorDeltaE: Double = app.linkpoint.viewer.data.OutfitColorPalette.DEFAULT_MAX_DELTA_E,
    ): List<OfflineOutfitEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        val filtered = entries.filter { entry ->
            if (pinnedOnly && !entry.isPinned) return@filter false
            if (selectedTag != null && entry.tags.none { it.matchesTag(selectedTag) }) return@filter false
            if (q.isEmpty()) return@filter true
            val effectiveTitle = entry.name?.takeIf { it.isNotBlank() } ?: fallbackTitle
            effectiveTitle.lowercase(Locale.ROOT).contains(q) ||
                entry.tags.any { it.matchesQuery(q) }
        }
        if (targetColorArgb == null) return filtered
        return filtered
            .mapIndexedNotNull { index, entry ->
                val distance = app.linkpoint.viewer.data.OutfitColorPalette.minCieLabDistance(
                    targetArgb = targetColorArgb,
                    palette = entry.dominantColors,
                ) ?: return@mapIndexedNotNull null
                if (distance <= maxColorDeltaE) Triple(entry, distance, index) else null
            }
            .sortedWith(compareBy<Triple<OfflineOutfitEntry, Double, Int>> { it.second }.thenBy { it.third })
            .map { it.first }
    }

    /**
     * Converts a geo-tagged [SnapshotJournalEntry] into an [OfflineLandmarkItem] ready for
     * `Connect & Teleport` handoff back to [LoginScreen]. Returns `null` for location-redacted entries.
     */
    fun journalEntryToOfflineLandmarkItem(entry: SnapshotJournalEntry): OfflineLandmarkItem? {
        val cleanRegion = entry.regionName?.trim().orEmpty()
        if (cleanRegion.isEmpty()) return null
        val x = (entry.x ?: SlurlParser.DEFAULT_X).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = (entry.y ?: SlurlParser.DEFAULT_Y).coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = (entry.z ?: 25).coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val title = entry.parcelName?.trim()?.takeIf { it.isNotEmpty() } ?: cleanRegion
        val asCached = CachedFavoriteLandmark(
            name = title,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
        )
        val startUri = runCatching { asCached.toStartLocationUri() }.getOrNull() ?: return null
        val slurl = entry.slurl?.trim()?.takeIf { it.isNotEmpty() }
            ?: PairingPayloadCodec.encodeSlurl(cleanRegion, x, y, z)
            ?: return null
        return OfflineLandmarkItem(
            title = title,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            isFavorite = false,
            startLocationUri = startUri,
            slurl = slurl,
            destination = SlurlDestination(region = cleanRegion, x = x, y = y, z = z),
        )
    }

    fun filterJournalEntries(
        entries: List<SnapshotJournalEntry>,
        query: String,
    ): List<SnapshotJournalEntry> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return entries
        return entries.filter { entry ->
            entry.regionName?.lowercase(Locale.ROOT)?.contains(q) == true ||
                entry.parcelName?.lowercase(Locale.ROOT)?.contains(q) == true ||
                entry.fileName.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun groupJournalEntriesByRegion(
        entries: List<SnapshotJournalEntry>,
    ): List<OfflineJournalRegionGroup> {
        if (entries.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String?, MutableList<SnapshotJournalEntry>>()
        for (entry in entries.sortedByDescending { it.capturedAtEpochMs }) {
            val key = entry.regionName?.trim()?.takeIf { it.isNotEmpty() }
            val list = grouped.getOrPut(key) { ArrayList() }
            list += entry
        }
        return grouped.map { (region, items) ->
            OfflineJournalRegionGroup(regionName = region, entries = items)
        }
    }

    fun spatialPinToOfflineLandmarkItem(pin: SpatialPin): OfflineLandmarkItem? {
        val cleanRegion = pin.regionName.trim()
        if (cleanRegion.isEmpty()) return null
        val x = pin.x.roundToInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = pin.y.roundToInt().coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = pin.z.roundToInt().coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val title = pin.title.trim().ifEmpty { cleanRegion }
        val asCached = CachedFavoriteLandmark(
            name = title,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
        )
        val startUri = runCatching { asCached.toStartLocationUri() }.getOrNull() ?: return null
        val slurl = SlurlParser.buildSpatialPinSlurl(pin).ifBlank {
            PairingPayloadCodec.encodeSlurl(cleanRegion, x, y, z) ?: return null
        }
        return OfflineLandmarkItem(
            title = title,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            isFavorite = false,
            startLocationUri = startUri,
            slurl = slurl,
            destination = SlurlDestination(region = cleanRegion, x = x, y = y, z = z),
        )
    }

    fun filterSpatialPins(
        pins: List<SpatialPin>,
        query: String,
    ): List<SpatialPin> {
        val q = query.trim().lowercase(Locale.ROOT)
        if (q.isEmpty()) return pins
        return pins.filter { pin ->
            pin.title.lowercase(Locale.ROOT).contains(q) ||
                pin.note.lowercase(Locale.ROOT).contains(q) ||
                pin.regionName.lowercase(Locale.ROOT).contains(q) ||
                pin.category.name.lowercase(Locale.ROOT).contains(q)
        }
    }

    fun groupSpatialPinsByRegion(
        pins: List<SpatialPin>,
    ): List<OfflineSpatialPinRegionGroup> {
        if (pins.isEmpty()) return emptyList()
        val grouped = LinkedHashMap<String, MutableList<SpatialPin>>()
        for (pin in pins.sortedByDescending { it.updatedAtEpochMs }) {
            val key = pin.regionName.trim().ifEmpty { "Unknown" }
            val list = grouped.getOrPut(key) { ArrayList() }
            list += pin
        }
        return grouped.map { (region, items) ->
            OfflineSpatialPinRegionGroup(regionName = region, pins = items)
        }
    }

    /**
     * Builds deduplicated [LandmarkIndexEntry] records for AppSearch from live favorite landmark
     * inventory items, cached favorite landmarks, and recent teleport locations.
     */
    fun buildIndexableLandmarks(
        favoriteItems: List<InventoryItem>,
        cachedFavorites: List<CachedFavoriteLandmark>,
        recentTeleports: List<TeleportHistoryEntry>,
        maxEntries: Int = app.linkpoint.core.DeviceTierDefaults.STANDARD_APPSEARCH_MAX_LANDMARKS,
    ): List<LandmarkIndexEntry> {
        val limit = maxEntries.coerceAtLeast(0)
        if (limit == 0) return emptyList()
        val out = ArrayList<LandmarkIndexEntry>(limit.coerceAtMost(favoriteItems.size + cachedFavorites.size + recentTeleports.size))
        val seenIds = HashSet<String>()
        val seenFavNames = HashSet<String>()

        for (item in favoriteItems) {
            if (out.size >= limit) return out
            val cleanName = item.name.trim()
            val assetId = item.assetId ?: continue
            if (cleanName.isEmpty()) continue
            val matchedCached = cachedFavorites.firstOrNull { it.name.trim().equals(cleanName, ignoreCase = true) }
            val offline = matchedCached?.let(::favoriteToOfflineItem)
            val id = AppSearchIndexManager.deterministicLandmarkId(
                assetId = assetId,
                name = cleanName,
                regionName = offline?.regionName.orEmpty(),
                x = offline?.x ?: 128,
                y = offline?.y ?: 128,
                z = offline?.z ?: 25,
            )
            if (seenIds.add(id)) {
                val _ = seenFavNames.add(cleanName.lowercase(Locale.ROOT))
                out += LandmarkIndexEntry(
                    id = id,
                    name = cleanName,
                    regionName = offline?.regionName.orEmpty(),
                    x = offline?.x ?: 128,
                    y = offline?.y ?: 128,
                    z = offline?.z ?: 25,
                    assetId = assetId,
                    startLocationUri = offline?.startLocationUri.orEmpty(),
                    isFavorite = true,
                )
            }
        }

        for (cached in cachedFavorites) {
            if (out.size >= limit) return out
            val offline = favoriteToOfflineItem(cached) ?: continue
            if (offline.title.lowercase(Locale.ROOT) in seenFavNames) continue
            val id = AppSearchIndexManager.deterministicLandmarkId(
                assetId = null,
                name = offline.title,
                regionName = offline.regionName,
                x = offline.x,
                y = offline.y,
                z = offline.z,
            )
            if (seenIds.add(id)) {
                val _ = seenFavNames.add(offline.title.lowercase(Locale.ROOT))
                out += LandmarkIndexEntry(
                    id = id,
                    name = offline.title,
                    regionName = offline.regionName,
                    x = offline.x,
                    y = offline.y,
                    z = offline.z,
                    assetId = null,
                    startLocationUri = offline.startLocationUri,
                    isFavorite = true,
                )
            }
        }

        for (recent in recentTeleports) {
            if (out.size >= limit) return out
            val offline = recentToOfflineItem(recent) ?: continue
            val id = AppSearchIndexManager.deterministicLandmarkId(
                assetId = null,
                name = offline.title,
                regionName = offline.regionName,
                x = offline.x,
                y = offline.y,
                z = offline.z,
            )
            if (seenIds.add(id)) {
                out += LandmarkIndexEntry(
                    id = id,
                    name = offline.title,
                    regionName = offline.regionName,
                    x = offline.x,
                    y = offline.y,
                    z = offline.z,
                    assetId = null,
                    startLocationUri = offline.startLocationUri,
                    isFavorite = false,
                )
            }
        }

        return out
    }

    /**
     * Builds an indexed, pre-lowercased in-memory view of an account's persisted
     * [OfflineInventorySnapshot] and [CachedNotecardIndexEntry] records for sub-100 ms local search
     * and breadcrumb folder browsing.
     */
    fun buildInventoryIndex(
        snapshot: OfflineInventorySnapshot?,
        cachedNotecards: List<CachedNotecardIndexEntry>,
        hasCachedAssetBytes: (assetId: String) -> Boolean,
        locale: Locale = Locale.getDefault(),
    ): OfflineInventoryIndex {
        if (snapshot == null && cachedNotecards.isEmpty()) return OfflineInventoryIndex.EMPTY

        val foldersById = LinkedHashMap<String, OfflineInventoryFolder>(snapshot?.folders?.size ?: 0)
        if (snapshot != null) {
            for (folder in snapshot.folders) {
                foldersById[folder.id] = folder
            }
        }

        val rootId = snapshot?.rootId?.takeIf { it in foldersById }
            ?: foldersById.values.firstOrNull { it.parentId == null || it.parentId !in foldersById }?.id

        val childFoldersMutable = LinkedHashMap<String?, MutableList<OfflineInventoryFolder>>()
        for (folder in foldersById.values) {
            if (folder.id == rootId) continue
            val parentKey = folder.parentId?.takeIf { it in foldersById } ?: rootId
            childFoldersMutable.getOrPut(parentKey) { ArrayList() } += folder
        }
        val nameComparator = LocaleCollation.stringComparator(locale)
        val folderComparator = compareBy<OfflineInventoryFolder, String>(nameComparator) { it.name }
            .thenBy { it.id }
        val childFoldersByParent = LinkedHashMap<String?, List<OfflineInventoryFolder>>(childFoldersMutable.size)
        for ((parentId, children) in childFoldersMutable) {
            children.sortWith(folderComparator)
            childFoldersByParent[parentId] = children
        }

        val pathCache = HashMap<String, String>(foldersById.size * 2)
        fun resolvePath(folderId: String?): String {
            if (folderId == null) return ""
            pathCache[folderId]?.let { return it }
            val segments = ArrayList<String>()
            val visited = HashSet<String>(8)
            var current: String? = folderId
            while (current != null && visited.add(current)) {
                val folder = foldersById[current] ?: break
                val isRoot = current == rootId || folder.parentId == null
                val cleanName = folder.name.trim()
                if (!isRoot && cleanName.isNotEmpty()) {
                    segments += cleanName
                }
                current = folder.parentId
            }
            segments.reverse()
            val resolved = segments.joinToString(" / ")
            pathCache[folderId] = resolved
            return resolved
        }

        val cachedNotecardByAsset = HashMap<String, CachedNotecardIndexEntry>(cachedNotecards.size * 2)
        for (nc in cachedNotecards) {
            cachedNotecardByAsset[nc.assetId] = nc
        }
        val cachedBytesMemo = HashMap<String, Boolean>()
        fun isAssetCachedOnDisk(assetId: String?): Boolean {
            val clean = assetId?.trim()?.takeIf { it.isNotEmpty() } ?: return false
            return cachedBytesMemo.getOrPut(clean) { hasCachedAssetBytes(clean) }
        }

        val entriesByFolderMutable = LinkedHashMap<String, MutableList<OfflineInventorySearchEntry>>()
        val allEntries = ArrayList<OfflineInventorySearchEntry>((snapshot?.items?.size ?: 0) + cachedNotecards.size)
        val representedNotecardAssets = HashSet<String>()
        val representedItemIds = HashSet<String>()

        if (snapshot != null) {
            for (item in snapshot.items) {
                val folderPath = resolvePath(item.parentId)
                val parentFolder = foldersById[item.parentId]
                val inOutfitFolder = parentFolder?.typeDefault == OfflineInventorySearchEntry.FOLDER_TYPE_OUTFIT
                val assetId = item.assetId
                val isNotecard = item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_NOTECARD
                val indexedNc = if (isNotecard && assetId != null) cachedNotecardByAsset[assetId] else null
                val cached = isNotecard && isAssetCachedOnDisk(assetId)
                val _ = representedItemIds.add(item.id)
                if (isNotecard && assetId != null) {
                    val _ = representedNotecardAssets.add(assetId)
                }
                val entry = OfflineInventorySearchEntry(
                    item = item,
                    folderPath = folderPath,
                    inOutfitFolder = inOutfitFolder,
                    isNotecardCached = cached,
                    lastReadAtMs = indexedNc?.lastReadAtMs,
                )
                allEntries += entry
                entriesByFolderMutable.getOrPut(item.parentId) { ArrayList() } += entry
            }
        }

        // Include any cached notecards opened during a session whose folder wasn't in the snapshot yet.
        for (nc in cachedNotecards) {
            if (nc.assetId in representedNotecardAssets) continue
            val syntheticId = nc.itemId?.trim()?.takeIf { it.isNotEmpty() } ?: nc.assetId
            if (syntheticId in representedItemIds) continue
            if (!isAssetCachedOnDisk(nc.assetId)) continue
            val _ = representedNotecardAssets.add(nc.assetId)
            val _ = representedItemIds.add(syntheticId)
            val syntheticItem = OfflineInventoryItem(
                id = syntheticId,
                parentId = rootId ?: "",
                name = nc.title,
                assetType = OfflineInventorySearchEntry.ASSET_TYPE_NOTECARD,
                assetId = nc.assetId,
            )
            val entry = OfflineInventorySearchEntry(
                item = syntheticItem,
                folderPath = nc.folderPath,
                inOutfitFolder = false,
                isNotecardCached = true,
                lastReadAtMs = nc.lastReadAtMs,
            )
            allEntries += entry
            val targetFolder = rootId ?: ""
            entriesByFolderMutable.getOrPut(targetFolder) { ArrayList() } += entry
        }

        val entryComparator = compareBy<OfflineInventorySearchEntry, String>(nameComparator) { it.item.name }
            .thenBy { it.item.id }
        val entriesByFolder = LinkedHashMap<String, List<OfflineInventorySearchEntry>>(entriesByFolderMutable.size)
        for ((folderId, list) in entriesByFolderMutable) {
            list.sortWith(entryComparator)
            entriesByFolder[folderId] = list
        }

        val effectiveSavedAtMs = snapshot?.savedAtMs
            ?: cachedNotecards.maxOfOrNull { it.lastReadAtMs }

        return OfflineInventoryIndex(
            savedAtMs = effectiveSavedAtMs,
            rootId = rootId,
            foldersById = foldersById,
            childFoldersByParent = childFoldersByParent,
            entriesByFolder = entriesByFolder,
            allEntries = allEntries,
            truncated = snapshot?.truncated == true,
        )
    }

    /** Matches an [OfflineInventorySearchEntry] against an [OfflineInventoryAssetFilter] chip. */
    fun matchesInventoryFilter(
        entry: OfflineInventorySearchEntry,
        filter: OfflineInventoryAssetFilter,
    ): Boolean = when (filter) {
        OfflineInventoryAssetFilter.ALL -> true

        OfflineInventoryAssetFilter.NOTECARDS ->
            entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_NOTECARD

        OfflineInventoryAssetFilter.LANDMARKS ->
            entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_LANDMARK

        OfflineInventoryAssetFilter.OUTFITS ->
            entry.inOutfitFolder ||
                entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_CLOTHING ||
                entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_BODYPART

        OfflineInventoryAssetFilter.OBJECTS ->
            entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_OBJECT ||
                entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_MESH

        OfflineInventoryAssetFilter.SCRIPTS ->
            entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_SCRIPT

        OfflineInventoryAssetFilter.TEXTURES ->
            entry.item.assetType == OfflineInventorySearchEntry.ASSET_TYPE_TEXTURE
    }

    /**
     * Fast O(N) local search over [index] matching item name, description, and folder path plus
     * the selected [filter]. Cached notecards are ordered ahead of uncached notecards when
     * filtering by [OfflineInventoryAssetFilter.NOTECARDS].
     */
    fun filterInventory(
        index: OfflineInventoryIndex,
        query: String,
        filter: OfflineInventoryAssetFilter,
        locale: Locale = Locale.getDefault(),
    ): List<OfflineInventorySearchEntry> {
        val trimmed = query.trim().lowercase(Locale.ROOT)
        val hasQuery = trimmed.isNotEmpty()
        val out = ArrayList<OfflineInventorySearchEntry>(
            if (hasQuery || filter != OfflineInventoryAssetFilter.ALL) 64 else index.allEntries.size,
        )
        for (entry in index.allEntries) {
            if (!matchesInventoryFilter(entry, filter)) continue
            if (hasQuery) {
                val matches = entry.lowerName.contains(trimmed) ||
                    entry.lowerDescription.contains(trimmed) ||
                    entry.lowerFolderPath.contains(trimmed)
                if (!matches) continue
            }
            out += entry
        }
        if (filter == OfflineInventoryAssetFilter.NOTECARDS) {
            val nameComparator = LocaleCollation.stringComparator(locale)
            out.sortWith(
                compareByDescending<OfflineInventorySearchEntry> { it.isNotecardCached }
                    .thenByDescending { it.lastReadAtMs ?: 0L }
                    .thenBy(nameComparator) { it.item.name }
                    .thenBy { it.item.id },
            )
        }
        return out
    }

    /** Computes breadcrumb trail, child subfolders, and items for folder browsing in [index]. */
    fun browseFolder(
        index: OfflineInventoryIndex,
        currentFolderId: String?,
        rootLabel: String,
    ): OfflineInventoryFolderView {
        val effectiveFolderId = currentFolderId?.takeIf { it in index.foldersById } ?: index.rootId
        val breadcrumbs = ArrayList<OfflineInventoryBreadcrumb>()
        breadcrumbs += OfflineInventoryBreadcrumb(folderId = index.rootId, label = rootLabel)

        if (effectiveFolderId != null && effectiveFolderId != index.rootId) {
            val trail = ArrayList<OfflineInventoryBreadcrumb>()
            val visited = HashSet<String>(8)
            var cursor: String? = effectiveFolderId
            while (cursor != null && cursor != index.rootId && visited.add(cursor)) {
                val folder = index.foldersById[cursor] ?: break
                trail += OfflineInventoryBreadcrumb(
                    folderId = folder.id,
                    label = folder.name.ifBlank { rootLabel },
                )
                cursor = folder.parentId
            }
            trail.reverse()
            breadcrumbs += trail
        }

        val subfolders = index.childFoldersByParent[effectiveFolderId].orEmpty()
        val items = effectiveFolderId?.let { index.entriesByFolder[it] }
            ?: index.entriesByFolder[""].orEmpty()

        return OfflineInventoryFolderView(
            currentFolderId = effectiveFolderId,
            breadcrumbs = breadcrumbs,
            subfolders = subfolders,
            items = items,
        )
    }

    /**
     * Converts an extracted [SlurlDestination] from an offline notecard into an
     * [OfflineLandmarkItem] ready for `Connect & Teleport` handoff back to [LoginScreen].
     */
    fun slurlToOfflineLandmarkItem(destination: SlurlDestination): OfflineLandmarkItem? {
        val cleanRegion = destination.region.trim()
        if (cleanRegion.isEmpty()) return null
        val cleanGridHost = destination.gridHost?.trim()?.takeIf { it.isNotEmpty() }
        val x = destination.x.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val y = destination.y.coerceIn(SlurlParser.MIN_XY, SlurlParser.MAX_XY)
        val z = destination.z.coerceIn(SlurlParser.MIN_Z, SlurlParser.MAX_Z)
        val asCached = CachedFavoriteLandmark(
            name = cleanRegion,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
        )
        val startUri = runCatching { asCached.toStartLocationUri() }.getOrNull() ?: return null
        val slurl = PairingPayloadCodec.encodeSlurl(cleanRegion, x, y, z, gridHost = cleanGridHost) ?: return null
        return OfflineLandmarkItem(
            title = cleanRegion,
            regionName = cleanRegion,
            x = x,
            y = y,
            z = z,
            isFavorite = false,
            startLocationUri = startUri,
            slurl = slurl,
            destination = SlurlDestination(
                region = cleanRegion,
                x = x,
                y = y,
                z = z,
                gridHost = cleanGridHost,
            ),
        )
    }

    /**
     * Evaluates whether tapping `Connect & Teleport` in the offline hub may immediately launch
     * login, or should instead stop at [LoginScreen] with the destination pre-filled.
     */
    fun canAutoStartLogin(
        isWorking: Boolean,
        grid: Grid,
        tosAccepted: Boolean,
        loginUi: LoginUi,
        biometricDecision: GateDecision,
        isAccountAlreadyUnlocked: Boolean,
        hasUsablePassword: Boolean,
    ): Boolean {
        if (isWorking) return false
        if (grid.kind == DestinationKind.LINKPOINT_WORLD) return false
        val requiresTos = grid.key != Grid.LOCAL.key
        if (requiresTos && !tosAccepted) return false
        if (loginUi is LoginUi.NeedsMfa) return false
        if (biometricDecision.blocksCredentialRelease && !isAccountAlreadyUnlocked) return false
        val passwordOptional = grid.key == Grid.LOCAL.key
        return hasUsablePassword || passwordOptional
    }
}
