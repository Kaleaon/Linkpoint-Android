package app.linkpoint.core.scene

import app.linkpoint.core.DeviceTier
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/** Thrown when a local mesh source or decoded resident footprint exceeds the active tier budget. */
class LocalMeshBudgetExceededException(
    val maxBytes: Long,
    message: String = "Local mesh exceeds resident mesh budget",
) : IllegalArgumentException(message)

/** Tier-derived entry-count and resident-byte quota limits for session-scoped local meshes. */
data class LocalMeshBudget(
    val maxEntries: Int,
    val maxTotalBytes: Long,
)

/** Result of a [LocalMeshRegistry.trimMemory] or budget-tightening pass. */
data class LocalMeshTrimResult(
    val evictedMeshIds: List<UUID>,
    val objectRestores: List<LocalMeshObjectRestore>,
)

/**
 * Bounded, session-scoped client-only mesh registered for zero-L$ live prim and rigged attachment
 * preview (Firestorm Local Mesh parity).
 *
 * [id] is a synthetic UUID from [LocalMeshRegistry]'s reserved private namespace
 * (`LocalMeshRegistry.isLocalMeshId(id) == true`) and MUST NEVER be transmitted to a simulator
 * in `ObjectExtraParams`, `ObjectShape`, or `ObjectImage`.
 */
class LocalMeshEntry(
    val id: UUID,
    val displayName: String,
    val sourceFileName: String,
    val sourceBytes: ByteArray,
    val decodedLods: Map<String, LlMesh.Decoded>,
    val lodTriangleCounts: Map<MeshLodTier, Int>,
    val lodCustomFileNames: Map<MeshLodTier, String> = emptyMap(),
    val uploadOptions: MeshUploadOptions = MeshUploadOptions(),
    val isRigged: Boolean = false,
    val jointCount: Int = 0,
    val unknownJointCount: Int = 0,
    val boundsSize: FloatArray = floatArrayOf(1f, 1f, 1f),
    val sourceUri: String? = null,
    val lastModifiedMs: Long? = null,
    val createdAtMs: Long,
    val contentVersion: Long = 0L,
) {
    /** Triangle count of the highest LOD tier (`MeshLodTier.HIGH`). */
    val highTriangles: Int
        get() = lodTriangleCounts[MeshLodTier.HIGH] ?: 0

    /** Approximate resident heap bytes: source, decoded LODs, and retained upload geometry/skin. */
    val residentBytes: Long = sourceBytes.size.toLong() +
        decodedLods.values.sumOf { MeshFetcher.estimateDecodedMeshBytes(it) } +
        boundsSize.size.toLong() * Float.SIZE_BYTES +
        estimateRetainedUploadOptionsBytes(uploadOptions)
}

/**
 * The upload options retain parsed custom LOD and physics models independently of the decoded
 * render LODs. Count their vertex/skin arrays too. Shared parsed-model or skin identities within
 * an entry are counted once; different entries are deliberately accounted conservatively.
 */
private fun estimateRetainedUploadOptionsBytes(options: MeshUploadOptions): Long {
    val models = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<MeshUploadEncoder.ParsedModel, Boolean>())
    val skins = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<LlMesh.MeshSkin, Boolean>())
    var bytes = 0L

    fun countSkin(skin: LlMesh.MeshSkin?) {
        if (skin == null || !skins.add(skin)) return
        bytes += 64L + skin.bindShape.size.toLong() * Float.SIZE_BYTES
        bytes += skin.jointNames.sumOf { 40L + it.length.toLong() * 2L }
        bytes += skin.inverseBind.sumOf { 16L + it.size.toLong() * Float.SIZE_BYTES }
        bytes += skin.altInverseBind.orEmpty().sumOf { 16L + it.size.toLong() * Float.SIZE_BYTES }
    }

    fun countModel(model: MeshUploadEncoder.ParsedModel?) {
        if (model == null || !models.add(model)) return
        bytes += 96L
        for (submesh in model.submeshes) {
            bytes += 64L
            bytes += submesh.positions.size.toLong() * Float.SIZE_BYTES
            bytes += submesh.normals.size.toLong() * Float.SIZE_BYTES
            bytes += submesh.uvs.size.toLong() * Float.SIZE_BYTES
            bytes += submesh.diffuseColor.size.toLong() * Float.SIZE_BYTES
            bytes += submesh.indices.size.toLong() * Int.SIZE_BYTES
            bytes += (submesh.skinJoints?.size?.toLong() ?: 0L) * Int.SIZE_BYTES
            bytes += (submesh.skinWeights?.size?.toLong() ?: 0L) * Float.SIZE_BYTES
        }
        countSkin(model.skin)
    }

    for (tier in MeshLodTier.entries) {
        countModel(options.lodOption(tier).customModel)
    }
    countModel(options.customPhysicsModel)
    countSkin(options.skin)
    return bytes
}

