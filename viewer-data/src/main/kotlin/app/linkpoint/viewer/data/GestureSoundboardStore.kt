package app.linkpoint.viewer.data

import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

/** Semantic color token for a gesture soundboard tile (resolved against active MaterialTheme). */
enum class GestureTileColor(val wireKey: String) {
    DEFAULT("default"),
    PRIMARY("primary"),
    SECONDARY("secondary"),
    TERTIARY("tertiary"),
    ERROR("error"),
    ;

    companion object {
        fun fromWireKey(raw: String?): GestureTileColor = entries.firstOrNull {
            it.wireKey.equals(raw?.trim(), ignoreCase = true)
        } ?: DEFAULT
    }
}

/** Semantic icon token for a gesture soundboard tile (resolved via LinkpointIcons). */
enum class GestureTileIcon(val wireKey: String) {
    DEFAULT("default"),
    GESTURE_HAND("gesture_hand"),
    SPARKLE("sparkle"),
    FAVORITE("favorite"),
    EMOJI("emoji"),
    MUSIC("music"),
    BOLT("bolt"),
    CHAT("chat"),
    ;

    companion object {
        fun fromWireKey(raw: String?): GestureTileIcon = entries.firstOrNull {
            it.wireKey.equals(raw?.trim(), ignoreCase = true)
        } ?: DEFAULT
    }
}

/** Optional per-gesture tile appearance overrides for the soundboard grid. */
data class GestureTileStyle(
    val color: GestureTileColor = GestureTileColor.DEFAULT,
    val icon: GestureTileIcon = GestureTileIcon.DEFAULT,
) {
    val isDefault: Boolean
        get() = color == GestureTileColor.DEFAULT && icon == GestureTileIcon.DEFAULT
}

/** User-defined soundboard pack/category (e.g., Club, Greeting, RP). */
data class GestureSoundboardPack(
    val id: String,
    val name: String,
    val gestureIds: List<UUID> = emptyList(),
)

/** Per-account persisted gesture soundboard state. */
data class GestureSoundboardState(
    val favoriteIds: List<UUID> = emptyList(),
    val packs: List<GestureSoundboardPack> = emptyList(),
    val tileStyles: Map<UUID, GestureTileStyle> = emptyMap(),
    val recentUsedAtMs: Map<UUID, Long> = emptyMap(),
    val quickStripVisible: Boolean = false,
) {
    val favoriteIdSet: Set<UUID> get() = favoriteIds.toSet()

    fun tileStyleFor(gestureId: UUID): GestureTileStyle = tileStyles[gestureId] ?: GestureTileStyle()
}

@Serializable
private data class GestureTileStyleWire(
    val color: String = GestureTileColor.DEFAULT.wireKey,
    val icon: String = GestureTileIcon.DEFAULT.wireKey,
)

@Serializable
private data class GestureSoundboardPackWire(
    val id: String = "",
    val name: String = "",
    val gestureIds: List<String> = emptyList(),
)

@Serializable
private data class GestureSoundboardSnapshotWire(
    val version: Int = 1,
    val favoriteIds: List<String> = emptyList(),
    val packs: List<GestureSoundboardPackWire> = emptyList(),
    val tileStyles: Map<String, GestureTileStyleWire> = emptyMap(),
    val recentUsedAtMs: Map<String, Long> = emptyMap(),
    val quickStripVisible: Boolean = false,
)

/** Clean-room `kotlinx.serialization.json` codec for [GestureSoundboardStore]. */
object GestureSoundboardCodec {
    private val json = Json {
        ignoreUnknownKeys = true
        encodeDefaults = true
        prettyPrint = false
    }

