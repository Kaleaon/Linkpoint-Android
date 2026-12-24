package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.ExternalStorageSnapshot
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.model.RegionInfo
import app.linkpoint.core.sim.LocalScenePrim
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.time.Instant
import java.util.Locale
import java.util.UUID

/**
 * Persisted reconciliation record for a single prim in a synced PrimForge Studio (`.pfs`) project.
 *
 * Keyed by [localPrimId] (matching [LocalScenePrim.localId]) within a [StudioBuildSyncManifest].
 */
@Serializable
data class StudioBuildSyncPrimRecord(
    val localPrimId: Long,
    val gridFullId: String,
    val lastGridLocalId: Long? = null,
    val lastSyncedPropertyHash: String,
    val lastLivePropertyHash: String? = null,
    val isLinksetRoot: Boolean = false,
    val updatedAtUtc: String = Instant.now().toString(),
) {
    fun gridFullUuidOrNull(): UUID? = runCatching { UUID.fromString(gridFullId.trim()) }.getOrNull()
}

/**
 * Per-account, per-project, per-region sync manifest mapping local `.pfs` prim IDs to live grid
 * object UUIDs, last-synced property hashes, and promoted asset UUIDs.
 */
@Serializable
data class StudioBuildSyncManifest(
    val schemaVersion: Int = CURRENT_SCHEMA_VERSION,
    val accountScope: String,
    val projectId: String,
    val projectName: String,
    val regionId: String,
    val regionName: String = "",
    val anchorPosition: List<Float>? = null,
    val promotedTextures: Map<String, String> = emptyMap(),
    val promotedMaterials: Map<String, String> = emptyMap(),
    val prims: Map<Long, StudioBuildSyncPrimRecord> = emptyMap(),
    val updatedAtUtc: String = Instant.now().toString(),
) {
    fun anchorVec3OrNull(): Vec3? {
        val anchor = anchorPosition ?: return null
        if (anchor.size < 3) return null
        return Vec3(anchor[0], anchor[1], anchor[2])
    }

    fun promotedTextureUuids(): Map<UUID, UUID> = parseUuidMap(promotedTextures)

    fun promotedMaterialUuids(): Map<UUID, UUID> = parseUuidMap(promotedMaterials)

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1

        private fun parseUuidMap(raw: Map<String, String>): Map<UUID, UUID> {
            if (raw.isEmpty()) return emptyMap()
            val out = LinkedHashMap<UUID, UUID>(raw.size)
            for ((k, v) in raw) {
                val keyUuid = runCatching { UUID.fromString(k) }.getOrNull() ?: continue
                val valUuid = runCatching { UUID.fromString(v) }.getOrNull() ?: continue
                out[keyUuid] = valUuid
            }
            return out
        }
    }
}

/** Persistence contract for per-account, per-project [StudioBuildSyncManifest] records. */
interface StudioBuildSyncManifestStore {
    fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest?
    fun save(manifest: StudioBuildSyncManifest)
    fun delete(accountScope: String, projectId: String, regionId: String): Boolean
    fun listForAccount(accountScope: String): List<StudioBuildSyncManifest>
}

/**
 * Pure-JVM on-disk implementation of [StudioBuildSyncManifestStore] using per-account
 * subdirectories and atomic temp-file + `fd.sync()` + rename writes.
 */