/** Identifies a live scene object (prim, worn attachment, or client-only placeholder) bound to a local mesh. */
data class LocalMeshObjectBinding(
    val localId: Long,
    val localMeshId: UUID,
    val originalSculpt: SculptInfo?,
    val originalScale: Vec3? = null,
    val isPlaceholder: Boolean = false,
)

/** Describes an object whose mesh should be restored (or removed if placeholder) locally. */
data class LocalMeshObjectRestore(
    val localId: Long,
    val originalSculpt: SculptInfo?,
    val originalScale: Vec3? = null,
    val isPlaceholder: Boolean = false,
)

/**
 * Session-scoped registry of client-only Local Meshes (Firestorm `vjlocalmesh.h` parity).
 *
 * - Assigns synthetic UUIDs in a reserved client-only namespace (`4c504c4d-4c4d-4...`) so
 *   outbound packet guards and [MeshFetcher] can recognize them statelessly in O(1).
 * - Stores pre-decoded four-tier `LlMesh.Decoded` payloads (`high_lod`, `medium_lod`, `low_lod`,
 *   `lowest_lod`) alongside source bytes, custom LOD overrides, and rigging options for instant
 *   zero-network rendering and one-tap promotion to the paid upload flow.
 * - Tracks per-object original [SculptInfo] bindings so live prims and attachments can be reverted
 *   cleanly on Clear, Remove, eviction, logout, or grid switch.
 */