    fun encode(state: GestureSoundboardState): String {
        val wire = GestureSoundboardSnapshotWire(
            version = 1,
            favoriteIds = state.favoriteIds.map { it.toString() },
            packs = state.packs.map { pack ->
                GestureSoundboardPackWire(
                    id = pack.id,
                    name = pack.name,
                    gestureIds = pack.gestureIds.map { it.toString() },
                )
            },
            tileStyles = state.tileStyles
                .filterValues { !it.isDefault }
                .entries
                .associate { (id, style) ->
                    id.toString() to GestureTileStyleWire(
                        color = style.color.wireKey,
                        icon = style.icon.wireKey,
                    )
                },
            recentUsedAtMs = state.recentUsedAtMs.entries.associate { (id, ts) ->
                id.toString() to ts
            },
            quickStripVisible = state.quickStripVisible,
        )
        return json.encodeToString(wire)
    }

    fun decode(raw: String?): GestureSoundboardState {
        if (raw.isNullOrBlank()) return GestureSoundboardState()
        val wire = runCatching {
            json.decodeFromString<GestureSoundboardSnapshotWire>(raw)
        }.getOrNull() ?: return GestureSoundboardState()

        val favorites = wire.favoriteIds.mapNotNull(::parseUuid).distinct()
        val seenPackIds = HashSet<String>()
        val packs = ArrayList<GestureSoundboardPack>(wire.packs.size)
        for (pack in wire.packs) {
            val cleanId = pack.id.trim().take(GestureSoundboardStore.MAX_PACK_ID_CHARS)
            val cleanName = sanitizePackName(pack.name)
            if (cleanId.isEmpty() || cleanName.isEmpty() || !seenPackIds.add(cleanId)) continue
            val _ = packs.add(
                GestureSoundboardPack(
                    id = cleanId,
                    name = cleanName,
                    gestureIds = pack.gestureIds.mapNotNull(::parseUuid).distinct(),
                ),
            )
        }
        val tileStyles = LinkedHashMap<UUID, GestureTileStyle>()
        for ((rawId, styleWire) in wire.tileStyles) {
            val id = parseUuid(rawId) ?: continue
            val style = GestureTileStyle(
                color = GestureTileColor.fromWireKey(styleWire.color),
                icon = GestureTileIcon.fromWireKey(styleWire.icon),
            )
            if (!style.isDefault) {
                tileStyles[id] = style
            }
        }
        val recent = LinkedHashMap<UUID, Long>()
        for ((rawId, ts) in wire.recentUsedAtMs) {
            val id = parseUuid(rawId) ?: continue
            if (ts > 0L) {
                recent[id] = ts
            }
        }
        return GestureSoundboardState(
            favoriteIds = favorites,
            packs = packs,
            tileStyles = tileStyles,
            recentUsedAtMs = recent,
            quickStripVisible = wire.quickStripVisible,
        )
    }

    internal fun sanitizePackName(raw: String): String = raw
        .replace('\r', ' ')
        .replace('\n', ' ')
        .trim()
        .replace(WHITESPACE_RUN, " ")
        .take(GestureSoundboardStore.MAX_PACK_NAME_CHARS)
        .trim()

    private fun parseUuid(raw: String): UUID? = runCatching { UUID.fromString(raw.trim()) }.getOrNull()

    private val WHITESPACE_RUN = Regex("""\s+""")
}

/**
 * Bounded per-account JSON store persisting gesture soundboard favorites, user-defined packs,
 * optional semantic tile colors/icons, recent usage timestamps, and quick-strip visibility.
 *
 * Disk layout: `<rootDir>/<sanitizedAccountScope>/gesture_soundboard.json`.
 */
