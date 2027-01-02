package app.linkpoint.viewer.data

import android.graphics.Bitmap
import android.os.Build
import androidx.core.graphics.scale
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.InventoryFolder
import app.linkpoint.core.net.Messages
import app.linkpoint.core.util.LocaleCollation
import app.linkpoint.viewer.BoundedBitmapDecoder
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * Structured semantic wardrobe facet for manual outfit tagging.
 */
enum class OutfitTagFacet(val key: String) {
    BODY("body"),
    HEAD("head"),
    BRAND("brand"),
    STYLE("style"),
    ;

    companion object {
        fun fromKey(raw: String): OutfitTagFacet? = when (raw.trim().lowercase(Locale.ROOT)) {
            "body" -> BODY
            "head" -> HEAD
            "brand" -> BRAND
            "style" -> STYLE
            else -> null
        }
    }
}

/**
 * Normalized manual wardrobe tag assigned to a saved outfit under a specific [OutfitTagFacet].
 */
data class OutfitTag(
    val facet: OutfitTagFacet,
    val value: String,
) {
    /** Canonical `<facet>:<value>` wire and search form. */
    val formatted: String get() = "${facet.key}:$value"

    /** Case-folded canonical key for deduplication and stable UI test tags. */
    val canonicalKey: String get() = "${facet.key}:${value.lowercase(Locale.ROOT)}"

    /** Case-insensitive match helper against a trimmed search needle. */
    fun matchesQuery(needle: String): Boolean {
        if (needle.isEmpty()) return true
        return value.contains(needle, ignoreCase = true) ||
            facet.key.contains(needle, ignoreCase = true) ||
            formatted.contains(needle, ignoreCase = true)
    }

    /** Case-insensitive equality on facet and normalized value. */
    fun matchesTag(other: OutfitTag): Boolean = facet == other.facet && value.equals(other.value, ignoreCase = true)

    companion object {
        const val MAX_TAGS_PER_OUTFIT = 16
        const val MAX_TAG_LENGTH = 32
        private val WHITESPACE_RUN = Regex("""\s+""")

        /**
         * Normalizes a single tag value (trims, collapses internal whitespace, caps length to
         * [MAX_TAG_LENGTH]) and returns `null` if blank.
         */
        fun normalize(facet: OutfitTagFacet, rawValue: String): OutfitTag? {
            val cleaned = rawValue
                .replace('\r', ' ')
                .replace('\n', ' ')
                .trim()
                .replace(WHITESPACE_RUN, " ")
                .take(MAX_TAG_LENGTH)
                .trim()
            if (cleaned.isEmpty()) return null
            return OutfitTag(facet = facet, value = cleaned)
        }

        /**
         * Normalizes, deduplicates case-insensitively per `(facet, value)`, and bounds [tags]
         * to [MAX_TAGS_PER_OUTFIT] entries.
         */
        fun normalizeList(tags: List<OutfitTag>): List<OutfitTag> {
            if (tags.isEmpty()) return emptyList()
            val out = ArrayList<OutfitTag>(min(tags.size, MAX_TAGS_PER_OUTFIT))
            val seen = HashSet<Pair<OutfitTagFacet, String>>()
            for (tag in tags) {
                if (out.size >= MAX_TAGS_PER_OUTFIT) break
                val normalized = normalize(tag.facet, tag.value) ?: continue
                val key = normalized.facet to normalized.value.lowercase(Locale.ROOT)
                if (seen.add(key)) {
                    out += normalized
                }
            }
            return out
        }
    }
}

/**
 * Compact per-account outfit metadata persisted during connected sessions so offline lookbook
 * browsing can display readable outfit titles, item counts, and semantic tags without live
 * inventory access.
 */
data class CachedOutfitMetadata(
    val folderId: UUID,
    val name: String,
    val itemCount: Int? = null,
    val tags: List<OutfitTag> = emptyList(),
    val dominantColors: List<Int> = emptyList(),
    val wearCount: Int = 0,
    val lastWornAtMs: Long? = null,
)

/**
 * Read-only offline lookbook entry combining cached outfit metadata, pinned status, semantic tags,
 * dominant color swatches, wear history, and local WebP thumbnail availability for a single
 * account scope.
 */
data class OfflineOutfitEntry(
    val folderId: UUID,
    val name: String?,
    val itemCount: Int?,
    val isPinned: Boolean,
    val hasThumbnail: Boolean,
    val hasAppearanceSnapshot: Boolean = false,
    val tags: List<OutfitTag> = emptyList(),
    val dominantColors: List<Int> = emptyList(),
    val wearCount: Int = 0,
    val lastWornAtMs: Long? = null,
)

/**
 * Explicit provenance persisted in `<folderId>.asset_id` describing how the on-disk
 * `<folderId>.webp` thumbnail was created.
 */
sealed interface OutfitThumbnailProvenance {
    /** Cached WebP decoded from a remote Second Life texture asset [assetId]. */
    data class Synced(val assetId: UUID) : OutfitThumbnailProvenance

    /**
     * Device-local preview saved by the resident. [overriddenRemoteAssetId] records the remote
     * texture asset UUID that was active when the local preview was saved (if any) so resolution
     * preserves the local preview while the remote texture stays unchanged and refreshes once the
     * remote texture changes to a different asset.
     */
    data class LocalOverride(val overriddenRemoteAssetId: UUID? = null) : OutfitThumbnailProvenance
}

/** Dependency-free wire codec for persisting per-account [CachedOutfitMetadata] lists in [Prefs]. */
object CachedOutfitMetadataCodec {
    const val MAX_CACHED_OUTFITS = 128

    private fun esc(s: String): String = s.replace("\\", "\\\\").replace("|", "\\p").replace("\r", "").replace("\n", "")