class FileStudioBuildSyncManifestStore(
    private val rootDir: File,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    private val minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES,
    private val freeSpaceProvider: (File) -> Long = ::defaultFreeSpaceBytes,
) : StudioBuildSyncManifestStore {
    private val lock = Any()

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long get() = effectiveMaxTotalBytes

    fun updateLimits(maxTotalBytes: Long) {
        val clamped = maxTotalBytes.coerceAtLeast(0L)
        synchronized(lock) {
            effectiveMaxTotalBytes = clamped
            if (clamped > 0L) {
                val overflow = totalBytesOnDiskLocked() - clamped
                if (overflow > 0L) {
                    val _ = reclaimBytesLocked(bytesToFree = overflow, protectedTarget = null)
                }
            }
        }
    }

    /** Total bytes currently occupied by manifest `.json` and `.tmp` files under [rootDir]. */
    fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalBytesOnDiskLocked()
    }

    /** Per-grid bytes currently occupied by persisted sync manifests grouped by canonical grid key. */
    fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        storageSnapshotLocked().perGridBytes
    }

    /** Atomic snapshot of shared (unattributed/temp) and per-grid bytes under [rootDir]. */
    fun storageSnapshot(): ExternalStorageSnapshot = synchronized(lock) {
        storageSnapshotLocked()
    }

    /**
     * Reclaims up to [bytesToFree] bytes under storage pressure, sweeping orphaned `.tmp` files
     * first and then evicting the oldest `.json` manifests.
     */
    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            reclaimBytesLocked(bytesToFree = bytesToFree, protectedTarget = null)
        }
    }

    /** Deletes all persisted sync manifests (and temp files) belonging to [accountScope]. */
    fun clearAccount(accountScope: String): Boolean {
        val trimmedAccount = accountScope.trim()
        if (trimmedAccount.isEmpty()) return false
        return synchronized(lock) {
            var deletedAny = false
            val hashedDir = File(rootDir, hashKey(trimmedAccount))
            if (hashedDir.isDirectory) {
                hashedDir.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val shouldDelete = when {
                        file.name.endsWith(".tmp") -> true

                        file.name.endsWith(".json") -> {
                            val decoded = decodeManifestOrNull(file)
                            decoded == null || decoded.accountScope.trim() == trimmedAccount
                        }

                        else -> false
                    }
                    if (shouldDelete && runCatching { file.delete() }.getOrDefault(false)) {
                        deletedAny = true
                    }
                }
                pruneEmptyDirectory(hashedDir)
            }
            val legacyAccount = sanitizeKey(trimmedAccount)
            if (legacyAccount.isNotEmpty()) {
                val legacyDir = File(rootDir, legacyAccount)
                if (legacyDir != hashedDir && legacyDir.isDirectory) {
                    legacyDir.listFiles()?.forEach { file ->
                        if (file.isFile && file.name.endsWith(".json")) {
                            val decoded = decodeManifestOrNull(file)
                            if (decoded != null && decoded.accountScope.trim() == trimmedAccount) {
                                if (runCatching { file.delete() }.getOrDefault(false)) {
                                    deletedAny = true
                                }
                            }
                        }
                    }
                    pruneEmptyDirectory(legacyDir)
                }
            }
            deletedAny
        }
    }

    /**
     * Deletes all persisted sync manifests belonging to accounts on [gridScope].
     * Returns the number of manifest files removed.
     */
    fun clearGrid(gridScope: String): Int {
        if (gridScope.isBlank()) return 0
        val safeGrid = sanitizeKey(gridScope)
        val canonicalGrid = GridCacheKey.sanitize(gridScope)
        val prefix = "${safeGrid}_"
        return synchronized(lock) {
            if (!rootDir.isDirectory) return@synchronized 0
            var removedCount = 0
            rootDir.listFiles()?.forEach { dir ->
                if (!dir.isDirectory) return@forEach
                val dirMatchesGrid = matchesGridScope(dir.name, safeGrid, prefix, canonicalGrid)
                dir.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val matches = when {
                        file.name.endsWith(".json") -> {
                            val decoded = decodeManifestOrNull(file)
                            if (decoded != null) {
                                matchesGridScope(decoded.accountScope.trim(), safeGrid, prefix, canonicalGrid)
                            } else {
                                dirMatchesGrid
                            }
                        }

                        file.name.endsWith(".tmp") -> dirMatchesGrid

                        else -> false
                    }
                    if (matches && runCatching { file.delete() }.getOrDefault(false)) {
                        removedCount++
                    }
                }
                pruneEmptyDirectory(dir)
            }
            removedCount
        }
    }

    override fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest? {
        val trimmedAccount = accountScope.trim()
        val trimmedProject = projectId.trim()
        val trimmedRegion = regionId.trim()
        if (trimmedAccount.isEmpty() || trimmedProject.isEmpty() || trimmedRegion.isEmpty()) return null
        return synchronized(lock) {
            val hashedTarget = manifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion)
            decodeMatchingManifest(hashedTarget, trimmedAccount, trimmedProject, trimmedRegion)?.let {
                return@synchronized it
            }
            val legacyTarget = legacyManifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion)
            if (legacyTarget != null && legacyTarget != hashedTarget) {
                decodeMatchingManifest(legacyTarget, trimmedAccount, trimmedProject, trimmedRegion)?.let {
                    return@synchronized it
                }
            }
            null
        }
    }

    override fun save(manifest: StudioBuildSyncManifest) {
        val trimmedAccount = manifest.accountScope.trim()
        val trimmedProject = manifest.projectId.trim()
        val trimmedRegion = manifest.regionId.trim()
        require(trimmedAccount.isNotEmpty()) { "accountScope must not be blank" }
        require(trimmedProject.isNotEmpty()) { "projectId must not be blank" }
        require(trimmedRegion.isNotEmpty()) { "regionId must not be blank" }
        val payload = manifestJson.encodeToString(manifest).toByteArray(Charsets.UTF_8)
        val payloadBytes = payload.size.toLong()
        synchronized(lock) {
            val budget = effectiveMaxTotalBytes
            if (budget > 0L && payloadBytes > budget) {
                throw IOException(
                    "Studio build sync manifest ($payloadBytes bytes) exceeds tier storage quota ($budget bytes)",
                )
            }
            val target = manifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion)
            val existingTargetBytes = if (target.isFile) target.length().coerceAtLeast(0L) else 0L
            val additionalBytes = (payloadBytes - existingTargetBytes).coerceAtLeast(0L)
            if (minFreeSpaceBytes > 0L) {
                val availableBytes = freeSpaceProvider(rootDir).coerceAtLeast(0L)
                if (availableBytes < minFreeSpaceBytes + additionalBytes) {
                    throw IOException(
                        "Insufficient free disk space to save studio build sync manifest " +
                            "(available=$availableBytes, required=${minFreeSpaceBytes + additionalBytes})",
                    )
                }
            }
            if (budget > 0L) {
                val projectedTotal = (totalBytesOnDiskLocked() - existingTargetBytes).coerceAtLeast(0L) + payloadBytes
                if (projectedTotal > budget) {
                    val _ = reclaimBytesLocked(bytesToFree = projectedTotal - budget, protectedTarget = target)
                }
                val afterReclaimProjected =
                    (totalBytesOnDiskLocked() - existingTargetBytes).coerceAtLeast(0L) + payloadBytes
                if (afterReclaimProjected > budget) {
                    throw IOException(
                        "Studio build sync manifest storage quota exceeded " +
                            "(projected=$afterReclaimProjected, limit=$budget)",
                    )
                }
            }
            val parent = target.parentFile
            if (parent != null && !parent.exists() && !parent.mkdirs() && !parent.isDirectory) {
                throw IllegalStateException("Unable to create sync manifest directory '${parent.absolutePath}'")
            }
            val temp = File(parent, "${target.name}.tmp")
            try {
                FileOutputStream(temp).use { fos ->
                    fos.write(payload)
                    fos.flush()
                    fos.fd.sync()
                }
                moveReplacing(temp, target)
            } catch (e: Exception) {
                val _ = runCatching { temp.delete() }
                pruneEmptyDirectory(parent)
                throw e
            }
        }
    }

    override fun delete(accountScope: String, projectId: String, regionId: String): Boolean {
        val trimmedAccount = accountScope.trim()
        val trimmedProject = projectId.trim()
        val trimmedRegion = regionId.trim()
        if (trimmedAccount.isEmpty() || trimmedProject.isEmpty() || trimmedRegion.isEmpty()) return false
        return synchronized(lock) {
            val target = manifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion)
            var deleted = false
            if (target.isFile && decodeMatchingManifest(target, trimmedAccount, trimmedProject, trimmedRegion) != null) {
                deleted = target.delete() || deleted
                pruneEmptyDirectory(target.parentFile)
            }
            val legacyTarget = legacyManifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion)
            if (legacyTarget != null && legacyTarget != target && legacyTarget.isFile) {
                if (decodeMatchingManifest(legacyTarget, trimmedAccount, trimmedProject, trimmedRegion) != null) {
                    deleted = legacyTarget.delete() || deleted
                    pruneEmptyDirectory(legacyTarget.parentFile)
                }
            }
            deleted
        }
    }

    override fun listForAccount(accountScope: String): List<StudioBuildSyncManifest> {
        val trimmedAccount = accountScope.trim()
        if (trimmedAccount.isEmpty()) return emptyList()
        return synchronized(lock) {
            val seen = LinkedHashMap<Pair<String, String>, StudioBuildSyncManifest>()
            val dirs = ArrayList<File>(2)
            dirs += File(rootDir, hashKey(trimmedAccount))
            val legacyAccount = sanitizeKey(trimmedAccount)
            if (legacyAccount.isNotEmpty()) {
                val legacyDir = File(rootDir, legacyAccount)
                if (legacyDir != dirs[0]) {
                    dirs += legacyDir
                }
            }
            for (dir in dirs) {
                if (!dir.isDirectory) continue
                dir.listFiles()
                    ?.filter { it.isFile && it.name.endsWith(".json") }
                    ?.sortedBy { it.name }
                    ?.forEach { file ->
                        val decoded = runCatching {
                            manifestJson.decodeFromString(
                                StudioBuildSyncManifest.serializer(),
                                file.readText(Charsets.UTF_8),
                            )
                        }.getOrNull() ?: return@forEach
                        if (decoded.accountScope.trim() != trimmedAccount) return@forEach
                        val identityKey = decoded.projectId.trim() to decoded.regionId.trim()
                        if (identityKey !in seen) {
                            seen[identityKey] = decoded
                        }
                    }
            }
            seen.values.toList()
        }
    }

    private fun decodeManifestOrNull(file: File): StudioBuildSyncManifest? {
        if (!file.isFile) return null
        return runCatching {
            manifestJson.decodeFromString(
                StudioBuildSyncManifest.serializer(),
                file.readText(Charsets.UTF_8),
            )
        }.getOrNull()
    }

    private fun decodeMatchingManifest(
        file: File,
        expectedAccount: String,
        expectedProject: String,
        expectedRegion: String,
    ): StudioBuildSyncManifest? {
        val decoded = decodeManifestOrNull(file) ?: return null
        if (
            decoded.accountScope.trim() != expectedAccount ||
            decoded.projectId.trim() != expectedProject ||
            decoded.regionId.trim() != expectedRegion
        ) {
            return null
        }
        return decoded
    }

    private fun totalBytesOnDiskLocked(): Long {
        if (!rootDir.isDirectory) return 0L
        var total = 0L
        rootDir.listFiles()?.forEach { child ->
            if (child.isFile) {
                total += child.length().coerceAtLeast(0L)
            } else if (child.isDirectory) {
                child.listFiles()?.forEach { file ->
                    if (file.isFile) {
                        total += file.length().coerceAtLeast(0L)
                    }
                }
            }
        }
        return total
    }

    private fun storageSnapshotLocked(): ExternalStorageSnapshot {
        if (!rootDir.isDirectory) return ExternalStorageSnapshot()
        var sharedBytes = 0L
        val perGrid = LinkedHashMap<String, Long>()
        rootDir.listFiles()?.forEach { child ->
            if (child.isFile) {
                sharedBytes += child.length().coerceAtLeast(0L)
            } else if (child.isDirectory) {
                child.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    val size = file.length().coerceAtLeast(0L)
                    if (size <= 0L) return@forEach
                    if (file.name.endsWith(".json")) {
                        val decoded = decodeManifestOrNull(file)
                        if (decoded != null && decoded.accountScope.isNotBlank()) {
                            val gridKey = gridKeyForAccountScope(decoded.accountScope)
                            perGrid[gridKey] = (perGrid[gridKey] ?: 0L) + size
                            return@forEach
                        }
                    }
                    sharedBytes += size
                }
            }
        }
        return ExternalStorageSnapshot(
            sharedBytes = sharedBytes,
            perGridBytes = perGrid,
        )
    }

    private fun reclaimBytesLocked(
        bytesToFree: Long,
        protectedTarget: File?,
    ): PurgeResult {
        if (bytesToFree <= 0L || !rootDir.isDirectory) return PurgeResult()
        val protectedCanonical = protectedTarget?.let { runCatching { it.canonicalFile }.getOrNull() }
        val tempFiles = ArrayList<File>()
        val manifestFiles = ArrayList<File>()
        rootDir.listFiles()?.forEach { child ->
            if (child.isFile) {
                if (child.name.endsWith(".tmp")) {
                    val _ = tempFiles.add(child)
                }
            } else if (child.isDirectory) {
                child.listFiles()?.forEach { file ->
                    if (!file.isFile) return@forEach
                    if (protectedCanonical != null) {
                        val fileCanonical = runCatching { file.canonicalFile }.getOrNull()
                        if (fileCanonical == protectedCanonical) return@forEach
                    }
                    if (file.name.endsWith(".tmp")) {
                        val _ = tempFiles.add(file)
                    } else if (file.name.endsWith(".json")) {
                        val _ = manifestFiles.add(file)
                    }
                }
            }
        }

        var filesRemoved = 0
        var bytesFreed = 0L

        // Phase 1: Sweep orphaned .tmp files first, oldest modified first.
        tempFiles.sortWith(compareBy<File> { it.lastModified() }.thenBy { it.absolutePath })
        for (file in tempFiles) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                pruneEmptyDirectory(file.parentFile)
                filesRemoved++
                bytesFreed += size
            }
        }

        if (bytesFreed >= bytesToFree) {
            return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
        }

        // Phase 2: Evict oldest .json manifests by lastModified (then path).
        manifestFiles.sortWith(compareBy<File> { it.lastModified() }.thenBy { it.absolutePath })
        for (file in manifestFiles) {
            if (bytesFreed >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (runCatching { file.delete() }.getOrDefault(false)) {
                pruneEmptyDirectory(file.parentFile)
                filesRemoved++
                bytesFreed += size
            }
        }
        return PurgeResult(filesRemoved = filesRemoved, bytesFreed = bytesFreed)
    }

    private fun pruneEmptyDirectory(dir: File?) {
        if (dir != null && dir != rootDir && dir.isDirectory && dir.listFiles()?.isEmpty() == true) {
            val _ = dir.delete()
        }
    }

    private fun manifestFileLocked(accountScope: String, projectId: String, regionId: String): File = File(
        File(rootDir, hashKey(accountScope)),
        "${hashKey(projectId)}__${hashKey(regionId)}.json",
    )

    private fun legacyManifestFileLocked(accountScope: String, projectId: String, regionId: String): File? {
        val safeAccount = sanitizeKey(accountScope)
        val safeProject = sanitizeKey(projectId)
        val safeRegion = sanitizeKey(regionId)
        if (safeAccount.isEmpty() || safeProject.isEmpty() || safeRegion.isEmpty()) return null
        return File(File(rootDir, safeAccount), "${safeProject}__$safeRegion.json")
    }

    private fun moveReplacing(source: File, target: File) {
        try {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE,
            )
        } catch (_: AtomicMoveNotSupportedException) {
            val _ = Files.move(
                source.toPath(),
                target.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
            )
        }
    }

    companion object {
        const val DEFAULT_MAX_TOTAL_BYTES: Long = DeviceTierDefaults.STANDARD_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES
        const val DEFAULT_MIN_FREE_SPACE_BYTES: Long = 2L * 1024L * 1024L

        private val SAFE_KEY_REGEX = Regex("[^A-Za-z0-9._-]")
        private val CANONICAL_HASH_REGEX = Regex("^[0-9a-f]{64}$")

        private val manifestJson = Json {
            ignoreUnknownKeys = true
            encodeDefaults = true
            explicitNulls = false
        }

        private fun defaultFreeSpaceBytes(dir: File): Long {
            var target: File? = dir
            while (target != null && !target.exists()) target = target.parentFile
            return target?.usableSpace?.coerceAtLeast(0L) ?: 0L
        }

        private fun parseCanonicalAccountScope(accountScope: String): Pair<String, String>? {
            val trimmed = accountScope.trim().lowercase(Locale.ROOT)
            val sepIdx = trimmed.lastIndexOf('_')
            if (sepIdx <= 0 || sepIdx >= trimmed.length - 1) return null
            val hashPart = trimmed.substring(sepIdx + 1)
            if (!CANONICAL_HASH_REGEX.matches(hashPart)) return null
            val gridPart = trimmed.substring(0, sepIdx)
            return GridCacheKey.sanitize(gridPart) to hashPart
        }

        private fun gridKeyForAccountScope(accountScope: String): String = parseCanonicalAccountScope(accountScope)?.first ?: GridCacheKey.sanitize(accountScope)

        private fun matchesGridScope(
            scope: String,
            safeGrid: String,
            prefix: String,
            canonicalGrid: String,
        ): Boolean {
            val trimmed = scope.trim()
            if (trimmed.isEmpty()) return false
            val parsedCanonical = parseCanonicalAccountScope(trimmed)
            return if (parsedCanonical != null) {
                parsedCanonical.first == canonicalGrid
            } else {
                trimmed == safeGrid || trimmed.startsWith(prefix) || GridCacheKey.sanitize(trimmed) == canonicalGrid
            }
        }

        fun hashKey(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            return sha256Hex(trimmed.toByteArray(Charsets.UTF_8))
        }

        fun sanitizeKey(raw: String): String = raw.trim().replace(SAFE_KEY_REGEX, "_").take(128)
    }
}