class LocalMeshRegistry(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalBytes: Long = DEFAULT_MAX_TOTAL_BYTES,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val onEvictedObjects: (List<LocalMeshObjectRestore>) -> Unit = {},
) {
    private val lock = Any()
    private val sequence = AtomicLong(1L)
    private val placeholderSequence = AtomicLong(1L)
    private val entries = LinkedHashMap<UUID, LocalMeshEntry>()
    private val objectBindings = LinkedHashMap<Long, LocalMeshObjectBinding>()

    @Volatile
    private var _maxEntries: Int = maxEntries.coerceAtLeast(1)

    @Volatile
    private var _maxTotalBytes: Long = maxTotalBytes.coerceAtLeast(1L)

    val maxEntries: Int get() = _maxEntries
    val maxTotalBytes: Long get() = _maxTotalBytes

    private val _entriesFlow = MutableStateFlow<List<LocalMeshEntry>>(emptyList())

    /** Observable list of active session-scoped local meshes (newest last). */
    val activeEntries: StateFlow<List<LocalMeshEntry>> = _entriesFlow.asStateFlow()

    private val _bindingsFlow = MutableStateFlow<List<LocalMeshObjectBinding>>(emptyList())

    /** Observable list of active object local mesh bindings. */
    val activeBindings: StateFlow<List<LocalMeshObjectBinding>> = _bindingsFlow.asStateFlow()

    /** Total resident JVM heap bytes currently held by registered local meshes. */
    val totalResidentBytes: Long
        get() = synchronized(lock) { entries.values.sumOf { it.residentBytes } }

    /** Number of registered local meshes in the current session. */
    val size: Int
        get() = synchronized(lock) { entries.size }

    /** Allocate a unique client-only placeholder object localId. */
    fun nextPlaceholderLocalId(): Long = PLACEHOLDER_LOCAL_ID_BASE + placeholderSequence.getAndIncrement()

    /**
     * Register a new local mesh entry and enforce active [maxEntries] / [maxTotalBytes] budgets.
     * Returns the registered [LocalMeshEntry] and any evicted synthetic mesh UUIDs for GPU cleanup.
     * Throws before mutating the registry when a single entry exceeds the active resident budget.
     */
    fun register(
        displayName: String,
        sourceFileName: String,
        sourceBytes: ByteArray,
        decodedLods: Map<String, LlMesh.Decoded>,
        lodTriangleCounts: Map<MeshLodTier, Int>,
        lodCustomFileNames: Map<MeshLodTier, String> = emptyMap(),
        uploadOptions: MeshUploadOptions = MeshUploadOptions(),
        isRigged: Boolean = false,
        jointCount: Int = 0,
        unknownJointCount: Int = 0,
        boundsSize: FloatArray = floatArrayOf(1f, 1f, 1f),
        sourceUri: String? = null,
        lastModifiedMs: Long? = null,
    ): Pair<LocalMeshEntry, List<UUID>> {
        require(decodedLods.isNotEmpty()) { "Local mesh must have at least one decoded LOD" }
        val activeMaxBytes = maxTotalBytes
        if (sourceBytes.size.toLong() > activeMaxBytes) {
            throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh source exceeds resident mesh budget")
        }
        val cleanName = displayName.trim().ifBlank { sourceFileName.ifBlank { "Local Mesh" } }.take(63)
        val entry = LocalMeshEntry(
            id = nextSyntheticUuid(),
            displayName = cleanName,
            sourceFileName = sourceFileName.ifBlank { "$cleanName.dae" },
            sourceBytes = sourceBytes.copyOf(),
            decodedLods = LinkedHashMap(decodedLods),
            lodTriangleCounts = LinkedHashMap(lodTriangleCounts),
            lodCustomFileNames = LinkedHashMap(lodCustomFileNames),
            uploadOptions = uploadOptions,
            isRigged = isRigged,
            jointCount = jointCount,
            unknownJointCount = unknownJointCount,
            boundsSize = boundsSize.copyOf(),
            sourceUri = sourceUri,
            lastModifiedMs = lastModifiedMs,
            createdAtMs = clockMs(),
            contentVersion = 0L,
        )
        val trimResult = synchronized(lock) {
            // Never evict existing previews to admit a single entry that cannot fit.
            if (entry.residentBytes > _maxTotalBytes) {
                throw LocalMeshBudgetExceededException(_maxTotalBytes, "Local mesh exceeds resident mesh budget")
            }
            entries[entry.id] = entry
            val result = evictToLimitsLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedIds = setOf(entry.id),
            )
            if (result.evictedMeshIds.isEmpty()) {
                publishLocked()
            }
            result
        }
        if (trimResult.objectRestores.isNotEmpty()) {
            onEvictedObjects(trimResult.objectRestores)
        }
        return entry to trimResult.evictedMeshIds
    }

    /**
     * Replace the geometry, LODs, source bytes, and metadata for an existing synthetic
     * [localMeshId] in place without minting a new synthetic UUID.
     *
     * Preserves [LocalMeshEntry.id], [LocalMeshEntry.createdAtMs], and all active object bindings
     * while incrementing [LocalMeshEntry.contentVersion]. Returns `null` if [localMeshId] is not
     * registered. An oversized replacement throws before changing the prior entry or any bindings.
     */
    fun updateInPlace(
        localMeshId: UUID,
        sourceBytes: ByteArray? = null,
        decodedLods: Map<String, LlMesh.Decoded>,
        lodTriangleCounts: Map<MeshLodTier, Int>,
        lodCustomFileNames: Map<MeshLodTier, String>? = null,
        uploadOptions: MeshUploadOptions? = null,
        isRigged: Boolean,
        jointCount: Int,
        unknownJointCount: Int,
        boundsSize: FloatArray,
        lastModifiedMs: Long? = null,
        sourceFileName: String? = null,
        sourceUri: String? = null,
        expectedContentVersion: Long? = null,
    ): Pair<LocalMeshEntry, List<UUID>>? {
        if (!isLocalMeshId(localMeshId)) return null
        require(decodedLods.isNotEmpty()) { "Local mesh must have at least one decoded LOD" }
        val activeMaxBytes = maxTotalBytes
        if (sourceBytes != null && sourceBytes.size.toLong() > activeMaxBytes) {
            throw LocalMeshBudgetExceededException(activeMaxBytes, "Local mesh source exceeds resident mesh budget")
        }
        val trimResult = synchronized(lock) {
            val existing = entries[localMeshId] ?: return null
            if (expectedContentVersion != null && existing.contentVersion != expectedContentVersion) return null
            require(sourceFileName == null || sourceBytes != null) { "A new source identity requires source bytes" }
            if ((sourceBytes ?: existing.sourceBytes).size.toLong() > _maxTotalBytes) {
                throw LocalMeshBudgetExceededException(_maxTotalBytes, "Local mesh source exceeds resident mesh budget")
            }
            val updated = LocalMeshEntry(
                id = existing.id,
                displayName = existing.displayName,
                sourceFileName = sourceFileName ?: existing.sourceFileName,
                sourceBytes = sourceBytes?.copyOf() ?: existing.sourceBytes,
                decodedLods = LinkedHashMap(decodedLods),
                lodTriangleCounts = LinkedHashMap(lodTriangleCounts),
                lodCustomFileNames = lodCustomFileNames?.let { LinkedHashMap(it) } ?: existing.lodCustomFileNames,
                uploadOptions = uploadOptions ?: existing.uploadOptions,
                isRigged = isRigged,
                jointCount = jointCount,
                unknownJointCount = unknownJointCount,
                boundsSize = boundsSize.copyOf(),
                sourceUri = if (sourceFileName != null) {
                    sourceUri?.takeIf(String::isNotBlank)
                } else {
                    sourceUri?.takeIf(String::isNotBlank) ?: existing.sourceUri
                },
                lastModifiedMs = if (sourceFileName != null) lastModifiedMs else lastModifiedMs ?: existing.lastModifiedMs,
                createdAtMs = existing.createdAtMs,
                contentVersion = existing.contentVersion + 1L,
            )
            // Recheck the active budget under the same lock before changing bindings or entries.
            if (updated.residentBytes > _maxTotalBytes) {
                throw LocalMeshBudgetExceededException(_maxTotalBytes, "Local mesh exceeds resident mesh budget")
            }
            entries[localMeshId] = updated
            val result = evictToLimitsLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedIds = setOf(localMeshId),
            )
            if (result.evictedMeshIds.isEmpty()) {
                publishLocked()
            }
            updated to result
        }
        val (updated, result) = trimResult
        if (result.objectRestores.isNotEmpty()) {
            onEvictedObjects(result.objectRestores)
        }
        return updated to result.evictedMeshIds
    }

    /** Look up a registered [LocalMeshEntry] by its synthetic [id]. */
    fun get(id: UUID): LocalMeshEntry? = synchronized(lock) { entries[id] }

    /**
     * Resolve a pre-decoded [LlMesh.Decoded] for synthetic [id] at [preferredLod] (falling back
     * through `high_lod` -> `medium_lod` -> `low_lod` -> `lowest_lod` if an exact tier is absent).
     * Returns `null` for non-synthetic UUIDs or unregistered local meshes.
     */
    fun resolveDecodedMesh(id: UUID, preferredLod: String = MeshFetcher.DEFAULT_LOD): LlMesh.Decoded? {
        if (!isLocalMeshId(id)) return null
        val entry = synchronized(lock) { entries[id] } ?: return null
        entry.decodedLods[preferredLod]?.let { return it }
        for (lod in LlMesh.LODS) {
            entry.decodedLods[lod]?.let { return it }
        }
        return entry.decodedLods.values.firstOrNull()
    }

    /**
     * Record a client-only binding of [localMeshId] onto [localId]. Preserves the earliest
     * non-synthetic [originalSculpt] so multiple successive previews still revert to the original
     * server mesh or prim shape.
     */
    fun bindObject(
        localId: Long,
        localMeshId: UUID,
        originalSculpt: SculptInfo?,
        originalScale: Vec3? = null,
        isPlaceholder: Boolean = false,
    ): Boolean {
        require(isLocalMeshId(localMeshId)) {
            "Expected synthetic local mesh UUID, got $localMeshId"
        }
        val safeOriginalSculpt = originalSculpt?.takeUnless { isLocalMeshId(it.assetId) }
        synchronized(lock) {
            if (!entries.containsKey(localMeshId)) return false
            val existing = objectBindings[localId]
            objectBindings[localId] = LocalMeshObjectBinding(
                localId = localId,
                localMeshId = localMeshId,
                originalSculpt = if (existing != null) existing.originalSculpt else safeOriginalSculpt,
                originalScale = existing?.originalScale ?: originalScale,
                isPlaceholder = existing?.isPlaceholder ?: isPlaceholder,
            )
            publishLocked()
            return true
        }
    }

    /** Unbind [localId] and return its restore info if it was bound to a local mesh. */
    fun unbindObject(localId: Long): LocalMeshObjectRestore? = synchronized(lock) {
        val removed = objectBindings.remove(localId) ?: return@synchronized null
        publishLocked()
        LocalMeshObjectRestore(
            localId = removed.localId,
            originalSculpt = removed.originalSculpt,
            originalScale = removed.originalScale,
            isPlaceholder = removed.isPlaceholder,
        )
    }

    /** Return the active local mesh binding for [localId], if any. */
    fun bindingForObject(localId: Long): LocalMeshObjectBinding? = synchronized(lock) {
        objectBindings[localId]
    }

    /** Return all object bindings currently referencing [localMeshId]. */
    fun bindingsForMesh(localMeshId: UUID): List<LocalMeshObjectBinding> = synchronized(lock) {
        objectBindings.values.filter { it.localMeshId == localMeshId }
    }

    /** Remove [localMeshId] and return all affected object restore records. */
    fun removeMesh(localMeshId: UUID): List<LocalMeshObjectRestore> = synchronized(lock) {
        val _ = entries.remove(localMeshId)
        val restores = ArrayList<LocalMeshObjectRestore>()
        val iter = objectBindings.entries.iterator()
        while (iter.hasNext()) {
            val binding = iter.next().value
            if (binding.localMeshId == localMeshId) {
                val _ = restores.add(
                    LocalMeshObjectRestore(
                        localId = binding.localId,
                        originalSculpt = binding.originalSculpt,
                        originalScale = binding.originalScale,
                        isPlaceholder = binding.isPlaceholder,
                    ),
                )
                iter.remove()
            }
        }
        publishLocked()
        restores
    }

    /** Clear all object bindings (e.g. on logout or region change) and return affected restores. */
    fun clearObjectBindings(): List<LocalMeshObjectRestore> = synchronized(lock) {
        if (objectBindings.isEmpty()) return@synchronized emptyList()
        val restores = objectBindings.values.map { binding ->
            LocalMeshObjectRestore(
                localId = binding.localId,
                originalSculpt = binding.originalSculpt,
                originalScale = binding.originalScale,
                isPlaceholder = binding.isPlaceholder,
            )
        }
        objectBindings.clear()
        publishLocked()
        restores
    }

    /** Clear all registered local meshes and object bindings; returns all cleared synthetic UUIDs and restores. */
    fun clear(): LocalMeshTrimResult = synchronized(lock) {
        val evictedIds = entries.keys.toList()
        val restores = objectBindings.values.map { binding ->
            LocalMeshObjectRestore(
                localId = binding.localId,
                originalSculpt = binding.originalSculpt,
                originalScale = binding.originalScale,
                isPlaceholder = binding.isPlaceholder,
            )
        }
        entries.clear()
        objectBindings.clear()
        publishLocked()
        LocalMeshTrimResult(
            evictedMeshIds = evictedIds,
            objectRestores = restores,
        )
    }

    /** Update active entry-count and resident-byte budgets and evict oldest entries exceeding them. */
    fun updateBudget(
        maxEntries: Int,
        maxTotalBytes: Long,
    ): LocalMeshTrimResult {
        val clampedEntries = maxEntries.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(1L)
        val result = synchronized(lock) {
            _maxEntries = clampedEntries
            _maxTotalBytes = clampedBytes
            evictToLimitsLocked(
                targetMaxEntries = clampedEntries,
                targetMaxBytes = clampedBytes,
                protectedIds = emptySet(),
            )
        }
        if (result.objectRestores.isNotEmpty()) {
            onEvictedObjects(result.objectRestores)
        }
        return result
    }

    /** Release local mesh memory under OS memory pressure. */
    fun trimMemory(aggressive: Boolean): LocalMeshTrimResult {
        val result = synchronized(lock) {
            if (entries.isEmpty() && objectBindings.isEmpty()) {
                return@synchronized LocalMeshTrimResult(emptyList(), emptyList())
            }
            if (aggressive) {
                clear()
            } else {
                evictToLimitsLocked(
                    targetMaxEntries = (_maxEntries / 2).coerceAtLeast(1),
                    targetMaxBytes = (_maxTotalBytes / 2L).coerceAtLeast(1L),
                    protectedIds = emptySet(),
                )
            }
        }
        if (result.objectRestores.isNotEmpty()) {
            onEvictedObjects(result.objectRestores)
        }
        return result
    }

    private fun evictToLimitsLocked(
        targetMaxEntries: Int,
        targetMaxBytes: Long,
        protectedIds: Set<UUID>,
    ): LocalMeshTrimResult {
        val evictedIds = ArrayList<UUID>()
        val restores = ArrayList<LocalMeshObjectRestore>()
        var bytes = entries.values.sumOf { it.residentBytes }
        val iter = entries.entries.iterator()
        while (iter.hasNext() && (entries.size > targetMaxEntries || bytes > targetMaxBytes)) {
            val oldest = iter.next()
            if (oldest.key in protectedIds) continue
            iter.remove()
            bytes -= oldest.value.residentBytes
            val _ = evictedIds.add(oldest.key)
            val bindIter = objectBindings.entries.iterator()
            while (bindIter.hasNext()) {
                val binding = bindIter.next().value
                if (binding.localMeshId == oldest.key) {
                    val _ = restores.add(
                        LocalMeshObjectRestore(
                            localId = binding.localId,
                            originalSculpt = binding.originalSculpt,
                            originalScale = binding.originalScale,
                            isPlaceholder = binding.isPlaceholder,
                        ),
                    )
                    bindIter.remove()
                }
            }
        }
        if (evictedIds.isNotEmpty()) {
            publishLocked()
        }
        return LocalMeshTrimResult(
            evictedMeshIds = evictedIds,
            objectRestores = restores,
        )
    }

    private fun nextSyntheticUuid(): UUID = generateSyntheticUuid(sequence.getAndIncrement(), clockMs())

    private fun publishLocked() {
        _entriesFlow.value = entries.values.toList()
        _bindingsFlow.value = objectBindings.values.toList()
    }

    companion object {
        const val DEFAULT_MAX_ENTRIES: Int = 12
        const val DEFAULT_MAX_TOTAL_BYTES: Long = 64L * 1024L * 1024L
        const val CONSTRAINED_MAX_ENTRIES: Int = 4
        const val CONSTRAINED_MAX_TOTAL_BYTES: Long = 16L * 1024L * 1024L

        /** Base localId for client-only placeholder mesh objects (positive 32-bit safe range). */
        const val PLACEHOLDER_LOCAL_ID_BASE: Long = 0x7FFF_0000L

        /** Sculpt type byte for Second Life mesh prims (`SculptKind.MESH`). */
        const val SCULPT_TYPE_MESH: Int = 5

        /**
         * Reserved 52-bit prefix (`4c504c4d-4c4d-4...` = ASCII `"LPLM-LM"` + UUID v4 nibble).
         * Any UUID matching this mask is strictly client-only and must never leave the device.
         */
        private const val LOCAL_MESH_UUID_PREFIX_MASK: Long = -0x1000L // 0xFFFF_FFFF_FFFF_F000L
        private const val LOCAL_MESH_UUID_PREFIX_MSB: Long = 0x4C50_4C4D_4C4D_4000L
        private const val LOCAL_MESH_UUID_VARIANT_LSB: Long = Long.MIN_VALUE // RFC 4122 variant 10xx

        /** Derive tier-scoped entry-count and resident-byte limits from [deviceTier]. */
        fun budgetForTier(deviceTier: DeviceTier): LocalMeshBudget = when (deviceTier) {
            DeviceTier.CONSTRAINED -> LocalMeshBudget(
                maxEntries = CONSTRAINED_MAX_ENTRIES,
                maxTotalBytes = CONSTRAINED_MAX_TOTAL_BYTES,
            )

            DeviceTier.STANDARD, DeviceTier.HIGH_END -> LocalMeshBudget(
                maxEntries = DEFAULT_MAX_ENTRIES,
                maxTotalBytes = DEFAULT_MAX_TOTAL_BYTES,
            )
        }

        /** Create a [LocalMeshRegistry] configured with [budgetForTier] for [deviceTier], optionally clamped to [maxTotalBytesCap]. */
        fun forDeviceTier(
            deviceTier: DeviceTier,
            clockMs: () -> Long = System::currentTimeMillis,
            maxTotalBytesCap: Long? = null,
            onEvictedObjects: (List<LocalMeshObjectRestore>) -> Unit = {},
        ): LocalMeshRegistry {
            val budget = budgetForTier(deviceTier)
            val resolvedMaxTotalBytes = maxTotalBytesCap
                ?.let { minOf(budget.maxTotalBytes, it) }
                ?: budget.maxTotalBytes
            return LocalMeshRegistry(
                maxEntries = budget.maxEntries,
                maxTotalBytes = resolvedMaxTotalBytes,
                clockMs = clockMs,
                onEvictedObjects = onEvictedObjects,
            )
        }

        /** Generate a synthetic UUID in the reserved `4c504c4d-4c4d-4...` client-only namespace. */
        fun generateSyntheticUuid(sequence: Long, timestampMs: Long): UUID {
            val msb = LOCAL_MESH_UUID_PREFIX_MSB or (sequence and 0x0FFFL)
            val lsb = LOCAL_MESH_UUID_VARIANT_LSB or ((timestampMs and 0x3FFF_FFFF_FFFFL) shl 16) or (sequence and 0xFFFFL)
            return UUID(msb, lsb)
        }

        /** O(1) stateless check whether [uuid] belongs to the synthetic local mesh namespace. */
        fun isLocalMeshId(uuid: UUID): Boolean = (uuid.mostSignificantBits and LOCAL_MESH_UUID_PREFIX_MASK) == LOCAL_MESH_UUID_PREFIX_MSB &&
            (uuid.leastSignificantBits ushr 62) == 2L

        /** True when [localId] was allocated for a client-only local mesh placeholder prim. */
        fun isPlaceholderLocalId(localId: Long): Boolean = localId >= PLACEHOLDER_LOCAL_ID_BASE && localId <= 0x7FFF_FFFFL

        /** True when [sculpt] references a synthetic local mesh UUID. */
        fun containsSyntheticUuid(sculpt: SculptInfo?): Boolean = sculpt != null && isLocalMeshId(sculpt.assetId)

        /**
         * True when a raw `ObjectExtraParams` payload for `PARAMS_SCULPT` (`0x30`) starts with a
         * 16-byte synthetic local mesh UUID.
         */
        fun containsSyntheticUuidInExtraParam(paramType: Int, paramData: ByteArray): Boolean {
            if (paramType != PARAMS_SCULPT || paramData.size < 16) return false
            var msb = 0L
            var lsb = 0L
            for (i in 0 until 8) {
                msb = (msb shl 8) or (paramData[i].toLong() and 0xFFL)
                lsb = (lsb shl 8) or (paramData[8 + i].toLong() and 0xFFL)
            }
            return isLocalMeshId(UUID(msb, lsb))
        }
    }
}

/** Insert or replace a client-only local object (e.g. Local Mesh placeholder) and bump [SceneStore.version]. */
fun SceneStore.putObjectLocal(obj: SimObject) {
    val prev = objects.put(obj.localId, obj)
    onObjectReplaced(prev, obj)
    recordMediaAndWaterDirty(prev, obj)
    if (isLightRelevantReplacement(prev, obj)) lightVersion++
    bumpStructuralVersion()
    version++
}