    private fun unesc(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun escTagValue(s: String): String = s
        .replace("\\", "\\\\")
        .replace("|", "\\p")
        .replace(",", "\\c")
        .replace(":", "\\k")
        .replace("\r", "")
        .replace("\n", "")

    private fun unescTagValue(s: String): String {
        val sb = StringBuilder(s.length)
        var i = 0
        while (i < s.length) {
            val ch = s[i]
            if (ch == '\\' && i + 1 < s.length) {
                when (s[i + 1]) {
                    '\\' -> sb.append('\\')
                    'p' -> sb.append('|')
                    'c' -> sb.append(',')
                    'k' -> sb.append(':')
                    else -> sb.append(s[i + 1])
                }
                i += 2
            } else {
                sb.append(ch)
                i++
            }
        }
        return sb.toString()
    }

    private fun encodeTags(tags: List<OutfitTag>): String = OutfitTag.normalizeList(tags)
        .joinToString(",") { tag -> "${tag.facet.key}:${escTagValue(tag.value)}" }

    private fun decodeTags(raw: String?): List<OutfitTag> {
        if (raw.isNullOrBlank()) return emptyList()
        val parsed = ArrayList<OutfitTag>()
        for (token in raw.split(',')) {
            if (token.isBlank()) continue
            val sep = token.indexOf(':')
            if (sep <= 0 || sep >= token.length - 1) continue
            val facet = OutfitTagFacet.fromKey(token.substring(0, sep)) ?: continue
            val value = unescTagValue(token.substring(sep + 1))
            val normalized = OutfitTag.normalize(facet, value) ?: continue
            parsed += normalized
        }
        return OutfitTag.normalizeList(parsed)
    }

    fun encode(entries: List<CachedOutfitMetadata>): String = entries
        .asSequence()
        .mapNotNull(::sanitize)
        .distinctBy { it.folderId }
        .take(MAX_CACHED_OUTFITS)
        .joinToString("\n") { entry ->
            val countStr = entry.itemCount?.coerceAtLeast(0)?.toString().orEmpty()
            val tagsStr = encodeTags(entry.tags)
            val colorsStr = OutfitColorPalette.encodeHexList(entry.dominantColors)
            val wearCountStr = entry.wearCount.takeIf { it > 0 }?.toString().orEmpty()
            val lastWornStr = entry.lastWornAtMs?.takeIf { it > 0L }?.toString().orEmpty()
            when {
                lastWornStr.isNotEmpty() ->
                    "${entry.folderId}|${esc(entry.name)}|$countStr|$tagsStr|$colorsStr|$wearCountStr|$lastWornStr"

                wearCountStr.isNotEmpty() ->
                    "${entry.folderId}|${esc(entry.name)}|$countStr|$tagsStr|$colorsStr|$wearCountStr"

                colorsStr.isNotEmpty() ->
                    "${entry.folderId}|${esc(entry.name)}|$countStr|$tagsStr|$colorsStr"

                tagsStr.isNotEmpty() ->
                    "${entry.folderId}|${esc(entry.name)}|$countStr|$tagsStr"

                else ->
                    "${entry.folderId}|${esc(entry.name)}|$countStr"
            }
        }

    fun decode(raw: String?): List<CachedOutfitMetadata> {
        if (raw.isNullOrBlank()) return emptyList()
        val out = ArrayList<CachedOutfitMetadata>()
        val seen = HashSet<UUID>()
        for (line in raw.lineSequence()) {
            if (line.isBlank()) continue
            val parts = line.split('|')
            if (parts.size < 2) continue
            val folderId = runCatching { UUID.fromString(parts[0].trim()) }.getOrNull() ?: continue
            val name = unesc(parts[1]).trim()
            val itemCount = parts.getOrNull(2)?.trim()?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.coerceAtLeast(0)
            val tags = decodeTags(parts.getOrNull(3))
            val dominantColors = OutfitColorPalette.decodeHexList(parts.getOrNull(4))
            val wearCount = parts.getOrNull(5)?.trim()?.takeIf { it.isNotEmpty() }?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            val lastWornAtMs = parts.getOrNull(6)?.trim()?.takeIf { it.isNotEmpty() }?.toLongOrNull()?.takeIf { it > 0L }
            val sanitized = sanitize(
                CachedOutfitMetadata(
                    folderId = folderId,
                    name = name,
                    itemCount = itemCount,
                    tags = tags,
                    dominantColors = dominantColors,
                    wearCount = wearCount,
                    lastWornAtMs = lastWornAtMs,
                ),
            ) ?: continue
            if (seen.add(sanitized.folderId)) {
                out += sanitized
                if (out.size >= MAX_CACHED_OUTFITS) break
            }
        }
        return out
    }

    private fun sanitize(entry: CachedOutfitMetadata): CachedOutfitMetadata? {
        val cleanName = entry.name.trim()
        if (cleanName.isEmpty()) return null
        if (entry.folderId.mostSignificantBits == 0L && entry.folderId.leastSignificantBits == 0L) return null
        return CachedOutfitMetadata(
            folderId = entry.folderId,
            name = cleanName,
            itemCount = entry.itemCount?.coerceAtLeast(0),
            tags = OutfitTag.normalizeList(entry.tags),
            dominantColors = OutfitColorPalette.normalizeSwatches(entry.dominantColors),
            wearCount = entry.wearCount.coerceAtLeast(0),
            lastWornAtMs = entry.lastWornAtMs?.takeIf { it > 0L },
        )
    }
}

/**
 * Per-account store for outfit lookbook metadata:
 * - Pinned favorite outfit folder UUIDs stored in [Prefs] under `outfit_pinned_v1_<accountScope>`.
 * - Cropped local WebP portrait thumbnails (`<= 256x320` px) stored under app-private storage
 *   at `<rootDir>/<sanitizedAccountScope>/<folderId>.webp`.
 *
 * Every read, write, and cleanup call is scoped by a canonical account key produced via
 * [Prefs.canonicalAccountScope], guaranteeing strict multi-account and multi-grid isolation.
 */
class OutfitLookbookStore(
    private val rootDir: File,
    private val prefs: Prefs,
    maxTotalBytes: Long = DeviceTierDefaults.DEFAULT_OUTFIT_LOOKBOOK_MAX_BYTES,
    maxFilesPerAccount: Int = DeviceTierDefaults.DEFAULT_OUTFIT_LOOKBOOK_MAX_FILES_PER_ACCOUNT,
) {
    /**
     * Snapshot of clear-epoch counters captured before an asynchronous write is dispatched.
     * Passing this token back to [saveAppearanceSnapshot] or [syncOutfitMetadataPreservingTags]
     * ensures a queued write never recreates directories or metadata deleted by [clearAccount],
     * [clearGrid], or [clearAllGrids].
     */
    data class WriteEpoch(
        val globalEpoch: Long,
        val gridEpoch: Long,
        val accountEpoch: Long,
    )

    private data class ScopeKey(
        val accountKey: String,
        val gridKey: String,
    )

    private val lock = Any()
    private var globalClearEpoch: Long = 0L
    private val gridClearEpochs = HashMap<String, Long>()
    private val accountClearEpochs = HashMap<String, Long>()

    /** Capture the current clear-epoch token for [accountScope] before dispatching async IO. */
    fun currentWriteEpoch(accountScope: String): WriteEpoch {
        val key = resolveScopeKey(accountScope)
        return synchronized(lock) {
            WriteEpoch(
                globalEpoch = globalClearEpoch,
                gridEpoch = gridClearEpochs[key.gridKey] ?: 0L,
                accountEpoch = accountClearEpochs[key.accountKey] ?: 0L,
            )
        }
    }

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    @Volatile
    private var effectiveMaxFilesPerAccount: Int = maxFilesPerAccount.coerceAtLeast(0)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes
    val maxFilesPerAccount: Int get() = effectiveMaxFilesPerAccount

    /**
     * Updates the global byte ceiling and per-account thumbnail file cap in place and immediately
     * enforces both limits across all stored account directories.
     */
    fun updateLimits(
        maxTotalBytes: Long,
        maxFilesPerAccount: Int,
    ) {
        val clampedBytes = maxTotalBytes.coerceAtLeast(0L)
        val clampedFiles = maxFilesPerAccount.coerceAtLeast(0)
        synchronized(lock) {
            effectiveMaxTotalBytes = clampedBytes
            effectiveMaxFilesPerAccount = clampedFiles
            enforceLimitsLocked(targetAccountDir = null, protectedFile = null)
        }
    }

    /** Total bytes currently occupied by persisted `.webp` thumbnails and `.appearance.json` snapshots across all accounts. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        collectAllManagedFilesLocked().sumOf { it.sizeBytes }
    }

    /**
     * Per-grid bytes currently occupied by persisted lookbook files, grouping
     * `<safeGrid>` and `<safeGrid>_<accountHash>` directories by canonical grid scope.
     */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        AccountGridStorageHelper.perFlatGridBytesOnDisk(rootDir) { dir ->
            collectManagedFilesInAccountDirLocked(dir).sumOf { it.sizeBytes }
        }
    }