/** In-memory [StudioBuildSyncManifestStore] useful for unit tests and ephemeral sessions. */
class InMemoryStudioBuildSyncManifestStore : StudioBuildSyncManifestStore {
    private val lock = Any()
    private val entries = LinkedHashMap<Triple<String, String, String>, StudioBuildSyncManifest>()

    override fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest? = synchronized(lock) {
        entries[Triple(accountScope.trim(), projectId.trim(), regionId.trim())]
    }

    override fun save(manifest: StudioBuildSyncManifest) {
        synchronized(lock) {
            entries[Triple(manifest.accountScope.trim(), manifest.projectId.trim(), manifest.regionId.trim())] = manifest
        }
    }

    override fun delete(accountScope: String, projectId: String, regionId: String): Boolean = synchronized(lock) {
        entries.remove(Triple(accountScope.trim(), projectId.trim(), regionId.trim())) != null
    }

    override fun listForAccount(accountScope: String): List<StudioBuildSyncManifest> = synchronized(lock) {
        val trimmed = accountScope.trim()
        entries.values.filter { it.accountScope.trim() == trimmed }
    }

    fun clearAccount(accountScope: String): Boolean = synchronized(lock) {
        val trimmed = accountScope.trim()
        entries.keys.removeAll { it.first == trimmed }
    }

