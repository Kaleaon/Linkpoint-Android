package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.cache.GridCacheKey
import app.linkpoint.core.cache.PurgeResult
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.model.ObjectPropertiesInfo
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
import java.security.SecureRandom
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
    val lastSyncedLinksetRootProjectId: Long? = null,
    val lastSyncedLinkOrderIndex: Int? = null,
) {
    fun gridFullUuidOrNull(): UUID? = runCatching { UUID.fromString(gridFullId.trim()) }.getOrNull()
}

/** Typed validation and parse failure reasons emitted by [StudioPlanCodec]. */
sealed interface StudioPlanParseFailure {
    data object EmptyFile : StudioPlanParseFailure
    data object InvalidJson : StudioPlanParseFailure
    data object InvalidArchive : StudioPlanParseFailure
    data class UnsupportedSchemaVersion(val version: Int, val expectedVersion: Int) : StudioPlanParseFailure
    data class RootIndexOutOfRange(val rootIndex: Int, val primCount: Int) : StudioPlanParseFailure
    data class PrimLimitExceeded(val primCount: Int, val maxPrims: Int) : StudioPlanParseFailure
    data object InvalidLocalTextureId : StudioPlanParseFailure
}

/**
 * [IllegalArgumentException] carrying a typed [StudioPlanParseFailure] so UI layers can render
 * localized parse diagnostics without relying on raw English exception messages.
 */
class StudioPlanParseException(
    val failure: StudioPlanParseFailure,
    cause: Throwable? = null,
) : IllegalArgumentException(failure.toString(), cause)

/**
 * Provenance assertion presented by a caller when loading or reconciling against a persisted
 * [StudioBuildSyncManifest]. Untrusted external imports never bind automatically to existing
 * manifests; callers must either present a verified local [provenanceToken][StudioBuildSyncManifest.provenanceToken]
 * or an explicit user confirmation.
 */
sealed interface StudioBuildManifestProvenance {
    /** Untrusted external `.pfs` import: never automatically binds to an existing manifest. */
    data object UntrustedExternal : StudioBuildManifestProvenance

    /** Trusted local caller presenting a verified provenance token matching the manifest. */
    data class VerifiedToken(val token: String) : StudioBuildManifestProvenance