    /**
     * Reclaims up to [bytesToFree] bytes of cached lookbook thumbnails and appearance snapshots,
     * evicting oldest unpinned files first and preserving pinned favorites longest.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            val candidates = collectAllManagedFilesLocked().sortedWith(EVICTION_COMPARATOR)
            if (candidates.isEmpty()) return@synchronized PurgeResult()
            var filesRemoved = 0
            var bytesFreed = 0L
            for (entry in candidates) {
                if (bytesFreed >= bytesToFree) break
                if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                    if (entry.kind == ManagedFileKind.THUMBNAIL) {
                        deleteSidecarForWebp(entry.file)
                    }
                    filesRemoved++
                    bytesFreed += entry.sizeBytes
                    pruneEmptyAccountDirLocked(entry.file.parentFile, protectedDir = null)
                }
            }
            PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }
    }
    fun accountDirectory(accountScope: String): File = File(rootDir, sanitizeScope(accountScope))

    fun thumbnailFile(
        accountScope: String,
        folderId: UUID,
    ): File = File(accountDirectory(accountScope), "$folderId.webp")

    fun thumbnailAssetIdFile(
        accountScope: String,
        folderId: UUID,
    ): File = File(accountDirectory(accountScope), "$folderId.asset_id")

    fun appearanceSnapshotFile(
        accountScope: String,
        folderId: UUID,
    ): File = File(accountDirectory(accountScope), "$folderId$APPEARANCE_SNAPSHOT_SUFFIX")

    fun hasAppearanceSnapshot(
        accountScope: String,
        folderId: UUID,
    ): Boolean = appearanceSnapshotFile(accountScope, folderId).isFile

    /**
     * Atomically persists [snapshot] under [accountScope] and enforces per-account and global
     * lookbook storage caps. Rejects stale writes whose [expectedEpoch] predates a
     * [clearAccount], [clearGrid], or [clearAllGrids] call.
     */
    fun saveAppearanceSnapshot(
        accountScope: String,
        snapshot: OutfitAppearanceSnapshot,
        expectedEpoch: WriteEpoch? = null,
    ): Boolean {
        val encoded = OutfitAppearanceSnapshotCodec.encode(snapshot).toByteArray(Charsets.UTF_8)
        if (encoded.isEmpty()) return false
        val key = resolveScopeKey(accountScope)
        return synchronized(lock) {
            if (!isWriteEpochCurrentLocked(key, expectedEpoch)) return@synchronized false
            val dir = File(rootDir, key.accountKey)
            if (!dir.exists() && !dir.mkdirs()) return@synchronized false
            val target = File(dir, "${snapshot.folderId}$APPEARANCE_SNAPSHOT_SUFFIX")
            val tmp = File(dir, "${snapshot.folderId}$APPEARANCE_SNAPSHOT_SUFFIX.tmp")
            val written = runCatching {
                tmp.writeBytes(encoded)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(encoded)
                    val _ = tmp.delete()
                }
                true
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
            if (written) {
                enforceLimitsLocked(targetAccountDir = dir, protectedFile = target)
            }
            written
        }
    }

    /** Loads the persisted [OutfitAppearanceSnapshot] for ([accountScope], [folderId]), or `null`. */
    fun loadAppearanceSnapshot(
        accountScope: String,
        folderId: UUID,
    ): OutfitAppearanceSnapshot? {
        val file = appearanceSnapshotFile(accountScope, folderId)
        if (!file.isFile) return null
        val raw = runCatching { file.readText(Charsets.UTF_8) }.getOrNull() ?: return null
        return OutfitAppearanceSnapshotCodec.decode(raw)
    }

    /** Deletes the persisted [OutfitAppearanceSnapshot] for ([accountScope], [folderId]), if present. */
    fun deleteAppearanceSnapshot(
        accountScope: String,
        folderId: UUID,
    ): Boolean = synchronized(lock) {
        val file = appearanceSnapshotFile(accountScope, folderId)
        val deleted = if (file.exists()) file.delete() else false
        if (deleted) {
            pruneEmptyAccountDirLocked(file.parentFile, protectedDir = null)
        }
        deleted
    }