    fun clearGrid(gridScope: String): Int = synchronized(lock) {
        if (gridScope.isBlank()) return@synchronized 0
        val canonicalGrid = GridCacheKey.sanitize(gridScope)
        val safeGrid = FileStudioBuildSyncManifestStore.sanitizeKey(gridScope)
        val prefix = "${safeGrid}_"
        var removed = 0
        val iter = entries.entries.iterator()
        while (iter.hasNext()) {
            val scope = iter.next().key.first
            val matches = scope == safeGrid ||
                scope.startsWith(prefix) ||
                GridCacheKey.sanitize(scope.substringBeforeLast('_')) == canonicalGrid ||
                GridCacheKey.sanitize(scope) == canonicalGrid
            if (matches) {
                iter.remove()
                removed++
            }
        }
        removed
    }
}

/** Deterministic region identity key derived from [RegionInfo]. */
fun canonicalRegionIdentity(region: RegionInfo?): String {
    if (region == null) return "unknown-region"
    region.regionId?.let { id ->
        if (id.mostSignificantBits != 0L || id.leastSignificantBits != 0L) {
            return "region-$id"
        }
    }
    if (region.handle != 0L) {
        return "handle-${java.lang.Long.toUnsignedString(region.handle)}"
    }
    val cleanName = region.name?.trim()?.lowercase(Locale.ROOT).orEmpty()
    return if (cleanName.isNotEmpty()) "name-$cleanName" else "unknown-region"
}