class GestureSoundboardStore(
    private val rootDir: File,
    maxFavorites: Int = DEFAULT_MAX_FAVORITES,
    maxPacks: Int = DEFAULT_MAX_PACKS,
    maxGesturesPerPack: Int = DEFAULT_MAX_GESTURES_PER_PACK,
    maxRecentEntries: Int = DEFAULT_MAX_RECENT_ENTRIES,
    maxTileStyles: Int = DEFAULT_MAX_TILE_STYLES,
    override val maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
) : GovernedDiskStore {
    private val lock = Any()
    private val _revision = MutableStateFlow(0L)

    /** Monotonically incremented whenever soundboard preferences change on disk. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    private val effectiveMaxFavorites = maxFavorites.coerceAtLeast(1)
    private val effectiveMaxPacks = maxPacks.coerceAtLeast(1)
    private val effectiveMaxGesturesPerPack = maxGesturesPerPack.coerceAtLeast(1)
    private val effectiveMaxRecent = maxRecentEntries.coerceAtLeast(1)
    private val effectiveMaxTileStyles = maxTileStyles.coerceAtLeast(1)

    fun load(accountScope: String): GestureSoundboardState = synchronized(lock) {
        val file = storeFile(accountScope)
        val resolvedFile = if (file.isFile) {
            file
        } else {
            legacyStoreFile(accountScope).takeIf { it != file && it.isFile }
                ?: return@synchronized GestureSoundboardState()
        }
        val raw = runCatching { resolvedFile.readText(Charsets.UTF_8) }.getOrNull()
        boundState(GestureSoundboardCodec.decode(raw))
    }

    fun toggleFavorite(accountScope: String, gestureId: UUID): GestureSoundboardState = mutate(accountScope) { current ->
        val nextFavorites = if (gestureId in current.favoriteIds) {
            current.favoriteIds.filterNot { it == gestureId }
        } else {
            (listOf(gestureId) + current.favoriteIds).distinct()
        }
        current.copy(favoriteIds = nextFavorites)
    }

    fun setFavorite(accountScope: String, gestureId: UUID, favorite: Boolean): GestureSoundboardState = mutate(accountScope) { current ->
        val nextFavorites = if (favorite) {
            (listOf(gestureId) + current.favoriteIds.filterNot { it == gestureId })
        } else {
            current.favoriteIds.filterNot { it == gestureId }
        }
        current.copy(favoriteIds = nextFavorites)
    }

    fun recordUsage(accountScope: String, gestureId: UUID, usedAtMs: Long): GestureSoundboardState {
        if (usedAtMs <= 0L) return load(accountScope)
        return mutate(accountScope) { current ->
            val updated = LinkedHashMap(current.recentUsedAtMs)
            updated[gestureId] = usedAtMs
            current.copy(recentUsedAtMs = updated)
        }
    }

    fun upsertPack(
        accountScope: String,
        name: String,
        packId: String? = null,
        gestureIds: List<UUID>? = null,
    ): GestureSoundboardState {
        val cleanName = GestureSoundboardCodec.sanitizePackName(name)
        if (cleanName.isEmpty()) return load(accountScope)
        return mutate(accountScope) { current ->
            val existingIndex = if (!packId.isNullOrBlank()) {
                current.packs.indexOfFirst { it.id == packId }
            } else {
                current.packs.indexOfFirst { it.name.equals(cleanName, ignoreCase = true) }
            }
            val nextPacks = current.packs.toMutableList()
            if (existingIndex >= 0) {
                val existing = nextPacks[existingIndex]
                nextPacks[existingIndex] = existing.copy(
                    name = cleanName,
                    gestureIds = (gestureIds ?: existing.gestureIds).distinct(),
                )
            } else {
                val id = packId?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_PACK_ID_CHARS)
                    ?: UUID.randomUUID().toString()
                val _ = nextPacks.add(
                    GestureSoundboardPack(
                        id = id,
                        name = cleanName,
                        gestureIds = gestureIds.orEmpty().distinct(),
                    ),
                )
            }
            current.copy(packs = nextPacks)
        }
    }

    fun deletePack(accountScope: String, packId: String): GestureSoundboardState = mutate(accountScope) { current ->
        current.copy(packs = current.packs.filterNot { it.id == packId })
    }

    fun setGestureInPack(
        accountScope: String,
        packId: String,
        gestureId: UUID,
        included: Boolean,
    ): GestureSoundboardState = mutate(accountScope) { current ->
        val nextPacks = current.packs.map { pack ->
            if (pack.id != packId) {
                pack
            } else {
                val updatedIds = if (included) {
                    (pack.gestureIds + gestureId).distinct()
                } else {
                    pack.gestureIds.filterNot { it == gestureId }
                }
                pack.copy(gestureIds = updatedIds)
            }
        }
        current.copy(packs = nextPacks)
    }

    fun setTileStyle(
        accountScope: String,
        gestureId: UUID,
        style: GestureTileStyle,
    ): GestureSoundboardState = mutate(accountScope) { current ->
        val nextStyles = LinkedHashMap(current.tileStyles)
        if (style.isDefault) {
            val _ = nextStyles.remove(gestureId)
        } else {
            nextStyles[gestureId] = style
        }
        current.copy(tileStyles = nextStyles)
    }

    fun setQuickStripVisible(accountScope: String, visible: Boolean): GestureSoundboardState = mutate(accountScope) { current ->
        current.copy(quickStripVisible = visible)
    }

    /**
     * Prunes deleted or deactivated gesture UUIDs not present in [validGestureIds] from favorites,
     * packs, tile styles, and recent usage timestamps. Skips disk writes when nothing changed.
     */
    fun pruneUnknownGestures(
        accountScope: String,
        validGestureIds: Set<UUID>,
    ): GestureSoundboardState = synchronized(lock) {
        val current = load(accountScope)
        val pruned = GestureSoundboardState(
            favoriteIds = current.favoriteIds.filter { it in validGestureIds },
            packs = current.packs.map { pack ->
                pack.copy(gestureIds = pack.gestureIds.filter { it in validGestureIds })
            },
            tileStyles = current.tileStyles.filterKeys { it in validGestureIds },
            recentUsedAtMs = current.recentUsedAtMs.filterKeys { it in validGestureIds },
            quickStripVisible = current.quickStripVisible,
        )
        if (pruned == current) return@synchronized current
        val bounded = boundState(pruned)
        persistLocked(accountScope, bounded)
        bounded
    }

    fun clearAccount(accountScope: String): Boolean = synchronized(lock) {
        val dir = accountDir(accountScope)
        val legacyDir = legacyAccountDir(accountScope)
        val primaryExisted = dir.exists()
        val primaryDeleted = !primaryExisted || AccountGridStorageHelper.clearAccountDir(rootDir, dir)
        val legacyExisted = legacyDir != dir && legacyDir.exists()
        val legacyDeleted = !legacyExisted || AccountGridStorageHelper.clearAccountDir(rootDir, legacyDir)
        if ((primaryExisted && primaryDeleted) || (legacyExisted && legacyDeleted)) {
            _revision.value += 1L
        }
        primaryDeleted && legacyDeleted
    }

    fun clearGrid(gridCacheKey: String): Int = synchronized(lock) {
        val removed = AccountGridStorageHelper.clearFlatGridDirs(
            rootDir = rootDir,
            gridKey = gridCacheKey,
            rejectBlank = true,
            sanitizeScope = ::sanitizeScope,
        )
        if (removed > 0) {
            _revision.value += 1L
        }
        removed
    }

    /** Total bytes currently occupied by persisted gesture soundboard files across all accounts. */
    override fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid bytes currently occupied by persisted gesture soundboard files grouped by canonical grid key. */
    override fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir, targetFileName = FILE_NAME)
    }

    /**
     * Reclaims at least [bytesToFree] bytes of persisted gesture soundboard state, evicting oldest
     * inactive account directories first before progressively trimming [protectedAccountScope]
     * when additional space is still required. Updates [revision] inside the store lock.
     */
    override fun reclaimBytes(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val result = reclaimBytesLocked(bytesToFree, protectedAccountScope)
            if (result.bytesFreed > 0L) {
                _revision.value += 1L
            }
            result
        }
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        for (child in rootDir.listFiles().orEmpty()) {
            if (!child.isDirectory) continue
            val file = File(child, FILE_NAME)
            if (file.isFile) {
                total += file.length().coerceAtLeast(0L)
            }
        }
        return total
    }

    private fun enforceGlobalByteCapLocked(protectedAccountScope: String): PurgeResult = AccountGridStorageHelper.enforceGlobalByteCap(
        maxTotalBytes = maxTotalBytes,
        currentBytesProvider = ::totalBytesOnDiskLocked,
        reclaim = { overflow -> reclaimBytesLocked(overflow, protectedAccountScope) },
    )

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedAccountScope: String?,
    ): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        val protectedDir = protectedAccountScope?.trim()?.takeIf { it.isNotEmpty() }?.let(::accountDir)
        val inactiveResult = AccountGridStorageHelper.reclaimAccountDirs(
            rootDir = rootDir,
            bytesToFree = bytesToFree,
            protectedDir = protectedDir,
        )
        var filesRemoved = inactiveResult.filesRemoved
        var bytesFreed = inactiveResult.bytesFreed
        val remainingNeeded = bytesToFree - bytesFreed
        if (remainingNeeded > 0L && protectedDir != null) {
            val activeResult = trimAccountDirLocked(protectedDir, remainingNeeded)
            filesRemoved += activeResult.filesRemoved
            bytesFreed += activeResult.bytesFreed
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun trimAccountDirLocked(
        accountDir: File,
        bytesToFree: Long,
    ): PurgeResult {
        val target = File(accountDir, FILE_NAME)
        if (!target.isFile || bytesToFree <= 0L) return PurgeResult()
        val beforeBytes = target.length().coerceAtLeast(0L)
        val raw = runCatching { target.readText(Charsets.UTF_8) }.getOrNull()
        var current = boundState(GestureSoundboardCodec.decode(raw))
        var currentBytes = beforeBytes

        fun writeOrDelete(next: GestureSoundboardState) {
            if (next.favoriteIds.isEmpty() && next.packs.isEmpty() && next.tileStyles.isEmpty() && next.recentUsedAtMs.isEmpty()) {
                val _ = runCatching { target.delete() }
                if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
                    val _ = accountDir.delete()
                }
            } else {
                val encoded = GestureSoundboardCodec.encode(next).toByteArray(Charsets.UTF_8)
                val _ = AccountGridStorageHelper.writeAtomically(target, encoded, fallbackToDirectWrite = true)
            }
            current = next
            currentBytes = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
        }

        if ((beforeBytes - currentBytes) < bytesToFree && current.recentUsedAtMs.isNotEmpty()) {
            writeOrDelete(current.copy(recentUsedAtMs = emptyMap()))
        }
        if ((beforeBytes - currentBytes) < bytesToFree && current.tileStyles.isNotEmpty()) {
            writeOrDelete(current.copy(tileStyles = emptyMap()))
        }
        if ((beforeBytes - currentBytes) < bytesToFree && current.packs.isNotEmpty()) {
            val packs = current.packs.toMutableList()
            while (packs.isNotEmpty() && (beforeBytes - currentBytes) < bytesToFree) {
                val _ = packs.removeAt(packs.lastIndex)
                writeOrDelete(current.copy(packs = packs.toList()))
            }
        }
        if ((beforeBytes - currentBytes) < bytesToFree && current.favoriteIds.isNotEmpty()) {
            val favorites = current.favoriteIds.toMutableList()
            while (favorites.isNotEmpty() && (beforeBytes - currentBytes) < bytesToFree) {
                val _ = favorites.removeAt(favorites.lastIndex)
                writeOrDelete(current.copy(favoriteIds = favorites.toList()))
            }
        }
        if ((beforeBytes - currentBytes) < bytesToFree && target.isFile) {
            val _ = runCatching { target.delete() }
            if (accountDir.isDirectory && accountDir.listFiles()?.isEmpty() == true) {
                val _ = accountDir.delete()
            }
            currentBytes = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
        }
        val freed = (beforeBytes - currentBytes).coerceAtLeast(0L)
        return PurgeResult(filesRemoved = if (freed > 0L) 1 else 0, bytesFreed = freed)
    }

    private fun mutate(
        accountScope: String,
        transform: (GestureSoundboardState) -> GestureSoundboardState,
    ): GestureSoundboardState = synchronized(lock) {
        val current = load(accountScope)
        val next = boundState(transform(current))
        if (next == current) return@synchronized current
        persistLocked(accountScope, next)
        next
    }

    private fun boundState(state: GestureSoundboardState): GestureSoundboardState {
        val favorites = state.favoriteIds.distinct().take(effectiveMaxFavorites)
        val packs = state.packs
            .take(effectiveMaxPacks)
            .map { pack ->
                pack.copy(
                    name = GestureSoundboardCodec.sanitizePackName(pack.name),
                    gestureIds = pack.gestureIds.distinct().take(effectiveMaxGesturesPerPack),
                )
            }
            .filter { it.id.isNotBlank() && it.name.isNotBlank() }

        val recentEntries = state.recentUsedAtMs.entries
            .filter { it.value > 0L }
            .sortedByDescending { it.value }
            .take(effectiveMaxRecent)
            .associate { it.key to it.value }

        val retainedIds = HashSet<UUID>(favorites.size + recentEntries.size + 16).apply {
            val _ = addAll(favorites)
            val _ = addAll(recentEntries.keys)
            for (pack in packs) {
                val _ = addAll(pack.gestureIds)
            }
        }

        val styles = state.tileStyles.entries
            .filter { !it.value.isDefault }
            .sortedByDescending { it.key in retainedIds }
            .take(effectiveMaxTileStyles)
            .associate { it.key to it.value }

        return GestureSoundboardState(
            favoriteIds = favorites,
            packs = packs,
            tileStyles = styles,
            recentUsedAtMs = recentEntries,
            quickStripVisible = state.quickStripVisible,
        )
    }

    private fun persistLocked(accountScope: String, state: GestureSoundboardState) {
        val dir = accountDir(accountScope)
        if (!dir.exists()) {
            val _ = dir.mkdirs()
        }
        val target = File(dir, FILE_NAME)
        val tmp = File(dir, "$FILE_NAME.tmp")
        val payload = GestureSoundboardCodec.encode(state)
        val _ = runCatching {
            tmp.writeText(payload, Charsets.UTF_8)
            if (!tmp.renameTo(target)) {
                target.writeText(payload, Charsets.UTF_8)
                val _ = tmp.delete()
            }
        }
        if (target.isFile) {
            val legacyDir = legacyAccountDir(accountScope)
            if (legacyDir != dir && legacyDir.exists()) {
                val _ = legacyDir.deleteRecursively()
            }
            val _ = enforceGlobalByteCapLocked(protectedAccountScope = accountScope)
        }
        _revision.value += 1L
    }

    private fun accountDir(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    private fun legacyAccountDir(accountScope: String): File = File(rootDir, GridCacheKey.sanitize(accountScope))

    private fun storeFile(accountScope: String): File = File(accountDir(accountScope), FILE_NAME)

    private fun legacyStoreFile(accountScope: String): File = File(legacyAccountDir(accountScope), FILE_NAME)

    companion object {
        const val FILE_NAME: String = "gesture_soundboard.json"
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 2L * 1024L * 1024L
        const val DEFAULT_MAX_FAVORITES: Int = 64
        const val DEFAULT_MAX_PACKS: Int = 16
        const val DEFAULT_MAX_GESTURES_PER_PACK: Int = 64
        const val DEFAULT_MAX_RECENT_ENTRIES: Int = 64
        const val DEFAULT_MAX_TILE_STYLES: Int = 128
        const val MAX_PACK_NAME_CHARS: Int = 32
        const val MAX_PACK_ID_CHARS: Int = 64

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope.ifBlank { "default" })

        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
            return AccountGridStorageHelper.matchesGridDirName(sanitizeScope(accountScope), gridCacheKey, ::sanitizeScope)
        }
    }
}