    /** Returns folder UUIDs for all persisted appearance snapshots currently stored under [accountScope]. */
    fun listAppearanceSnapshotFolderIds(accountScope: String): Set<UUID> {
        val dir = accountDirectory(accountScope)
        if (!dir.isDirectory) return emptySet()
        val files = dir.listFiles() ?: return emptySet()
        val ids = LinkedHashSet<UUID>()
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (!name.endsWith(APPEARANCE_SNAPSHOT_SUFFIX, ignoreCase = true)) continue
            val stem = name.dropLast(APPEARANCE_SNAPSHOT_SUFFIX.length)
            runCatching { UUID.fromString(stem) }.getOrNull()
                ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                ?.let { ids.add(it) }
        }
        return ids
    }

    fun hasThumbnail(
        accountScope: String,
        folderId: UUID,
    ): Boolean = thumbnailFile(accountScope, folderId).isFile

    /** Returns the recorded provenance for ([accountScope], [folderId]), or `null` when no sidecar exists (legacy local preview). */
    fun loadThumbnailProvenance(
        accountScope: String,
        folderId: UUID,
    ): OutfitThumbnailProvenance? {
        val file = thumbnailAssetIdFile(accountScope, folderId)
        if (!file.isFile) return null
        val raw = runCatching { file.readText() }.getOrNull() ?: return null
        return parseThumbnailProvenance(raw)
    }

    /** Returns the remote Second Life texture asset UUID currently cached as synced for ([accountScope], [folderId]), if any. */
    fun loadSyncedThumbnailAssetId(
        accountScope: String,
        folderId: UUID,
    ): UUID? = (loadThumbnailProvenance(accountScope, folderId) as? OutfitThumbnailProvenance.Synced)?.assetId

    /**
     * Downscales [source] to at most [MAX_THUMB_WIDTH] x [MAX_THUMB_HEIGHT] pixels, encodes as
     * WebP, and writes it atomically for ([accountScope], [folderId]) as a local-only preview,
     * recording [overriddenRemoteAssetId] in the provenance sidecar so recomposition preserves
     * the local preview while that remote texture remains unchanged.
     */
    fun saveThumbnail(
        accountScope: String,
        folderId: UUID,
        source: Bitmap,
        overriddenRemoteAssetId: UUID? = null,
        fallbackName: String? = null,
    ): Boolean {
        val extractedColors = saveEncodedThumbnailExtractingColors(accountScope, folderId, source) ?: return false
        val normalizedRemoteId = overriddenRemoteAssetId?.takeUnless { it == Messages.NULL_UUID }
        writeProvenanceSidecar(
            accountScope = accountScope,
            folderId = folderId,
            provenance = OutfitThumbnailProvenance.LocalOverride(normalizedRemoteId),
        )
        if (extractedColors.isNotEmpty()) {
            val _ = saveOutfitDominantColors(
                accountScope = accountScope,
                folderId = folderId,
                colors = extractedColors,
                fallbackName = fallbackName,
            )
        }
        return true
    }

    /**
     * Downscales [source] to at most [MAX_THUMB_WIDTH] x [MAX_THUMB_HEIGHT] pixels, encodes as
     * WebP, extracts up to five dominant sRGB swatches, and records [assetId] so future loads can
     * reuse the local WebP cache offline and automatically refresh when the server's
     * `thumbnail.asset_id` changes.
     */
    fun saveSyncedThumbnail(
        accountScope: String,
        folderId: UUID,
        assetId: UUID,
        source: Bitmap,
        fallbackName: String? = null,
    ): Boolean {
        val extractedColors = saveEncodedThumbnailExtractingColors(accountScope, folderId, source) ?: return false
        writeProvenanceSidecar(
            accountScope = accountScope,
            folderId = folderId,
            provenance = OutfitThumbnailProvenance.Synced(assetId),
        )
        if (extractedColors.isNotEmpty()) {
            val _ = saveOutfitDominantColors(
                accountScope = accountScope,
                folderId = folderId,
                colors = extractedColors,
                fallbackName = fallbackName,
            )
        }
        return true
    }

    private fun writeProvenanceSidecar(
        accountScope: String,
        folderId: UUID,
        provenance: OutfitThumbnailProvenance,
    ) {
        synchronized(lock) {
            val _ = runCatching {
                val sidecar = thumbnailAssetIdFile(accountScope, folderId)
                sidecar.writeText(formatThumbnailProvenance(provenance))
            }
        }
    }

    private fun deleteSidecarForWebp(webpFile: File) {
        val name = webpFile.name
        if (!name.endsWith(".webp", ignoreCase = true)) return
        val sidecar = File(webpFile.parentFile, "${name.dropLast(5)}.asset_id")
        if (sidecar.exists()) {
            val _ = runCatching { sidecar.delete() }
        }
    }

    private fun saveEncodedThumbnailExtractingColors(
        accountScope: String,
        folderId: UUID,
        source: Bitmap,
    ): List<Int>? {
        if (source.isRecycled || source.width <= 0 || source.height <= 0) return null
        val scaled = downscaleThumbnail(source)
        val (encoded, colors) = try {
            val webp = encodeWebp(scaled)
            val swatches = if (webp.isNotEmpty()) {
                OutfitColorPalette.extractDominantSwatches(scaled)
            } else {
                emptyList()
            }
            webp to swatches
        } finally {
            if (scaled !== source && !scaled.isRecycled) {
                scaled.recycle()
            }
        }
        if (encoded.isEmpty()) return null
        return if (saveThumbnailBytes(accountScope, folderId, encoded)) colors else null
    }

    fun saveThumbnailBytes(
        accountScope: String,
        folderId: UUID,
        bytes: ByteArray,
    ): Boolean {
        if (bytes.isEmpty()) return false
        return synchronized(lock) {
            val dir = accountDirectory(accountScope)
            if (!dir.exists() && !dir.mkdirs()) return@synchronized false
            val target = File(dir, "$folderId.webp")
            val tmp = File(dir, "$folderId.webp.tmp")
            val written = runCatching {
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(target)) {
                    target.writeBytes(bytes)
                    val _ = tmp.delete()
                }
                true
            }.getOrElse {
                val _ = tmp.delete()
                false
            }
            if (written) {
                enforceLimitsLocked(targetAccountDir = dir, protectedFile = target)
            }
            written
        }
    }

    fun loadThumbnailBytes(
        accountScope: String,
        folderId: UUID,
    ): ByteArray? {
        val file = thumbnailFile(accountScope, folderId)
        if (!file.isFile) return null
        return runCatching { file.readBytes() }.getOrNull()?.takeIf { it.isNotEmpty() }
    }

    fun loadThumbnailBitmap(
        accountScope: String,
        folderId: UUID,
    ): Bitmap? {
        val file = thumbnailFile(accountScope, folderId)
        if (!file.isFile) return null
        return BoundedBitmapDecoder.decodeFile(
            file = file,
            maxWidthPx = MAX_THUMB_WIDTH,
            maxHeightPx = MAX_THUMB_HEIGHT,
        )
    }

    fun deleteThumbnail(
        accountScope: String,
        folderId: UUID,
    ): Boolean {
        val sidecar = thumbnailAssetIdFile(accountScope, folderId)
        if (sidecar.exists()) {
            val _ = sidecar.delete()
        }
        val file = thumbnailFile(accountScope, folderId)
        return if (file.exists()) file.delete() else false
    }

    fun loadPinnedIds(accountScope: String): Set<UUID> = prefs.loadPinnedOutfitIds(sanitizeScope(accountScope))

    fun togglePinned(
        accountScope: String,
        folderId: UUID,
    ): Set<UUID> {
        val scope = sanitizeScope(accountScope)
        val current = prefs.loadPinnedOutfitIds(scope)
        val updated = if (folderId in current) current - folderId else current + folderId
        prefs.savePinnedOutfitIds(scope, updated)
        return updated
    }

    fun setPinned(
        accountScope: String,
        folderId: UUID,
        pinned: Boolean,
    ): Set<UUID> {
        val scope = sanitizeScope(accountScope)
        val current = prefs.loadPinnedOutfitIds(scope)
        val updated = if (pinned) current + folderId else current - folderId
        prefs.savePinnedOutfitIds(scope, updated)
        return updated
    }

    fun removePinned(
        accountScope: String,
        folderId: UUID,
    ): Set<UUID> {
        val scope = sanitizeScope(accountScope)
        val current = prefs.loadPinnedOutfitIds(scope)
        if (folderId !in current) return current
        val updated = current - folderId
        prefs.savePinnedOutfitIds(scope, updated)
        return updated
    }

    fun loadOutfitMetadata(accountScope: String): List<CachedOutfitMetadata> = prefs.loadCachedOutfitMetadata(sanitizeScope(accountScope))

    fun saveOutfitMetadata(
        accountScope: String,
        entries: List<CachedOutfitMetadata>,
    ) {
        prefs.saveCachedOutfitMetadata(sanitizeScope(accountScope), entries)
    }

    /**
     * Synchronizes live inventory outfit [entries] into [Prefs] while preserving any existing
     * user-authored [OutfitTag]s, dominant color palettes, and wear history stored for matching
     * outfit folder IDs.
     *
     * When [pruneMissing] is `false` (for example, while one or more organizing category folders
     * under `My Outfits` have not been loaded yet), previously cached entries absent from [entries]
     * are retained unless their folder ID appears in [excludedFolderIds].
     *
     * Rejects stale writes whose [expectedEpoch] predates a [clearAccount], [clearGrid], or
     * [clearAllGrids] call without mutating [Prefs].
     */
    fun syncOutfitMetadataPreservingTags(
        accountScope: String,
        entries: List<CachedOutfitMetadata>,
        expectedEpoch: WriteEpoch? = null,
        pruneMissing: Boolean = true,
        excludedFolderIds: Set<UUID> = emptySet(),
    ): List<CachedOutfitMetadata> = syncOutfitMetadataPreservingTagsOrNull(
        accountScope = accountScope,
        entries = entries,
        expectedEpoch = expectedEpoch,
        pruneMissing = pruneMissing,
        excludedFolderIds = excludedFolderIds,
    ).orEmpty()

    /**
     * Synchronizes live inventory outfit [entries] into [Prefs] while preserving any existing
     * user-authored [OutfitTag]s, dominant color palettes, and wear history stored for matching
     * outfit folder IDs.
     *
     * When [pruneMissing] is `false`, previously cached outfit entries not present in [entries]
     * are retained unless their folder ID is listed in [excludedFolderIds] (such as known
     * organizing category folders). When [pruneMissing] is `true`, missing entries are pruned.
     *
     * Returns `null` without mutating [Prefs] when [expectedEpoch] predates a [clearAccount],
     * [clearGrid], or [clearAllGrids] call.
     */
    fun syncOutfitMetadataPreservingTagsOrNull(
        accountScope: String,
        entries: List<CachedOutfitMetadata>,
        expectedEpoch: WriteEpoch? = null,
        pruneMissing: Boolean = true,
        excludedFolderIds: Set<UUID> = emptySet(),
    ): List<CachedOutfitMetadata>? {
        val key = resolveScopeKey(accountScope)
        return synchronized(lock) {
            if (!isWriteEpochCurrentLocked(key, expectedEpoch)) return@synchronized null
            val existingList = prefs.loadCachedOutfitMetadata(key.accountKey)
            val existingById = existingList.associateBy { it.folderId }
            val mergedIncoming = ArrayList<CachedOutfitMetadata>(entries.size)
            val incomingIds = HashSet<UUID>(entries.size)
            for (entry in entries) {
                if (entry.folderId in excludedFolderIds) continue
                if (!incomingIds.add(entry.folderId)) continue
                val prev = existingById[entry.folderId]
                val tags = if (entry.tags.isNotEmpty()) {
                    OutfitTag.normalizeList(entry.tags)
                } else {
                    prev?.tags.orEmpty()
                }
                val colors = if (entry.dominantColors.isNotEmpty()) {
                    OutfitColorPalette.normalizeSwatches(entry.dominantColors)
                } else {
                    prev?.dominantColors.orEmpty()
                }
                val wearCount = maxOf(entry.wearCount.coerceAtLeast(0), prev?.wearCount ?: 0)
                val lastWornAtMs = listOfNotNull(entry.lastWornAtMs, prev?.lastWornAtMs)
                    .filter { it > 0L }
                    .maxOrNull()
                val itemCount = entry.itemCount ?: prev?.itemCount
                val _ = mergedIncoming.add(
                    entry.copy(
                        itemCount = itemCount,
                        tags = tags,
                        dominantColors = colors,
                        wearCount = wearCount,
                        lastWornAtMs = lastWornAtMs,
                    ),
                )
            }
            val merged = if (pruneMissing) {
                mergedIncoming
            } else {
                val retained = existingList.filter { prev ->
                    prev.folderId !in incomingIds && prev.folderId !in excludedFolderIds
                }
                if (retained.isEmpty()) mergedIncoming else mergedIncoming + retained
            }
            prefs.saveCachedOutfitMetadata(key.accountKey, merged)
            merged
        }
    }

    /** Loads all persisted outfit dominant color palettes keyed by outfit folder UUID for [accountScope]. */
    fun loadOutfitDominantColors(accountScope: String): Map<UUID, List<Int>> {
        val scope = sanitizeScope(accountScope)
        val out = LinkedHashMap<UUID, List<Int>>()
        for (meta in prefs.loadCachedOutfitMetadata(scope)) {
            if (meta.dominantColors.isNotEmpty()) {
                out[meta.folderId] = meta.dominantColors
            }
        }
        return out
    }

    /**
     * Persists up to [OutfitColorPalette.MAX_SWATCHES] dominant ARGB swatches for [folderId] under
     * [accountScope], preserving its cached name, item count, tags, and wear history.
     */
    fun saveOutfitDominantColors(
        accountScope: String,
        folderId: UUID,
        colors: List<Int>,
        fallbackName: String? = null,
    ): List<Int> {
        val scope = sanitizeScope(accountScope)
        val normalized = OutfitColorPalette.normalizeSwatches(colors)
        synchronized(lock) {
            val existing = prefs.loadCachedOutfitMetadata(scope).toMutableList()
            val idx = existing.indexOfFirst { it.folderId == folderId }
            if (idx >= 0) {
                existing[idx] = existing[idx].copy(dominantColors = normalized)
                prefs.saveCachedOutfitMetadata(scope, existing)
            } else {
                val cleanName = fallbackName?.trim().orEmpty()
                if (cleanName.isNotEmpty() && normalized.isNotEmpty()) {
                    existing.add(
                        CachedOutfitMetadata(
                            folderId = folderId,
                            name = cleanName,
                            itemCount = null,
                            dominantColors = normalized,
                        ),
                    )
                    prefs.saveCachedOutfitMetadata(scope, existing)
                }
            }
        }
        return normalized
    }

    /** Loads all persisted outfit wear history entries keyed by outfit folder UUID for [accountScope]. */
    fun loadOutfitWearHistory(accountScope: String): Map<UUID, OutfitWearHistory> {
        val scope = sanitizeScope(accountScope)
        val out = LinkedHashMap<UUID, OutfitWearHistory>()
        for (meta in prefs.loadCachedOutfitMetadata(scope)) {
            if (meta.wearCount > 0 || (meta.lastWornAtMs != null && meta.lastWornAtMs > 0L)) {
                out[meta.folderId] = OutfitWearHistory(
                    wearCount = meta.wearCount,
                    lastWornAtMs = meta.lastWornAtMs,
                )
            }
        }
        return out
    }

    /**
     * Increments the persisted wear count and updates `lastWornAtMs` for [folderId] under
     * [accountScope], preserving existing tags and dominant color palettes.
     */
    fun recordOutfitWear(
        accountScope: String,
        folderId: UUID,
        fallbackName: String? = null,
        wornAtMs: Long = System.currentTimeMillis(),
    ): OutfitWearHistory {
        val scope = sanitizeScope(accountScope)
        val timestamp = wornAtMs.coerceAtLeast(1L)
        return synchronized(lock) {
            val existing = prefs.loadCachedOutfitMetadata(scope).toMutableList()
            val idx = existing.indexOfFirst { it.folderId == folderId }
            if (idx >= 0) {
                val current = existing[idx]
                val updatedCount = (current.wearCount.coerceAtLeast(0) + 1)
                val updatedLastWorn = maxOf(current.lastWornAtMs ?: 0L, timestamp)
                existing[idx] = current.copy(
                    wearCount = updatedCount,
                    lastWornAtMs = updatedLastWorn,
                )
                prefs.saveCachedOutfitMetadata(scope, existing)
                OutfitWearHistory(wearCount = updatedCount, lastWornAtMs = updatedLastWorn)
            } else {
                val cleanName = fallbackName?.trim().orEmpty()
                if (cleanName.isNotEmpty()) {
                    existing.add(
                        CachedOutfitMetadata(
                            folderId = folderId,
                            name = cleanName,
                            itemCount = null,
                            wearCount = 1,
                            lastWornAtMs = timestamp,
                        ),
                    )
                    prefs.saveCachedOutfitMetadata(scope, existing)
                }
                OutfitWearHistory(wearCount = 1, lastWornAtMs = timestamp)
            }
        }
    }

    /** Loads all persisted outfit tags keyed by outfit folder UUID for [accountScope]. */
    fun loadOutfitTags(accountScope: String): Map<UUID, List<OutfitTag>> {
        val scope = sanitizeScope(accountScope)
        val out = LinkedHashMap<UUID, List<OutfitTag>>()
        for (meta in prefs.loadCachedOutfitMetadata(scope)) {
            if (meta.tags.isNotEmpty()) {
                out[meta.folderId] = meta.tags
            }
        }
        return out
    }

    /**
     * Replaces the manual semantic [tags] for [folderId] under [accountScope], preserving its
     * cached outfit name and item count (or creating a metadata entry using [fallbackName] if
     * not yet cached). Returns the normalized persisted tag list.
     */
    fun saveOutfitTags(
        accountScope: String,
        folderId: UUID,
        tags: List<OutfitTag>,
        fallbackName: String? = null,
    ): List<OutfitTag> {
        val scope = sanitizeScope(accountScope)
        val normalized = OutfitTag.normalizeList(tags)
        val existing = prefs.loadCachedOutfitMetadata(scope).toMutableList()
        val idx = existing.indexOfFirst { it.folderId == folderId }
        if (idx >= 0) {
            existing[idx] = existing[idx].copy(tags = normalized)
            prefs.saveCachedOutfitMetadata(scope, existing)
        } else {
            val cleanName = fallbackName?.trim().orEmpty()
            if (cleanName.isNotEmpty()) {
                existing.add(
                    CachedOutfitMetadata(
                        folderId = folderId,
                        name = cleanName,
                        itemCount = null,
                        tags = normalized,
                    ),
                )
                prefs.saveCachedOutfitMetadata(scope, existing)
            }
        }
        return normalized
    }

    /** Returns folder UUIDs for all local WebP thumbnail files currently stored under [accountScope]. */
    fun listThumbnailFolderIds(accountScope: String): Set<UUID> {
        val dir = accountDirectory(accountScope)
        if (!dir.isDirectory) return emptySet()
        val files = dir.listFiles() ?: return emptySet()
        val ids = LinkedHashSet<UUID>()
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            if (!name.endsWith(".webp", ignoreCase = true)) continue
            val stem = name.dropLast(5)
            runCatching { UUID.fromString(stem) }.getOrNull()
                ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
                ?.let { ids.add(it) }
        }
        return ids
    }

    /** Returns `true` if [accountScope] has any local outfit thumbnail, snapshot, pinned ID, or metadata entry. */
    fun hasAnyOfflineOutfits(accountScope: String): Boolean {
        val scope = sanitizeScope(accountScope)
        if (prefs.loadPinnedOutfitIds(scope).isNotEmpty()) return true
        if (prefs.loadCachedOutfitMetadata(scope).isNotEmpty()) return true
        if (listThumbnailFolderIds(scope).isNotEmpty()) return true
        return listAppearanceSnapshotFolderIds(scope).isNotEmpty()
    }

    /**
     * Loads read-only offline outfit entries for [accountScope] combining cached metadata, pinned
     * status, local WebP thumbnails, and persisted appearance snapshots, sorted with pinned
     * favorites first.
     */
    fun loadOfflineOutfits(
        accountScope: String,
        locale: Locale = Locale.getDefault(),
    ): List<OfflineOutfitEntry> {
        val scope = sanitizeScope(accountScope)
        val pinnedIds = prefs.loadPinnedOutfitIds(scope)
        val metadataList = prefs.loadCachedOutfitMetadata(scope)
        val metadataById = metadataList.associateBy { it.folderId }
        val thumbnailIds = listThumbnailFolderIds(scope)
        val snapshotIds = listAppearanceSnapshotFolderIds(scope)
        val allIds = LinkedHashSet<UUID>()
        allIds.addAll(metadataById.keys)
        allIds.addAll(thumbnailIds)
        allIds.addAll(snapshotIds)
        allIds.addAll(pinnedIds)
        if (allIds.isEmpty()) return emptyList()
        val entries = allIds.map { id ->
            val meta = metadataById[id]
            OfflineOutfitEntry(
                folderId = id,
                name = meta?.name,
                itemCount = meta?.itemCount,
                isPinned = id in pinnedIds,
                hasThumbnail = id in thumbnailIds,
                hasAppearanceSnapshot = id in snapshotIds,
                tags = meta?.tags.orEmpty(),
                dominantColors = meta?.dominantColors.orEmpty(),
                wearCount = meta?.wearCount ?: 0,
                lastWornAtMs = meta?.lastWornAtMs,
            )
        }
        return sortOfflineOutfitsWithPinnedFirst(entries, locale = locale)
    }

    /** Deletes the thumbnail file, appearance snapshot, pinned favorite entry, and cached metadata for [folderId]. */
    fun deleteOutfit(
        accountScope: String,
        folderId: UUID,
    ): Set<UUID> = deleteOutfits(accountScope, setOf(folderId))

    /**
     * Deletes thumbnail files, sidecar files, appearance snapshots, cached metadata entries,
     * and pinned favorite entries for all [folderIds] in a single batched persistence pass.
     */
    fun deleteOutfits(
        accountScope: String,
        folderIds: Collection<UUID>,
    ): Set<UUID> {
        val scope = sanitizeScope(accountScope)
        val targetIds = if (folderIds is Set<UUID>) folderIds else folderIds.toSet()
        if (targetIds.isEmpty()) {
            return prefs.loadPinnedOutfitIds(scope)
        }
        synchronized(lock) {
            var accountDir: File? = null
            var deletedAnyFile = false
            for (folderId in targetIds) {
                val sidecar = thumbnailAssetIdFile(scope, folderId)
                if (sidecar.exists() && sidecar.delete()) {
                    deletedAnyFile = true
                    accountDir = sidecar.parentFile
                }
                val thumb = thumbnailFile(scope, folderId)
                if (thumb.exists() && thumb.delete()) {
                    deletedAnyFile = true
                    accountDir = thumb.parentFile
                }
                val snapshot = appearanceSnapshotFile(scope, folderId)
                if (snapshot.exists() && snapshot.delete()) {
                    deletedAnyFile = true
                    accountDir = snapshot.parentFile
                }
            }
            if (deletedAnyFile) {
                pruneEmptyAccountDirLocked(accountDir, protectedDir = null)
            }
        }
        val existingMeta = prefs.loadCachedOutfitMetadata(scope)
        val filteredMeta = existingMeta.filterNot { it.folderId in targetIds }
        if (filteredMeta.size != existingMeta.size) {
            prefs.saveCachedOutfitMetadata(scope, filteredMeta)
        }
        val currentPinned = prefs.loadPinnedOutfitIds(scope)
        val updatedPinned = currentPinned - targetIds
        if (updatedPinned.size != currentPinned.size) {
            prefs.savePinnedOutfitIds(scope, updatedPinned)
        }
        return updatedPinned
    }

    /** Deletes all thumbnail files, pinned favorite keys, and cached metadata for [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val key = resolveScopeKey(accountScope)
        return synchronized(lock) {
            accountClearEpochs[key.accountKey] = (accountClearEpochs[key.accountKey] ?: 0L) + 1L
            prefs.clearPinnedOutfitIds(key.accountKey)
            prefs.clearCachedOutfitMetadata(key.accountKey)
            AccountGridStorageHelper.clearAccountDir(rootDir, File(rootDir, key.accountKey))
        }
    }

    /**
     * Deletes all thumbnail directories belonging to accounts on [gridScope] (matching either
     * `<safeGridScope>` or `<safeGridScope>_<accountHash>`).
     */
    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val canonicalGrid = GridCacheKey.sanitize(gridScope)
        return synchronized(lock) {
            gridClearEpochs[canonicalGrid] = (gridClearEpochs[canonicalGrid] ?: 0L) + 1L
            AccountGridStorageHelper.clearFlatGridDirs(
                rootDir = rootDir,
                gridKey = gridScope,
                rejectBlank = true,
                sanitizeScope = ::sanitizeScope,
            )
        }
    }

    /**
     * Deletes all thumbnail directories across all grids under [rootDir].
     * Returns the number of account directories removed.
     */
    fun clearAllGrids(): Int = synchronized(lock) {
        globalClearEpoch += 1L
        if (!rootDir.isDirectory) return@synchronized 0
        var deleted = 0
        rootDir.listFiles()?.forEach { child ->
            if (child.isDirectory && child.deleteRecursively()) {
                deleted++
            }
        }
        deleted
    }

    private fun resolveScopeKey(accountScope: String): ScopeKey {
        val scope = sanitizeScope(accountScope)
        val gridKey = ChatLogStore.parseCanonicalAccountScope(accountScope.trim())?.first
            ?: AccountGridStorageHelper.gridKeyForFlatAccountDir(scope)
        return ScopeKey(accountKey = scope, gridKey = gridKey)
    }

    private fun isWriteEpochCurrentLocked(
        key: ScopeKey,
        expectedEpoch: WriteEpoch?,
    ): Boolean {
        if (expectedEpoch == null) return true
        if (expectedEpoch.globalEpoch != globalClearEpoch) return false
        val currentGridEpoch = gridClearEpochs[key.gridKey] ?: 0L
        if (expectedEpoch.gridEpoch != currentGridEpoch) return false
        val currentAccountEpoch = accountClearEpochs[key.accountKey] ?: 0L
        return expectedEpoch.accountEpoch == currentAccountEpoch
    }

    private enum class ManagedFileKind {
        THUMBNAIL,
        APPEARANCE_SNAPSHOT,
    }

    private data class ManagedLookbookFile(
        val file: File,
        val kind: ManagedFileKind,
        val sizeBytes: Long,
        val lastModifiedMs: Long,
        val isPinned: Boolean,
    )

    private fun collectManagedFilesInAccountDirLocked(accountDir: File): List<ManagedLookbookFile> {
        if (!accountDir.isDirectory) return emptyList()
        val files = accountDir.listFiles() ?: return emptyList()
        val pinnedIds = prefs.loadPinnedOutfitIds(accountDir.name)
        val entries = ArrayList<ManagedLookbookFile>()
        for (file in files) {
            if (!file.isFile) continue
            val name = file.name
            val (kind, stem) = when {
                name.endsWith(".webp", ignoreCase = true) -> ManagedFileKind.THUMBNAIL to name.dropLast(5)

                name.endsWith(APPEARANCE_SNAPSHOT_SUFFIX, ignoreCase = true) ->
                    ManagedFileKind.APPEARANCE_SNAPSHOT to name.dropLast(APPEARANCE_SNAPSHOT_SUFFIX.length)

                else -> continue
            }
            val folderId = runCatching { UUID.fromString(stem) }.getOrNull()
                ?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            entries.add(
                ManagedLookbookFile(
                    file = file,
                    kind = kind,
                    sizeBytes = file.length().coerceAtLeast(0L),
                    lastModifiedMs = file.lastModified(),
                    isPinned = folderId != null && folderId in pinnedIds,
                ),
            )
        }
        return entries
    }

    private fun collectAllManagedFilesLocked(): List<ManagedLookbookFile> {
        if (!rootDir.isDirectory) return emptyList()
        val accountDirs = rootDir.listFiles()?.filter { it.isDirectory }.orEmpty()
        val all = ArrayList<ManagedLookbookFile>()
        for (dir in accountDirs) {
            all.addAll(collectManagedFilesInAccountDirLocked(dir))
        }
        return all
    }

    private fun enforceLimitsLocked(
        targetAccountDir: File?,
        protectedFile: File?,
    ) {
        if (!rootDir.isDirectory) return
        val protectedPath = protectedFile?.let { f ->
            runCatching { f.canonicalPath }.getOrElse { f.absolutePath }
        }
        val protectedDir = protectedFile?.parentFile

        // 1. Per-account file caps for thumbnails and appearance snapshots (oldest unpinned first).
        if (effectiveMaxFilesPerAccount > 0) {
            val dirsToCheck = if (targetAccountDir != null) {
                listOf(targetAccountDir)
            } else {
                rootDir.listFiles()?.filter { it.isDirectory }.orEmpty()
            }
            for (dir in dirsToCheck) {
                val allDirEntries = collectManagedFilesInAccountDirLocked(dir)
                for (kind in ManagedFileKind.entries) {
                    val entries = allDirEntries.filter { it.kind == kind }
                    var remainingCount = entries.size
                    if (remainingCount <= effectiveMaxFilesPerAccount) continue
                    for (entry in entries.sortedWith(EVICTION_COMPARATOR)) {
                        if (remainingCount <= effectiveMaxFilesPerAccount) break
                        val entryPath = runCatching { entry.file.canonicalPath }.getOrElse { entry.file.absolutePath }
                        if (protectedPath != null && entryPath == protectedPath) continue
                        if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                            if (entry.kind == ManagedFileKind.THUMBNAIL) {
                                deleteSidecarForWebp(entry.file)
                            }
                            remainingCount--
                        }
                    }
                }
                pruneEmptyAccountDirLocked(dir, protectedDir = protectedDir)
            }
        }

        // 2. Global byte cap across all accounts (oldest unpinned first, pinned preserved longest).
        if (effectiveMaxTotalBytes > 0L) {
            val allEntries = collectAllManagedFilesLocked()
            var totalBytes = allEntries.sumOf { it.sizeBytes }
            if (totalBytes > effectiveMaxTotalBytes) {
                for (entry in allEntries.sortedWith(EVICTION_COMPARATOR)) {
                    if (totalBytes <= effectiveMaxTotalBytes) break
                    val entryPath = runCatching { entry.file.canonicalPath }.getOrElse { entry.file.absolutePath }
                    if (protectedPath != null && entryPath == protectedPath) continue
                    if (runCatching { entry.file.delete() }.getOrDefault(false)) {
                        if (entry.kind == ManagedFileKind.THUMBNAIL) {
                            deleteSidecarForWebp(entry.file)
                        }
                        totalBytes = (totalBytes - entry.sizeBytes).coerceAtLeast(0L)
                        pruneEmptyAccountDirLocked(entry.file.parentFile, protectedDir = protectedDir)
                    }
                }
            }
        }
    }

    private fun pruneEmptyAccountDirLocked(
        dir: File?,
        protectedDir: File?,
    ) {
        if (dir == null || dir == rootDir || dir == protectedDir || !dir.isDirectory) return
        val children = dir.listFiles()
        if (children != null && children.isEmpty()) {
            val _ = dir.delete()
        }
    }

    companion object {
        const val MAX_THUMB_WIDTH = 256
        const val MAX_THUMB_HEIGHT = 320
        const val THUMB_QUALITY = 80
        const val APPEARANCE_SNAPSHOT_SUFFIX = ".appearance.json"
        private const val LOCAL_PROVENANCE_MARKER = "local"
        private const val LOCAL_PROVENANCE_PREFIX = "local:"

        internal fun formatThumbnailProvenance(provenance: OutfitThumbnailProvenance): String = when (provenance) {
            is OutfitThumbnailProvenance.Synced -> provenance.assetId.toString()

            is OutfitThumbnailProvenance.LocalOverride -> {
                val remoteId = provenance.overriddenRemoteAssetId?.takeUnless { it == Messages.NULL_UUID }
                if (remoteId != null) "$LOCAL_PROVENANCE_PREFIX$remoteId" else LOCAL_PROVENANCE_MARKER
            }
        }

        internal fun parseThumbnailProvenance(raw: String?): OutfitThumbnailProvenance? {
            val trimmed = raw?.trim().orEmpty()
            if (trimmed.isEmpty()) return null
            if (trimmed == LOCAL_PROVENANCE_MARKER) {
                return OutfitThumbnailProvenance.LocalOverride(overriddenRemoteAssetId = null)
            }
            if (trimmed.startsWith(LOCAL_PROVENANCE_PREFIX)) {
                val uuidStr = trimmed.removePrefix(LOCAL_PROVENANCE_PREFIX).trim()
                if (uuidStr.isEmpty()) {
                    return OutfitThumbnailProvenance.LocalOverride(overriddenRemoteAssetId = null)
                }
                val parsed = runCatching { UUID.fromString(uuidStr) }.getOrNull() ?: return null
                return OutfitThumbnailProvenance.LocalOverride(
                    overriddenRemoteAssetId = parsed.takeUnless { it == Messages.NULL_UUID },
                )
            }
            val syncedId = runCatching { UUID.fromString(trimmed) }.getOrNull()
                ?.takeUnless { it == Messages.NULL_UUID }
                ?: return null
            return OutfitThumbnailProvenance.Synced(syncedId)
        }

        private val EVICTION_COMPARATOR = compareBy<ManagedLookbookFile> { it.isPinned }
            .thenBy { it.lastModifiedMs }
            .thenBy { it.file.absolutePath }

        fun sanitizeScope(accountScope: String): String = ChatLogStore.sanitizeKey(accountScope)

        /** True when [accountScope] belongs to [gridCacheKey]. */
        fun matchesGrid(accountScope: String, gridCacheKey: String): Boolean {
            if (accountScope.isBlank() || gridCacheKey.isBlank()) return false
            val parsedCanonical = ChatLogStore.parseCanonicalAccountScope(accountScope.trim())
            if (parsedCanonical != null) {
                return parsedCanonical.first == GridCacheKey.sanitize(gridCacheKey)
            }
            return AccountGridStorageHelper.matchesGridDirName(sanitizeScope(accountScope), gridCacheKey, ::sanitizeScope)
        }

        /**
         * Sorts [folders] so that pinned outfits appear first while preserving relative order
         * within pinned and unpinned groups.
         */
        fun sortOutfitsWithPinnedFirst(
            folders: List<InventoryFolder>,
            pinnedIds: Set<UUID>,
        ): List<InventoryFolder> {
            if (pinnedIds.isEmpty() || folders.size <= 1) return folders
            val (pinned, unpinned) = folders.partition { it.id in pinnedIds }
            return pinned + unpinned
        }

        /**
         * Sorts offline outfit entries with pinned favorites first, then named outfits
         * alphabetically (locale-collated, blank/null last), then unnamed fallback entries by UUID.
         */
        fun sortOfflineOutfitsWithPinnedFirst(
            entries: List<OfflineOutfitEntry>,
            locale: Locale = Locale.getDefault(),
        ): List<OfflineOutfitEntry> = entries.sortedWith(
            compareByDescending<OfflineOutfitEntry> { it.isPinned }
                .thenByDescending { it.hasThumbnail }
                .thenBy(LocaleCollation.nullableBlankLastComparator(locale = locale)) { it.name }
                .thenBy { it.folderId.toString() },
        )

        /**
         * Scales [source] proportionally to fit within [maxWidth] x [maxHeight] pixels.
         * Returns a new [Bitmap] when scaling is needed, or [source] unchanged if already within bounds.
         */
        fun downscaleThumbnail(
            source: Bitmap,
            maxWidth: Int = MAX_THUMB_WIDTH,
            maxHeight: Int = MAX_THUMB_HEIGHT,
        ): Bitmap {
            val srcW = source.width
            val srcH = source.height
            if (srcW <= 0 || srcH <= 0) return source
            if (srcW <= maxWidth && srcH <= maxHeight) return source
            val scale = min(maxWidth.toFloat() / srcW.toFloat(), maxHeight.toFloat() / srcH.toFloat())
            val dstW = (srcW * scale).roundToInt().coerceIn(1, maxWidth)
            val dstH = (srcH * scale).roundToInt().coerceIn(1, maxHeight)
            return source.scale(dstW, dstH)
        }

        fun encodeWebp(
            bitmap: Bitmap,
            quality: Int = THUMB_QUALITY,
        ): ByteArray {
            val out = ByteArrayOutputStream()
            val format = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                Bitmap.CompressFormat.WEBP_LOSSY
            } else {
                @Suppress("DEPRECATION")
                Bitmap.CompressFormat.WEBP
            }
            val ok = bitmap.compress(format, quality.coerceIn(1, 100), out)
            return if (ok) out.toByteArray() else ByteArray(0)
        }
    }
}