/**
 * Deterministic SHA-256 hash of all wire-applied properties for a [LocalScenePrim] at
 * [targetPosition], used to detect local `.pfs` edits between sync runs.
 */
internal fun computeProjectPrimHash(
    prim: LocalScenePrim,
    targetPosition: Vec3,
    promotedTextures: Map<UUID, UUID> = emptyMap(),
    promotedMaterials: Map<UUID, UUID> = emptyMap(),
): String {
    val sb = StringBuilder(512)
    sb.append("v1|name=").append(prim.name.take(63))
    sb.append("|pos=").append(formatVec3(targetPosition))
    sb.append("|rot=").append(formatQuat(prim.rotation.normalized()))
    sb.append("|scale=").append(formatVec3(Vec3(prim.sx, prim.sy, prim.sz)))
    sb.append("|flags=").append(prim.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|click=").append(prim.clickAction)
    sb.append("|animesh=").append(prim.isAnimesh)
    appendPrimParams(sb, prim.params)
    appendLight(sb, prim.light)
    appendLightImage(sb, prim.lightImage, promotedTextures)
    appendFlexible(sb, prim.flexible)
    appendPhysics(sb, prim.physicsData)
    appendReflectionProbe(sb, prim.reflectionProbe)
    appendTextureEntry(sb, prim.textures, promotedTextures)
    appendMaterialIds(sb, prim.materialIds, promotedMaterials)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Deterministic SHA-256 hash of the wire-observable [SimObject] state currently in [SceneStore],
 * used to detect remote live edits (drift) before overwriting an existing prim.
 */
internal fun computeLiveObjectHash(obj: SimObject): String {
    val sb = StringBuilder(512)
    sb.append("v1|pos=").append(formatVec3(obj.position))
    sb.append("|rot=").append(formatQuat(obj.rotation.normalized()))
    sb.append("|scale=").append(formatVec3(obj.scale))
    sb.append("|flags=").append(obj.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|click=").append(obj.clickAction)
    sb.append("|animesh=").append(obj.isAnimesh)
    appendPrimParams(sb, obj.params)
    appendLight(sb, obj.light)
    appendLightImage(sb, obj.lightImage, emptyMap())
    appendFlexible(sb, obj.flexible)
    appendPhysics(sb, obj.physicsData)
    appendReflectionProbe(sb, obj.reflectionProbe)
    appendTextureEntry(sb, obj.textures, emptyMap())
    appendMaterialIds(sb, obj.materialIds, emptyMap())
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

private const val WIRE_OBJECT_FLAGS_MASK: Long = 0x00000001L or 0x00000010L or 0x00000400L or 0x00800000L

private fun formatFloat(v: Float): String {
    val clean = if (v == 0f) 0f else v
    return String.format(Locale.ROOT, "%.4f", clean)
}

private fun formatVec3(v: Vec3): String = "${formatFloat(v.x)},${formatFloat(v.y)},${formatFloat(v.z)}"

private fun formatQuat(q: Quat): String {
    // Canonicalize sign since q and -q represent the same rotation.
    val sign = if (q.w < 0f || (q.w == 0f && (q.z < 0f || (q.z == 0f && (q.y < 0f || (q.y == 0f && q.x < 0f)))))) -1f else 1f
    return "${formatFloat(q.x * sign)},${formatFloat(q.y * sign)},${formatFloat(q.z * sign)},${formatFloat(q.w * sign)}"
}

private fun appendPrimParams(sb: StringBuilder, p: PrimParams) {
    sb.append("|shape=")
        .append(p.pathCurve).append(',')
        .append(p.profileCurve).append(',')
        .append(formatFloat(p.pathBegin)).append(',')
        .append(formatFloat(p.pathEnd)).append(',')
        .append(formatFloat(p.pathScaleX)).append(',')
        .append(formatFloat(p.pathScaleY)).append(',')
        .append(formatFloat(p.shearX)).append(',')
        .append(formatFloat(p.shearY)).append(',')
        .append(formatFloat(p.twist)).append(',')
        .append(formatFloat(p.twistBegin)).append(',')
        .append(formatFloat(p.radiusOffset)).append(',')
        .append(formatFloat(p.taperX)).append(',')
        .append(formatFloat(p.taperY)).append(',')
        .append(formatFloat(p.revolutions)).append(',')
        .append(formatFloat(p.skew)).append(',')
        .append(formatFloat(p.profileBegin)).append(',')
        .append(formatFloat(p.profileEnd)).append(',')
        .append(formatFloat(p.profileHollow))
}

private fun appendLight(sb: StringBuilder, l: LightParams?) {
    sb.append("|light=")
    if (l == null) {
        sb.append("none")
    } else {
        sb.append(formatFloat(l.colorR)).append(',')
            .append(formatFloat(l.colorG)).append(',')
            .append(formatFloat(l.colorB)).append(',')
            .append(formatFloat(l.intensity)).append(',')
            .append(formatFloat(l.radius)).append(',')
            .append(formatFloat(l.falloff)).append(',')
            .append(formatFloat(l.cutoff))
    }
}

private fun appendLightImage(sb: StringBuilder, li: LightImageParams?, promotedTextures: Map<UUID, UUID>) {
    sb.append("|lightImage=")
    if (li == null) {
        sb.append("none")
    } else {
        val tex = promotedTextures[li.texture] ?: li.texture
        sb.append(tex).append(',')
            .append(formatFloat(li.fov)).append(',')
            .append(formatFloat(li.focus)).append(',')
            .append(formatFloat(li.ambiance))
    }
}

private fun appendFlexible(sb: StringBuilder, f: FlexibleParams?) {
    sb.append("|flex=")
    if (f == null) {
        sb.append("none")
    } else {
        sb.append(f.softness).append(',')
            .append(formatFloat(f.gravity)).append(',')
            .append(formatFloat(f.drag)).append(',')
            .append(formatFloat(f.wind)).append(',')
            .append(formatFloat(f.tension)).append(',')
            .append(formatVec3(f.force))
    }
}

private fun appendPhysics(sb: StringBuilder, p: ObjectPhysicsData?) {
    sb.append("|phys=")
    if (p == null) {
        sb.append("none")
    } else {
        val c = p.clamped()
        sb.append(c.physicsShapeType).append(',')
            .append(formatFloat(c.density)).append(',')
            .append(formatFloat(c.friction)).append(',')
            .append(formatFloat(c.restitution)).append(',')
            .append(formatFloat(c.gravityMultiplier))
    }
}

private fun appendReflectionProbe(sb: StringBuilder, r: ReflectionProbeParams?) {
    sb.append("|probe=")
    if (r == null) {
        sb.append("none")
    } else {
        sb.append(formatFloat(r.ambiance)).append(',')
            .append(formatFloat(r.clipDistance)).append(',')
            .append(r.isBox).append(',')
            .append(r.isDynamic).append(',')
            .append(r.isMirror)
    }
}

private fun appendTextureEntry(sb: StringBuilder, te: TextureEntry?, promotedTextures: Map<UUID, UUID>) {
    sb.append("|te=")
    if (te == null) {
        sb.append("none")
        return
    }
    appendFace(sb, te.default, promotedTextures)
    for (idx in te.explicitFaces.sorted()) {
        sb.append(';').append(idx).append(':')
        appendFace(sb, te.face(idx), promotedTextures)
    }
}

private fun appendFace(sb: StringBuilder, f: FaceAppearance, promotedTextures: Map<UUID, UUID>) {
    val tex = promotedTextures[f.textureId] ?: f.textureId
    sb.append(tex).append(',')
        .append(formatFloat(f.color.getOrNull(0) ?: 1f)).append(',')
        .append(formatFloat(f.color.getOrNull(1) ?: 1f)).append(',')
        .append(formatFloat(f.color.getOrNull(2) ?: 1f)).append(',')
        .append(formatFloat(f.color.getOrNull(3) ?: 1f)).append(',')
        .append(formatFloat(f.repeatU)).append(',')
        .append(formatFloat(f.repeatV)).append(',')
        .append(formatFloat(f.glow)).append(',')
        .append(formatFloat(f.offsetU)).append(',')
        .append(formatFloat(f.offsetV)).append(',')
        .append(formatFloat(f.rotation)).append(',')
        .append(f.fullbright).append(',')
        .append(f.materialId).append(',')
        .append(f.bumpiness).append(',')
        .append(f.shininess).append(',')
        .append(f.texGen)
}

private fun appendMaterialIds(sb: StringBuilder, materialIds: List<UUID>, promotedMaterials: Map<UUID, UUID>) {
    sb.append("|mats=")
    if (materialIds.isEmpty()) {
        sb.append("none")
    } else {
        for ((idx, id) in materialIds.withIndex()) {
            if (idx > 0) sb.append(',')
            sb.append(promotedMaterials[id] ?: id)
        }
    }
}

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