    /** User explicitly opted in to reconcile against a matching local manifest. */
    data object UserConfirmedBinding : StudioBuildManifestProvenance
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
    val provenanceToken: String = "",
) {
    fun matchesProvenance(provenance: StudioBuildManifestProvenance): Boolean = when (provenance) {
        StudioBuildManifestProvenance.UntrustedExternal -> false

        StudioBuildManifestProvenance.UserConfirmedBinding -> true

        is StudioBuildManifestProvenance.VerifiedToken -> {
            val expected = provenanceToken.trim()
            val presented = provenance.token.trim()
            expected.isNotEmpty() && presented.isNotEmpty() && MessageDigest.isEqual(
                expected.toByteArray(Charsets.UTF_8),
                presented.toByteArray(Charsets.UTF_8),
            )
        }
    }

    fun anchorVec3OrNull(): Vec3? {
        val anchor = anchorPosition ?: return null
        if (anchor.size < 3) return null
        return Vec3(anchor[0], anchor[1], anchor[2])
    }

    fun promotedTextureUuids(): Map<UUID, UUID> = parseUuidMap(promotedTextures)

    fun promotedMaterialUuids(): Map<UUID, UUID> = parseUuidMap(promotedMaterials)

    companion object {
        const val CURRENT_SCHEMA_VERSION: Int = 1
        private val provenanceRandom = SecureRandom()

        fun generateProvenanceToken(): String {
            val bytes = ByteArray(32)
            provenanceRandom.nextBytes(bytes)
            return bytes.toHexString()
        }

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
    fun clearAccount(accountScope: String)
    fun clearGrid(gridCacheKey: String)
    fun clearAllGrids()
    fun perGridBytesOnDisk(): Map<String, Long>
    fun sharedLegacyBytesOnDisk(): Long
    fun totalBytesOnDisk(): Long
}

/**
 * Pure-JVM on-disk implementation of [StudioBuildSyncManifestStore] using grid-partitioned
 * `<rootDir>/<gridCacheKey>/<accountHash>/` subdirectories for canonical account scopes, flat
 * `<rootDir>/<sha256(accountScope)>/` directories for non-canonical scopes, lazy migration of
 * legacy flat manifests, and atomic temp-file + `fd.sync()` + rename writes.
 */
class FileStudioBuildSyncManifestStore(
    private val rootDir: File,
    maxTotalBytes: Long = DeviceTierDefaults.STANDARD_STUDIO_BUILD_SYNC_MANIFEST_MAX_BYTES,
    private val minFreeSpaceBytes: Long = DEFAULT_MIN_FREE_SPACE_BYTES,
    private val freeSpaceProvider: (File) -> Long = ::defaultFreeSpaceBytes,
) : StudioBuildSyncManifestStore {
    private val lock = Any()

    @Volatile
    private var effectiveMaxTotalBytes: Long = maxTotalBytes.coerceAtLeast(0L)

    val maxTotalBytes: Long
        get() = effectiveMaxTotalBytes

    fun updateLimits(maxTotalBytes: Long): PurgeResult {
        val nextCap = maxTotalBytes.coerceAtLeast(0L)
        effectiveMaxTotalBytes = nextCap
        if (nextCap <= 0L) return PurgeResult()
        return synchronized(lock) {
            val overflow = totalManagedFilesBytesLocked() - nextCap
            if (overflow > 0L) {
                reclaimBytesLocked(bytesToFree = overflow, protectedTarget = null)
            } else {
                PurgeResult()
            }
        }
    }

    fun reclaimBytes(bytesToFree: Long): PurgeResult {
        if (bytesToFree <= 0L) return PurgeResult()
        return synchronized(lock) {
            reclaimBytesLocked(bytesToFree = bytesToFree, protectedTarget = null)
        }
    }

    override fun load(accountScope: String, projectId: String, regionId: String): StudioBuildSyncManifest? {
        val trimmedAccount = accountScope.trim()
        val trimmedProject = projectId.trim()
        val trimmedRegion = regionId.trim()
        if (trimmedAccount.isEmpty() || trimmedProject.isEmpty() || trimmedRegion.isEmpty()) return null
        return synchronized(lock) {
            val canonical = GridCacheKey.parseCanonicalAccountScope(trimmedAccount)
            val primaryTarget = manifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion, canonical)
            decodeMatchingManifest(primaryTarget, trimmedAccount, trimmedProject, trimmedRegion)?.let {
                return@synchronized it
            }
            for (legacyTarget in legacyManifestCandidatesLocked(trimmedAccount, trimmedProject, trimmedRegion, canonical, primaryTarget)) {
                val decoded = decodeMatchingManifest(legacyTarget, trimmedAccount, trimmedProject, trimmedRegion)
                if (decoded != null) {
                    if (canonical != null) {
                        migrateLegacyFileLocked(legacyTarget, primaryTarget)
                    }
                    return@synchronized decoded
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
            val canonical = GridCacheKey.parseCanonicalAccountScope(trimmedAccount)
            val target = manifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion, canonical)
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
                val projectedTotal = (totalManagedFilesBytesLocked() - existingTargetBytes).coerceAtLeast(0L) + payloadBytes
                if (projectedTotal > budget) {
                    val _ = reclaimBytesLocked(bytesToFree = projectedTotal - budget, protectedTarget = target)
                }
                val afterReclaimProjected =
                    (totalManagedFilesBytesLocked() - existingTargetBytes).coerceAtLeast(0L) + payloadBytes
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
                pruneEmptyParents(parent)
                throw e
            }
            for (legacyTarget in legacyManifestCandidatesLocked(trimmedAccount, trimmedProject, trimmedRegion, canonical, target)) {
                if (legacyTarget.isFile && decodeMatchingManifest(legacyTarget, trimmedAccount, trimmedProject, trimmedRegion) != null) {
                    val _ = legacyTarget.delete()
                    pruneEmptyParents(legacyTarget.parentFile)
                }
            }
        }
    }

    override fun delete(accountScope: String, projectId: String, regionId: String): Boolean {
        val trimmedAccount = accountScope.trim()
        val trimmedProject = projectId.trim()
        val trimmedRegion = regionId.trim()
        if (trimmedAccount.isEmpty() || trimmedProject.isEmpty() || trimmedRegion.isEmpty()) return false
        return synchronized(lock) {
            val canonical = GridCacheKey.parseCanonicalAccountScope(trimmedAccount)
            val target = manifestFileLocked(trimmedAccount, trimmedProject, trimmedRegion, canonical)
            var deleted = false
            if (target.isFile && decodeMatchingManifest(target, trimmedAccount, trimmedProject, trimmedRegion) != null) {
                deleted = target.delete() || deleted
                pruneEmptyParents(target.parentFile)
            }
            for (legacyTarget in legacyManifestCandidatesLocked(trimmedAccount, trimmedProject, trimmedRegion, canonical, target)) {
                if (legacyTarget.isFile && decodeMatchingManifest(legacyTarget, trimmedAccount, trimmedProject, trimmedRegion) != null) {
                    deleted = legacyTarget.delete() || deleted
                    pruneEmptyParents(legacyTarget.parentFile)
                }
            }
            deleted
        }
    }

    override fun listForAccount(accountScope: String): List<StudioBuildSyncManifest> {
        val trimmedAccount = accountScope.trim()
        if (trimmedAccount.isEmpty()) return emptyList()
        return synchronized(lock) {
            val canonical = GridCacheKey.parseCanonicalAccountScope(trimmedAccount)
            val seen = LinkedHashMap<Pair<String, String>, StudioBuildSyncManifest>()
            val primaryDir = accountDirLocked(trimmedAccount, canonical)
            if (primaryDir.isDirectory) {
                manifestFiles(primaryDir)
                    .sortedBy { it.name }
                    .forEach { file ->
                        val decoded = decodeManifestOrNull(file) ?: return@forEach
                        if (decoded.accountScope.trim() != trimmedAccount) return@forEach
                        val identityKey = decoded.projectId.trim() to decoded.regionId.trim()
                        if (identityKey !in seen) {
                            seen[identityKey] = decoded
                        }
                    }
            }
            for (legacyDir in legacyAccountDirsLocked(trimmedAccount, canonical, primaryDir)) {
                if (!legacyDir.isDirectory) continue
                manifestFiles(legacyDir)
                    .sortedBy { it.name }
                    .forEach { file ->
                        val decoded = decodeManifestOrNull(file) ?: return@forEach
                        if (decoded.accountScope.trim() != trimmedAccount) return@forEach
                        val projectId = decoded.projectId.trim()
                        val regionId = decoded.regionId.trim()
                        val identityKey = projectId to regionId
                        if (canonical != null && projectId.isNotEmpty() && regionId.isNotEmpty()) {
                            if (identityKey in seen) {
                                val _ = file.delete()
                                pruneEmptyParents(file.parentFile)
                            } else {
                                val targetFile = manifestFileLocked(trimmedAccount, projectId, regionId, canonical)
                                migrateLegacyFileLocked(file, targetFile)
                                seen[identityKey] = decoded
                            }
                        } else if (identityKey !in seen) {
                            seen[identityKey] = decoded
                        }
                    }
            }
            seen.values.toList()
        }
    }

    override fun clearAccount(accountScope: String) {
        val trimmedAccount = accountScope.trim()
        if (trimmedAccount.isEmpty()) return
        synchronized(lock) {
            val canonical = GridCacheKey.parseCanonicalAccountScope(trimmedAccount)
            if (canonical != null) {
                val canonicalDir = File(File(rootDir, canonical.first), canonical.second)
                if (canonicalDir.exists()) {
                    val _ = canonicalDir.deleteRecursively()
                    pruneEmptyParents(canonicalDir.parentFile)
                }
            }
            val flatHashedDir = File(rootDir, hashKey(trimmedAccount))
            if (flatHashedDir.exists()) {
                val _ = flatHashedDir.deleteRecursively()
            }
            val safeAccount = sanitizeKey(trimmedAccount)
            if (safeAccount.isNotEmpty()) {
                val sanitizedDir = File(rootDir, safeAccount)
                if (sanitizedDir != flatHashedDir && sanitizedDir.isDirectory) {
                    manifestFiles(sanitizedDir).forEach { file ->
                        val decoded = decodeManifestOrNull(file)
                        if (decoded != null && decoded.accountScope.trim() == trimmedAccount) {
                            val _ = file.delete()
                        }
                    }
                    pruneEmptyParents(sanitizedDir)
                }
            }
        }
    }

    override fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            val gridDir = File(rootDir, safeGrid)
            if (gridDir.exists()) {
                val _ = gridDir.deleteRecursively()
            }
        }
    }

    override fun clearAllGrids() {
        synchronized(lock) {
            if (!rootDir.isDirectory) return
            val children = rootDir.listFiles() ?: return
            for (child in children) {
                val _ = child.deleteRecursively()
            }
        }
    }

    override fun perGridBytesOnDisk(): Map<String, Long> = synchronized(lock) {
        if (!rootDir.isDirectory) return emptyMap()
        val children = rootDir.listFiles() ?: return emptyMap()
        val byGrid = LinkedHashMap<String, Long>()
        for (child in children) {
            if (!child.isDirectory) continue
            val grandChildren = child.listFiles() ?: continue
            val gridKey = GridCacheKey.sanitize(child.name)
            var gridBytes = 0L
            for (grandChild in grandChildren) {
                if (!grandChild.isDirectory) continue
                gridBytes += manifestFiles(grandChild).sumOf { it.length().coerceAtLeast(0L) }
            }
            if (gridBytes > 0L) {
                byGrid[gridKey] = (byGrid[gridKey] ?: 0L) + gridBytes
            }
        }
        byGrid
    }

    override fun sharedLegacyBytesOnDisk(): Long = synchronized(lock) {
        if (!rootDir.isDirectory) return 0L
        val perGridTotal = perGridBytesOnDisk().values.sum()
        (totalManagedFilesBytesLocked() - perGridTotal).coerceAtLeast(0L)
    }

    override fun totalBytesOnDisk(): Long = synchronized(lock) {
        totalManagedFilesBytesLocked()
    }

    private fun allManagedFilesLocked(): List<File> {
        if (!rootDir.isDirectory) return emptyList()
        val result = ArrayList<File>()
        val stack = ArrayDeque<File>()
        stack.addLast(rootDir)
        while (stack.isNotEmpty()) {
            val dir = stack.removeLast()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    stack.addLast(child)
                } else if (child.isFile && (child.name.endsWith(".json") || child.name.endsWith(".tmp"))) {
                    result.add(child)
                }
            }
        }
        return result
    }

    private fun totalManagedFilesBytesLocked(): Long = allManagedFilesLocked().sumOf { it.length().coerceAtLeast(0L) }

    private fun reclaimBytesLocked(bytesToFree: Long, protectedTarget: File?): PurgeResult {
        if (bytesToFree <= 0L || !rootDir.isDirectory) return PurgeResult()
        val protectedCanonical = protectedTarget?.let { runCatching { it.canonicalFile }.getOrDefault(it) }
        var freedBytes = 0L
        var removedCount = 0

        val allFiles = allManagedFilesLocked()
        val tempFiles = allFiles
            .filter { it.name.endsWith(".tmp") }
            .sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.absolutePath })
        for (tmp in tempFiles) {
            if (freedBytes >= bytesToFree) break
            val size = tmp.length().coerceAtLeast(0L)
            if (tmp.delete()) {
                freedBytes += size
                removedCount++
                pruneEmptyParents(tmp.parentFile)
            }
        }
        if (freedBytes >= bytesToFree) {
            return PurgeResult(filesRemoved = removedCount, bytesFreed = freedBytes)
        }

        val manifestCandidates = allFiles
            .filter { file ->
                if (!file.name.endsWith(".json")) return@filter false
                if (protectedCanonical == null) return@filter true
                val canonical = runCatching { file.canonicalFile }.getOrDefault(file)
                canonical != protectedCanonical
            }
            .map { file ->
                val updatedAtUtc = decodeManifestOrNull(file)?.updatedAtUtc.orEmpty()
                Triple(file, file.lastModified(), updatedAtUtc)
            }
            .sortedWith(
                compareBy<Triple<File, Long, String>> { it.second }
                    .thenBy { it.third }
                    .thenBy { it.first.absolutePath },
            )
        for ((file, _, _) in manifestCandidates) {
            if (freedBytes >= bytesToFree) break
            val size = file.length().coerceAtLeast(0L)
            if (file.delete()) {
                freedBytes += size
                removedCount++
                pruneEmptyParents(file.parentFile)
            }
        }
        return PurgeResult(filesRemoved = removedCount, bytesFreed = freedBytes)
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

    private fun manifestFiles(dir: File): List<File> {
        if (!dir.isDirectory) return emptyList()
        return dir.listFiles()?.filter { it.isFile && it.name.endsWith(".json") }.orEmpty()
    }

    private fun pruneEmptyParents(dir: File?) {
        var current = dir
        while (current != null && current != rootDir) {
            val children = current.listFiles()
            if (children == null || children.isNotEmpty()) break
            if (!current.delete()) break
            current = current.parentFile
        }
    }

    private fun accountDirLocked(
        accountScope: String,
        canonical: Pair<String, String>?,
    ): File = if (canonical != null) {
        File(File(rootDir, canonical.first), canonical.second)
    } else {
        File(rootDir, hashKey(accountScope))
    }

    private fun legacyAccountDirsLocked(
        accountScope: String,
        canonical: Pair<String, String>?,
        primaryDir: File,
    ): List<File> {
        val dirs = ArrayList<File>(2)
        if (canonical != null) {
            val flatHashedDir = File(rootDir, hashKey(accountScope))
            if (flatHashedDir != primaryDir) {
                val _ = dirs.add(flatHashedDir)
            }
        }
        val safeAccount = sanitizeKey(accountScope)
        if (safeAccount.isNotEmpty()) {
            val sanitizedDir = File(rootDir, safeAccount)
            if (sanitizedDir != primaryDir && sanitizedDir !in dirs) {
                val _ = dirs.add(sanitizedDir)
            }
        }
        return dirs
    }

    private fun manifestFileLocked(
        accountScope: String,
        projectId: String,
        regionId: String,
        canonical: Pair<String, String>?,
    ): File = File(
        accountDirLocked(accountScope, canonical),
        "${hashKey(projectId)}__${hashKey(regionId)}.json",
    )

    private fun legacyManifestCandidatesLocked(
        accountScope: String,
        projectId: String,
        regionId: String,
        canonical: Pair<String, String>?,
        primaryTarget: File,
    ): List<File> {
        val out = ArrayList<File>(2)
        if (canonical != null) {
            val flatHashedFile = File(
                File(rootDir, hashKey(accountScope)),
                "${hashKey(projectId)}__${hashKey(regionId)}.json",
            )
            if (flatHashedFile != primaryTarget) {
                val _ = out.add(flatHashedFile)
            }
        }
        val sanitizedFile = legacySanitizedManifestFileLocked(accountScope, projectId, regionId)
        if (sanitizedFile != null && sanitizedFile != primaryTarget && sanitizedFile !in out) {
            val _ = out.add(sanitizedFile)
        }
        return out
    }

    private fun legacySanitizedManifestFileLocked(accountScope: String, projectId: String, regionId: String): File? {
        val safeAccount = sanitizeKey(accountScope)
        val safeProject = sanitizeKey(projectId)
        val safeRegion = sanitizeKey(regionId)
        if (safeAccount.isEmpty() || safeProject.isEmpty() || safeRegion.isEmpty()) return null
        return File(File(rootDir, safeAccount), "${safeProject}__$safeRegion.json")
    }

    private fun migrateLegacyFileLocked(legacyFile: File, canonicalFile: File) {
        val canonicalDir = canonicalFile.parentFile ?: return
        if (!canonicalDir.isDirectory && !canonicalDir.mkdirs() && !canonicalDir.isDirectory) return
        val moved = runCatching {
            moveReplacing(legacyFile, canonicalFile)
            true
        }.getOrElse {
            val temp = File(canonicalDir, "${canonicalFile.name}.tmp")
            runCatching {
                val bytes = legacyFile.readBytes()
                FileOutputStream(temp).use { fos ->
                    fos.write(bytes)
                    fos.flush()
                    fos.fd.sync()
                }
                moveReplacing(temp, canonicalFile)
                val _ = legacyFile.delete()
                true
            }.getOrElse {
                val _ = temp.delete()
                false
            }
        }
        if (moved) {
            pruneEmptyParents(legacyFile.parentFile)
        }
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
        const val DEFAULT_MIN_FREE_SPACE_BYTES: Long = 2L * 1024L * 1024L

        private val SAFE_KEY_REGEX = Regex("[^A-Za-z0-9._-]")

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

    override fun clearAccount(accountScope: String) {
        val trimmed = accountScope.trim()
        if (trimmed.isEmpty()) return
        synchronized(lock) {
            val _ = entries.entries.removeIf { it.key.first == trimmed }
        }
    }

    override fun clearGrid(gridCacheKey: String) {
        if (gridCacheKey.isBlank()) return
        val safeGrid = GridCacheKey.sanitize(gridCacheKey)
        synchronized(lock) {
            val _ = entries.entries.removeIf { GridCacheKey.parseCanonicalAccountScope(it.key.first)?.first == safeGrid }
        }
    }

    override fun clearAllGrids() {
        synchronized(lock) {
            entries.clear()
        }
    }

    override fun perGridBytesOnDisk(): Map<String, Long> = emptyMap()

    override fun sharedLegacyBytesOnDisk(): Long = 0L

    override fun totalBytesOnDisk(): Long = 0L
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
 * Resolved linkset topology for a single [LocalScenePrim] within a project.
 *
 * @property rootProjectId Resolved linkset root [LocalScenePrim.localId] (equals the prim's own
 *   `localId` when standalone or root).
 * @property childOrderIndex Normalized 1-based position among the root's children sorted stably
 *   by [LocalScenePrim.linkOrder], or `0` when the prim is the linkset root or standalone.
 */
internal data class ProjectPrimLinksetTopology(
    val rootProjectId: Long,
    val childOrderIndex: Int,
) {
    val isRoot: Boolean get() = childOrderIndex == 0
}

/**
 * Resolves each project prim's canonical linkset root project ID and normalized child order index
 * (`0` for roots/standalone prims; `1..N` for children sorted stably by [LocalScenePrim.linkOrder]).
 */
internal fun resolveProjectLinksetTopologies(
    prims: List<LocalScenePrim>,
): Map<Long, ProjectPrimLinksetTopology> {
    if (prims.isEmpty()) return emptyMap()
    val primsByLocalId = LinkedHashMap<Long, LocalScenePrim>(prims.size)
    for (prim in prims) {
        if (!PCode.isFoliage(prim.pcode)) {
            primsByLocalId[prim.localId] = prim
        }
    }
    val childrenByRoot = LinkedHashMap<Long, ArrayList<LocalScenePrim>>()
    val rootByPrimId = HashMap<Long, Long>(prims.size)
    for (prim in prims) {
        val rootId = if (PCode.isFoliage(prim.pcode)) {
            prim.localId
        } else {
            LinksetRules.resolveProjectLinksetRootId(prim, primsByLocalId)
        }
        rootByPrimId[prim.localId] = rootId
        if (prim.localId != rootId) {
            val _ = childrenByRoot.getOrPut(rootId) { ArrayList() }.add(prim)
        }
    }
    val result = LinkedHashMap<Long, ProjectPrimLinksetTopology>(prims.size)
    for (prim in prims) {
        val rootId = rootByPrimId.getValue(prim.localId)
        if (prim.localId == rootId) {
            result[prim.localId] = ProjectPrimLinksetTopology(
                rootProjectId = rootId,
                childOrderIndex = 0,
            )
        }
    }
    for ((rootId, children) in childrenByRoot) {
        val orderedChildren = children.sortedBy { it.linkOrder }
        orderedChildren.forEachIndexed { idx, child ->
            result[child.localId] = ProjectPrimLinksetTopology(
                rootProjectId = rootId,
                childOrderIndex = idx + 1,
            )
        }
    }
    return result
}

/**
 * Canonicalizes [PCode] for reconciliation identity comparisons and hashes so legacy [PCode.TREE]
 * and [PCode.NEW_TREE] map to the same tree kind.
 */
internal fun canonicalReconcilePCode(pcode: Int): Int = if (PCode.isTree(pcode)) PCode.TREE else pcode

/**
 * Deterministic SHA-256 hash of all wire-applied properties and resolved linkset topology for a
 * [LocalScenePrim] at [targetPosition] and canonical world [targetRotation], used to detect local
 * `.pfs` edits between sync runs.
 */
internal fun computeProjectPrimHash(
    prim: LocalScenePrim,
    targetPosition: Vec3,
    targetRotation: Quat = prim.rotation,
    promotedTextures: Map<UUID, UUID> = emptyMap(),
    promotedMaterials: Map<UUID, UUID> = emptyMap(),
    linksetRootProjectId: Long = if (prim.parentId != 0L) prim.parentId else prim.localId,
    linkOrderIndex: Int = if (prim.parentId != 0L) prim.linkOrder else 0,
): String {
    val canonicalPcode = canonicalReconcilePCode(prim.pcode)
    val normalizedSpecies = FoliageMeshGenerator.normalizedSpeciesId(canonicalPcode, prim.treeSpecies)
    val sb = StringBuilder(768)
    sb.append("v6|name=").append(prim.name.take(63))
    sb.append("|desc=").append(prim.inspectInfo?.description?.take(127).orEmpty())
    sb.append("|pos=").append(formatVec3(targetPosition))
    sb.append("|rot=").append(formatQuat(targetRotation.normalized()))
    sb.append("|scale=").append(formatVec3(Vec3(prim.sx, prim.sy, prim.sz)))
    sb.append("|flags=").append(prim.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|mat=").append(prim.physicalMaterial and PhysicalMaterial.MASK)
    sb.append("|click=").append(prim.clickAction)
    sb.append("|animesh=").append(prim.isAnimesh)
    sb.append("|pcode=").append(canonicalPcode)
    sb.append("|species=").append(normalizedSpecies)
    sb.append("|linkRoot=").append(linksetRootProjectId)
    sb.append("|linkOrder=").append(linkOrderIndex)
    appendPrimParams(sb, prim.params)
    appendSculpt(sb, prim.sculpt, promotedTextures)
    appendLight(sb, prim.light)
    appendLightImage(sb, prim.lightImage, promotedTextures)
    appendFlexible(sb, prim.flexible)
    appendPhysics(sb, prim.physicsData)
    appendReflectionProbe(sb, prim.reflectionProbe)
    appendTextureEntry(sb, prim.textures, promotedTextures)
    appendMaterialIds(sb, prim.materialIds, promotedMaterials)
    appendMaterialOverrides(sb, prim.faceMaterialOverrides, promotedTextures)
    appendLegacyMaterials(sb, prim.faceLegacyMaterials, promotedTextures)
    appendMediaEntries(sb, prim.mediaEntries)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Deterministic SHA-256 hash of the wire-observable [SimObject] state currently in [SceneStore],
 * used to detect remote live edits (drift) before overwriting an existing prim.
 *
 * When [scene] is provided and [obj] is a linked child (`parentId != 0L`), position and rotation
 * are resolved into canonical region-space via [SceneStore.worldTransform] so the hash remains
 * identical before and after simulator `ObjectLink` parent-relative updates arrive.
 */
internal fun computeLiveObjectHash(
    obj: SimObject,
    scene: SceneStore? = null,
    objectProperties: ObjectPropertiesInfo? = null,
): String {
    val worldTransform = if (obj.parentId != 0L && scene != null) {
        scene.worldTransform(obj)
    } else {
        null
    }
    val worldPos = worldTransform?.first ?: obj.position
    val worldRot = (worldTransform?.second ?: obj.rotation).normalized()
    val canonicalPcode = canonicalReconcilePCode(obj.pcode)
    val normalizedSpecies = FoliageMeshGenerator.normalizedSpeciesId(canonicalPcode, obj.treeSpecies)
    val sb = StringBuilder(768)
    sb.append("v6|name=").append(objectProperties?.name?.take(63).orEmpty())
    sb.append("|desc=").append(objectProperties?.description?.take(127).orEmpty())
    sb.append("|pos=").append(formatVec3(worldPos))
    sb.append("|rot=").append(formatQuat(worldRot))
    sb.append("|scale=").append(formatVec3(obj.scale))
    sb.append("|flags=").append(obj.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|mat=").append(obj.physicalMaterial and PhysicalMaterial.MASK)
    sb.append("|click=").append(obj.clickAction)
    sb.append("|animesh=").append(obj.isAnimesh)
    sb.append("|pcode=").append(canonicalPcode)
    sb.append("|species=").append(normalizedSpecies)
    appendPrimParams(sb, obj.params)
    appendSculpt(sb, obj.sculpt, emptyMap())
    appendLight(sb, obj.light)
    appendLightImage(sb, obj.lightImage, emptyMap())
    appendFlexible(sb, obj.flexible)
    appendPhysics(sb, obj.physicsData)
    appendReflectionProbe(sb, obj.reflectionProbe)
    appendTextureEntry(sb, obj.textures, emptyMap())
    appendMaterialIds(sb, obj.materialIds, emptyMap())
    appendMaterialOverrides(sb, scene?.overridesFor(obj.localId).orEmpty(), emptyMap())
    appendLegacyMaterials(sb, scene?.localLegacyMaterialsFor(obj.localId).orEmpty(), emptyMap())
    appendMediaEntries(sb, obj.mediaEntries)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Legacy `v5|` live object hash retained solely so persisted `v5|` manifests on disk (which
 * omitted `pcode` and `treeSpecies`) do not trigger false remote-drift conflicts after upgrade.
 */
internal fun computeLiveObjectHashV5(
    obj: SimObject,
    scene: SceneStore? = null,
    objectProperties: ObjectPropertiesInfo? = null,
): String {
    val worldTransform = if (obj.parentId != 0L && scene != null) {
        scene.worldTransform(obj)
    } else {
        null
    }
    val worldPos = worldTransform?.first ?: obj.position
    val worldRot = (worldTransform?.second ?: obj.rotation).normalized()
    val sb = StringBuilder(768)
    sb.append("v5|name=").append(objectProperties?.name?.take(63).orEmpty())
    sb.append("|desc=").append(objectProperties?.description?.take(127).orEmpty())
    sb.append("|pos=").append(formatVec3(worldPos))
    sb.append("|rot=").append(formatQuat(worldRot))
    sb.append("|scale=").append(formatVec3(obj.scale))
    sb.append("|flags=").append(obj.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|mat=").append(obj.physicalMaterial and PhysicalMaterial.MASK)
    sb.append("|click=").append(obj.clickAction)
    sb.append("|animesh=").append(obj.isAnimesh)
    appendPrimParams(sb, obj.params)
    appendSculpt(sb, obj.sculpt, emptyMap())
    appendLight(sb, obj.light)
    appendLightImage(sb, obj.lightImage, emptyMap())
    appendFlexible(sb, obj.flexible)
    appendPhysics(sb, obj.physicsData)
    appendReflectionProbe(sb, obj.reflectionProbe)
    appendTextureEntry(sb, obj.textures, emptyMap())
    appendMaterialIds(sb, obj.materialIds, emptyMap())
    appendMaterialOverrides(sb, scene?.overridesFor(obj.localId).orEmpty(), emptyMap())
    appendLegacyMaterials(sb, scene?.localLegacyMaterialsFor(obj.localId).orEmpty(), emptyMap())
    appendMediaEntries(sb, obj.mediaEntries)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Legacy `v4|` live object hash retained solely so persisted `v4|` manifests on disk (which
 * omitted `sculpt` state) do not trigger false remote-drift conflicts after upgrade.
 */
internal fun computeLiveObjectHashV4(
    obj: SimObject,
    scene: SceneStore? = null,
    objectProperties: ObjectPropertiesInfo? = null,
): String {
    val worldTransform = if (obj.parentId != 0L && scene != null) {
        scene.worldTransform(obj)
    } else {
        null
    }
    val worldPos = worldTransform?.first ?: obj.position
    val worldRot = (worldTransform?.second ?: obj.rotation).normalized()
    val sb = StringBuilder(768)
    sb.append("v4|name=").append(objectProperties?.name?.take(63).orEmpty())
    sb.append("|desc=").append(objectProperties?.description?.take(127).orEmpty())
    sb.append("|pos=").append(formatVec3(worldPos))
    sb.append("|rot=").append(formatQuat(worldRot))
    sb.append("|scale=").append(formatVec3(obj.scale))
    sb.append("|flags=").append(obj.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|mat=").append(obj.physicalMaterial and PhysicalMaterial.MASK)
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
    appendMaterialOverrides(sb, scene?.overridesFor(obj.localId).orEmpty(), emptyMap())
    appendLegacyMaterials(sb, scene?.localLegacyMaterialsFor(obj.localId).orEmpty(), emptyMap())
    appendMediaEntries(sb, obj.mediaEntries)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Legacy `v3|` live object hash retained solely so persisted `v3|` manifests on disk (which
 * tracked `physicalMaterial` and `description` without `name`) do not trigger false remote-drift
 * conflicts after upgrade.
 */
internal fun computeLiveObjectHashV3(
    obj: SimObject,
    scene: SceneStore? = null,
    objectProperties: ObjectPropertiesInfo? = null,
): String {
    val worldTransform = if (obj.parentId != 0L && scene != null) {
        scene.worldTransform(obj)
    } else {
        null
    }
    val worldPos = worldTransform?.first ?: obj.position
    val worldRot = (worldTransform?.second ?: obj.rotation).normalized()
    val sb = StringBuilder(768)
    sb.append("v3|desc=").append(objectProperties?.description?.take(127).orEmpty())
    sb.append("|pos=").append(formatVec3(worldPos))
    sb.append("|rot=").append(formatQuat(worldRot))
    sb.append("|scale=").append(formatVec3(obj.scale))
    sb.append("|flags=").append(obj.updateFlags and WIRE_OBJECT_FLAGS_MASK)
    sb.append("|mat=").append(obj.physicalMaterial and PhysicalMaterial.MASK)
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
    appendMaterialOverrides(sb, scene?.overridesFor(obj.localId).orEmpty(), emptyMap())
    appendLegacyMaterials(sb, scene?.localLegacyMaterialsFor(obj.localId).orEmpty(), emptyMap())
    appendMediaEntries(sb, obj.mediaEntries)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Legacy `v2|` live object hash retained solely so persisted `v2|` manifests on disk trigger a
 * safe one-time in-place property reconciliation instead of false remote-drift conflicts.
 */
internal fun computeLiveObjectHashV2(
    obj: SimObject,
    scene: SceneStore? = null,
    objectProperties: ObjectPropertiesInfo? = null,
): String {
    val worldTransform = if (obj.parentId != 0L && scene != null) {
        scene.worldTransform(obj)
    } else {
        null
    }
    val worldPos = worldTransform?.first ?: obj.position
    val worldRot = (worldTransform?.second ?: obj.rotation).normalized()
    val sb = StringBuilder(768)
    sb.append("v2|desc=").append(objectProperties?.description?.take(127).orEmpty())
    sb.append("|pos=").append(formatVec3(worldPos))
    sb.append("|rot=").append(formatQuat(worldRot))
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
    appendMaterialOverrides(sb, scene?.overridesFor(obj.localId).orEmpty(), emptyMap())
    appendLegacyMaterials(sb, scene?.localLegacyMaterialsFor(obj.localId).orEmpty(), emptyMap())
    appendMediaEntries(sb, obj.mediaEntries)
    return sha256Hex(sb.toString().toByteArray(Charsets.UTF_8))
}

/**
 * Legacy `v1|` live object hash retained solely so persisted `v1|` manifests on disk trigger a
 * safe one-time in-place property reconciliation instead of false remote-drift conflicts.
 */
internal fun computeLiveObjectHashV1(obj: SimObject, scene: SceneStore? = null): String {
    val worldTransform = if (obj.parentId != 0L && scene != null) {
        scene.worldTransform(obj)
    } else {
        null
    }
    val worldPos = worldTransform?.first ?: obj.position
    val worldRot = (worldTransform?.second ?: obj.rotation).normalized()
    val sb = StringBuilder(512)
    sb.append("v1|pos=").append(formatVec3(worldPos))
    sb.append("|rot=").append(formatQuat(worldRot))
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

private fun appendSculpt(sb: StringBuilder, s: SculptInfo?, promotedTextures: Map<UUID, UUID>) {
    sb.append("|sculpt=")
    if (s == null) {
        sb.append("none")
    } else {
        val assetId = promotedTextures[s.assetId] ?: s.assetId
        sb.append(assetId).append(',').append(s.type and 0xFF)
    }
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
    val c = (p ?: ObjectPhysicsData.DEFAULT).clamped()
    sb.append(c.physicsShapeType).append(',')
        .append(formatFloat(c.density)).append(',')
        .append(formatFloat(c.friction)).append(',')
        .append(formatFloat(c.restitution)).append(',')
        .append(formatFloat(c.gravityMultiplier))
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
    var effectiveSize = materialIds.size
    while (effectiveSize > 0) {
        val id = materialIds[effectiveSize - 1]
        val resolved = promotedMaterials[id] ?: id
        if (resolved == Llsd.NIL_UUID) {
            effectiveSize -= 1
        } else {
            break
        }
    }
    if (effectiveSize == 0) {
        sb.append("none")
    } else {
        for (idx in 0 until effectiveSize) {
            if (idx > 0) sb.append(',')
            val id = materialIds[idx]
            sb.append(promotedMaterials[id] ?: id)
        }
    }
}

private fun appendNullableFloat(sb: StringBuilder, v: Float?) {
    if (v == null) sb.append("null") else sb.append(formatFloat(v))
}

private fun appendNullableFloatArray(sb: StringBuilder, arr: FloatArray?) {
    if (arr == null) {
        sb.append("null")
        return
    }
    sb.append('[')
    for (i in arr.indices) {
        if (i > 0) sb.append(',')
        sb.append(formatFloat(arr[i]))
    }
    sb.append(']')
}

private fun appendTextureTransform(sb: StringBuilder, t: TextureTransform) {
    sb.append(formatFloat(t.offsetU)).append(',')
        .append(formatFloat(t.offsetV)).append(',')
        .append(formatFloat(t.scaleU)).append(',')
        .append(formatFloat(t.scaleV)).append(',')
        .append(formatFloat(t.rotation))
}

private fun appendMaterialOverrides(
    sb: StringBuilder,
    overrides: Map<Int, MaterialOverride>,
    promotedTextures: Map<UUID, UUID>,
) {
    sb.append("|pbrOverrides=")
    if (overrides.isEmpty()) {
        sb.append("none")
        return
    }
    val sortedFaces = overrides.keys.sorted()
    for ((entryIdx, faceIdx) in sortedFaces.withIndex()) {
        val ov = overrides[faceIdx] ?: continue
        if (entryIdx > 0) sb.append(';')
        sb.append(faceIdx).append(':')
        appendNullableFloatArray(sb, ov.baseColor)
        sb.append(',')
        appendNullableFloatArray(sb, ov.emissive)
        sb.append(',')
        appendNullableFloat(sb, ov.metallicFactor)
        sb.append(',')
        appendNullableFloat(sb, ov.roughnessFactor)
        sb.append(',')
        sb.append(ov.alphaMode?.name ?: "null")
        sb.append(',')
        appendNullableFloat(sb, ov.alphaCutoff)
        sb.append(',')
        sb.append(ov.doubleSided?.toString() ?: "null")
        sb.append(',')
        appendNullableFloat(sb, ov.ior)
        sb.append(',')
        appendNullableFloat(sb, ov.specularFactor)
        sb.append(',')
        appendNullableFloatArray(sb, ov.specularColorFactor)
        sb.append(",tex=[")
        var effectiveTexLen = ov.textures.size
        while (effectiveTexLen > 0 && ov.textures[effectiveTexLen - 1] == null) {
            effectiveTexLen -= 1
        }
        for (i in 0 until effectiveTexLen) {
            if (i > 0) sb.append(',')
            val raw = ov.textures[i]
            val resolved = raw?.let { promotedTextures[it] ?: it }
            sb.append(resolved?.toString() ?: "null")
        }
        sb.append("],xform=[")
        val sortedSlots = ov.transforms.entries
            .filter { !it.value.isEmpty }
            .sortedBy { it.key.ordinal }
        for ((slotIdx, entry) in sortedSlots.withIndex()) {
            if (slotIdx > 0) sb.append(',')
            val x = entry.value
            sb.append(entry.key.ordinal).append('=')
            appendNullableFloat(sb, x.offsetU)
            sb.append('/')
            appendNullableFloat(sb, x.offsetV)
            sb.append('/')
            appendNullableFloat(sb, x.scaleU)
            sb.append('/')
            appendNullableFloat(sb, x.scaleV)
            sb.append('/')
            appendNullableFloat(sb, x.rotation)
        }
        sb.append(']')
    }
}

private fun appendLegacyMaterials(
    sb: StringBuilder,
    legacyMaterials: Map<Int, LegacyMaterial>,
    promotedTextures: Map<UUID, UUID>,
) {
    sb.append("|legacyMats=")
    if (legacyMaterials.isEmpty()) {
        sb.append("none")
        return
    }
    val sortedFaces = legacyMaterials.keys.sorted()
    for ((entryIdx, faceIdx) in sortedFaces.withIndex()) {
        val mat = legacyMaterials[faceIdx] ?: continue
        if (entryIdx > 0) sb.append(';')
        val norm = mat.normMap?.let { promotedTextures[it] ?: it }
        val spec = mat.specMap?.let { promotedTextures[it] ?: it }
        sb.append(faceIdx).append(':')
            .append(mat.diffuseAlphaMode.name).append(',')
            .append(mat.alphaMaskCutoff).append(',')
            .append(norm?.toString() ?: "null").append(',')
        appendTextureTransform(sb, mat.normTransform)
        sb.append(',')
            .append(spec?.toString() ?: "null").append(',')
        appendTextureTransform(sb, mat.specTransform)
        sb.append(',')
            .append(formatFloat(mat.specColorR)).append(',')
            .append(formatFloat(mat.specColorG)).append(',')
            .append(formatFloat(mat.specColorB)).append(',')
            .append(formatFloat(mat.specColorA)).append(',')
            .append(mat.specExp).append(',')
            .append(mat.envIntensity)
    }
}

private fun appendMediaEntries(sb: StringBuilder, entries: List<MediaEntry?>) {
    sb.append("|media=")
    var effectiveSize = entries.size
    while (effectiveSize > 0 && entries[effectiveSize - 1] == null) {
        effectiveSize -= 1
    }
    if (effectiveSize == 0) {
        sb.append("none")
        return
    }
    for (idx in 0 until effectiveSize) {
        if (idx > 0) sb.append(';')
        val entry = entries[idx]
        if (entry == null) {
            sb.append(idx).append(":null")
        } else {
            sb.append(idx).append(':')
                .append(entry.homeUrl).append('|')
                .append(entry.currentUrl).append('|')
                .append(entry.autoLoop).append(',')
                .append(entry.autoPlay).append(',')
                .append(entry.autoScale).append(',')
                .append(entry.autoZoom).append(',')
                .append(entry.controls).append(',')
                .append(entry.widthPx).append(',')
                .append(entry.heightPx).append(',')
                .append(entry.altImageEnable).append(',')
                .append(entry.firstClickInteract).append(',')
                .append(entry.whitelistEnable).append(',')
                .append(entry.whitelist.joinToString("\u001F")).append(',')
                .append(entry.permsInteract).append(',')
                .append(entry.permsControl)
        }
    }
}

private fun sha256Hex(bytes: ByteArray): String = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()
