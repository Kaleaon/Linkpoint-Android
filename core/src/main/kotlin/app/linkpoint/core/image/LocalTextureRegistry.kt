package app.linkpoint.core.image

import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.TextureEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/**
 * Bounded, session-scoped client-only texture registered for zero-L$ prim face preview.
 *
 * [id] is a synthetic UUID from [LocalTextureRegistry]'s reserved private namespace
 * (`isLocalTextureId(id) == true`) and MUST NEVER be transmitted to a simulator in `ObjectImage`
 * or `ModifyMaterialParams`.
 */
class LocalTextureEntry(
    val id: UUID,
    val displayName: String,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val textureData: TextureData,
    val pngBytes: ByteArray,
    val createdAtMs: Long,
) {
    /** Approximate resident pixel memory across all mip levels in bytes. */
    val mipPixelBytes: Long = textureData.levels.sumOf { it.size.toLong() }

    /** Retained encoded PNG payload bytes held for thumbnails and Upload Studio promotion. */
    val pngByteCount: Long = pngBytes.size.toLong()

    /** Total approximate resident heap memory (mip-chain pixel buffers + retained PNG bytes). */
    val totalBytes: Long = mipPixelBytes + pngByteCount

    /**
     * Approximate resident memory in bytes across all mip levels plus retained [pngBytes].
     * Kept as an alias of [totalBytes] for callers inspecting entry byte weight.
     */
    val pixelBytes: Long = totalBytes
}

/** Result of trimming or tightening tier limits on [LocalTextureRegistry]. */
data class LocalTextureTrimResult(
    val evictedIds: List<UUID>,
    val restoredFaces: List<LocalTextureFaceRestore>,
)

/** Identifies a single prim face bound to a local texture override. */
data class LocalTextureFaceBinding(
    val localId: Long,
    val faceIndex: Int,
    val localTextureId: UUID,
    val originalServerTextureId: UUID,
)

/** Describes a face whose texture should be restored to [originalServerTextureId] after removal. */
data class LocalTextureFaceRestore(
    val localId: Long,
    val faceIndex: Int,
    val originalServerTextureId: UUID,
)

/** Describes a face promoted from a local preview texture to a confirmed server asset UUID. */
data class LocalTextureFacePromotion(
    val localId: Long,
    val faceIndex: Int,
    val serverAssetId: UUID,
)

/**
 * Session-scoped registry of client-only Local Textures (Firestorm Local Texture parity).
 *
 * - Assigns synthetic UUIDs in a reserved client-only namespace so packet guards can reject them
 *   statelessly in O(1) even after disconnect or registry reset.
 * - Enforces power-of-two dimension caps (`<= 1024 px`) and bounded memory budgets (`MAX_ENTRIES`
 *   and `MAX_TOTAL_PIXEL_BYTES`), evicting the oldest entries when limits are exceeded.
 * - Tracks per-prim-face bindings `(localId, faceIndex)` along with each face's original server
 *   texture UUID so simulator packets (`ObjectImage`) can always be sanitized and local previews
 *   can be cleanly reverted or promoted to a real server asset UUID upon confirmed upload.
 */
class LocalTextureRegistry(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalPixelBytes: Long = DEFAULT_MAX_TOTAL_PIXEL_BYTES,
    maxDimension: Int = MAX_DIMENSION,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val sequence = AtomicLong(1L)
    private val entries = LinkedHashMap<UUID, LocalTextureEntry>()
    private val faceBindings = LinkedHashMap<FaceKey, LocalTextureFaceBinding>()

    @Volatile private var _maxEntries: Int = maxEntries.coerceAtLeast(1)

    @Volatile private var _maxTotalBytes: Long = maxTotalPixelBytes.coerceAtLeast(1L)

    @Volatile private var _maxDimension: Int = maxDimension.coerceIn(1, MAX_DIMENSION)

    private val _entriesFlow = MutableStateFlow<List<LocalTextureEntry>>(emptyList())

    /** Observable list of active session-scoped local textures (newest last). */
    val activeEntries: StateFlow<List<LocalTextureEntry>> = _entriesFlow.asStateFlow()

    private val _bindingsFlow = MutableStateFlow<List<LocalTextureFaceBinding>>(emptyList())

    /** Observable list of active prim-face local texture bindings. */
    val activeBindings: StateFlow<List<LocalTextureFaceBinding>> = _bindingsFlow.asStateFlow()

    private data class FaceKey(
        val localId: Long,
        val faceIndex: Int,
    )

    /** Active maximum number of local texture entries allowed in this session. */
    val maxEntries: Int
        get() = _maxEntries

    /** Active maximum combined heap bytes (mip chains + retained PNG copies) allowed in this session. */
    val maxTotalBytes: Long
        get() = _maxTotalBytes

    /** Active maximum texture edge dimension in pixels enforced by this registry. */
    val maxDimension: Int
        get() = _maxDimension

    /** Total approximate heap bytes (mip chains + retained PNG copies) currently held. */
    val totalBytes: Long
        get() = synchronized(lock) { entries.values.sumOf { it.totalBytes } }

    /** Total approximate resident bytes (mip chains + retained PNG copies) currently held. */
    val totalPixelBytes: Long
        get() = totalBytes

    /** Number of registered local textures in the current session. */
    val size: Int
        get() = synchronized(lock) { entries.size }

    /**
     * Register a bounded power-of-two RGBA8 bottom-up local texture and return its synthetic entry
     * along with any evicted synthetic UUIDs that callers should evict from GPU texture caches.
     */
    fun register(
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
    ): Pair<LocalTextureEntry, List<UUID>> {
        val activeMaxDim = _maxDimension
        require(width in 1..activeMaxDim && isPowerOfTwo(width)) {
            "Local texture width must be a power of two in 1..$activeMaxDim (got $width)"
        }
        require(height in 1..activeMaxDim && isPowerOfTwo(height)) {
            "Local texture height must be a power of two in 1..$activeMaxDim (got $height)"
        }
        val expectedBytes = width.toLong() * height.toLong() * 4L
        require(rgbaBottomUp.size.toLong() == expectedBytes) {
            "Expected $expectedBytes RGBA8 bytes for ${width}x$height, got ${rgbaBottomUp.size}"
        }
        val cleanName = displayName.trim().ifBlank { "Local Texture" }.take(63)
        val levels = TextureOps.mipChain(rgbaBottomUp, width, height)
        val textureData = TextureData(
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            levels = levels,
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = max(width, height),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.SRGB_COLOR,
            isTopDown = false,
        )
        val syntheticId = nextSyntheticUuid()
        val entry = LocalTextureEntry(
            id = syntheticId,
            displayName = cleanName,
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            textureData = textureData,
            pngBytes = pngBytes.copyOf(),
            createdAtMs = clockMs(),
        )
        val evictedIds = ArrayList<UUID>()
        synchronized(lock) {
            entries[syntheticId] = entry
            val _ = evictToBudgetLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedId = syntheticId,
                evictedIdsOut = evictedIds,
                restoresOut = null,
            )
            publishLocked()
        }
        return entry to evictedIds
    }

    /**
     * Update dimension, entry count, and byte limits to match [tier] and immediately evict any
     * existing entries that exceed the tightened dimension or heap budgets.
     *
     * Returns evicted synthetic UUIDs (for GPU cache eviction) and affected prim faces whose
     * original server texture UUIDs should be restored locally.
     */
    fun updateTierLimits(tier: TextureMemoryTier): LocalTextureTrimResult = synchronized(lock) {
        val nextMaxDim = maxDimensionForTier(tier)
        val nextMaxEntries = maxEntriesForTier(tier)
        val nextMaxBytes = maxTotalBytesForTier(tier)
        _maxDimension = nextMaxDim
        _maxEntries = nextMaxEntries
        _maxTotalBytes = nextMaxBytes

        val evictedIds = ArrayList<UUID>()
        val restores = ArrayList<LocalTextureFaceRestore>()

        val oversizedIds = entries.values
            .filter { it.width > nextMaxDim || it.height > nextMaxDim }
            .map { it.id }
        for (id in oversizedIds) {
            evictEntryLocked(id, evictedIds, restores)
        }
        val _ = evictToBudgetLocked(
            targetMaxEntries = nextMaxEntries,
            targetMaxBytes = nextMaxBytes,
            protectedId = null,
            evictedIdsOut = evictedIds,
            restoresOut = restores,
        )
        if (evictedIds.isNotEmpty()) {
            publishLocked()
        }
        LocalTextureTrimResult(evictedIds = evictedIds, restoredFaces = restores)
    }

    /**
     * Release local texture memory under Android memory pressure.
     *
     * - When [aggressive] is `true`, evicts all local textures and returns all affected prim faces
     *   so callers can restore their original server textures and evict GPU allocations.
     * - When [aggressive] is `false`, evicts all unbound local textures first while preserving
     *   actively bound prim faces when within half the active budget; if remaining bound textures
     *   still exceed half the budget, evicts the oldest bound entries until within budget.
     */
    fun trimMemory(aggressive: Boolean): LocalTextureTrimResult = synchronized(lock) {
        if (entries.isEmpty()) {
            return LocalTextureTrimResult(emptyList(), emptyList())
        }
        val evictedIds = ArrayList<UUID>()
        val restores = ArrayList<LocalTextureFaceRestore>()
        if (aggressive) {
            val allIds = entries.keys.toList()
            for (id in allIds) {
                evictEntryLocked(id, evictedIds, restores)
            }
            publishLocked()
            return LocalTextureTrimResult(evictedIds = evictedIds, restoredFaces = restores)
        }

        val boundIds = faceBindings.values.mapTo(HashSet()) { it.localTextureId }
        val unboundIds = entries.keys.filter { it !in boundIds }
        for (id in unboundIds) {
            evictEntryLocked(id, evictedIds, restores)
        }

        val halfEntries = (_maxEntries / 2).coerceAtLeast(1)
        val halfBytes = (_maxTotalBytes / 2L).coerceAtLeast(1L)
        val _ = evictToBudgetLocked(
            targetMaxEntries = halfEntries,
            targetMaxBytes = halfBytes,
            protectedId = null,
            evictedIdsOut = evictedIds,
            restoresOut = restores,
            preserveAtLeastOneBound = true,
        )
        if (evictedIds.isNotEmpty()) {
            publishLocked()
        }
        LocalTextureTrimResult(evictedIds = evictedIds, restoredFaces = restores)
    }

    /** Look up a registered [LocalTextureEntry] by its synthetic [id]. */
    fun get(id: UUID): LocalTextureEntry? = synchronized(lock) { entries[id] }

    /** Resolve decoded GPU-ready [TextureData] for [id], or `null` if not a registered local texture. */
    fun resolveTextureData(id: UUID): TextureData? {
        if (!isLocalTextureId(id)) return null
        return synchronized(lock) { entries[id]?.textureData }
    }

    /**
     * Record a client-only binding of [localTextureId] onto `(localId, faceIndex)`.
     *
     * Preserves the earliest non-synthetic [originalServerTextureId] for that face so repeated
     * local-texture swaps still know which real server UUID to restore or emit in sanitized packets.
     */
    fun bindFace(
        localId: Long,
        faceIndex: Int,
        localTextureId: UUID,
        originalServerTextureId: UUID,
    ): Boolean {
        require(isLocalTextureId(localTextureId)) {
            "Expected synthetic local texture UUID, got $localTextureId"
        }
        val safeOriginal = if (isLocalTextureId(originalServerTextureId)) {
            Llsd.NIL_UUID
        } else {
            originalServerTextureId
        }
        synchronized(lock) {
            if (!entries.containsKey(localTextureId)) return false
            val key = FaceKey(localId, faceIndex)
            val preservedOriginal = faceBindings[key]?.originalServerTextureId ?: safeOriginal
            faceBindings[key] = LocalTextureFaceBinding(
                localId = localId,
                faceIndex = faceIndex,
                localTextureId = localTextureId,
                originalServerTextureId = preservedOriginal,
            )
            publishLocked()
            return true
        }
    }

    /** Unbind a single prim face and return its original server texture UUID if it was bound. */
    fun unbindFace(localId: Long, faceIndex: Int): UUID? = synchronized(lock) {
        val removed = faceBindings.remove(FaceKey(localId, faceIndex))
        if (removed != null) publishLocked()
        removed?.originalServerTextureId
    }

    /** Return the active binding for `(localId, faceIndex)`, if any. */
    fun bindingForFace(localId: Long, faceIndex: Int): LocalTextureFaceBinding? = synchronized(lock) {
        faceBindings[FaceKey(localId, faceIndex)]
    }

    /** Return all active bindings targeting [localTextureId]. */
    fun bindingsForTexture(localTextureId: UUID): List<LocalTextureFaceBinding> = synchronized(lock) {
        faceBindings.values.filter { it.localTextureId == localTextureId }
    }

    /** Return the original server texture UUID for `(localId, faceIndex)` if currently overridden. */
    fun originalServerTextureId(localId: Long, faceIndex: Int): UUID? = synchronized(lock) {
        faceBindings[FaceKey(localId, faceIndex)]?.originalServerTextureId
    }

    /**
     * Remove a registered local texture and unbind all prim faces referencing it.
     * Returns the list of faces whose original server texture should be restored locally.
     */
    fun removeTexture(localTextureId: UUID): List<LocalTextureFaceRestore> = synchronized(lock) {
        val _ = entries.remove(localTextureId)
        val restores = ArrayList<LocalTextureFaceRestore>()
        val it = faceBindings.entries.iterator()
        while (it.hasNext()) {
            val binding = it.next().value
            if (binding.localTextureId == localTextureId) {
                val _ = restores.add(
                    LocalTextureFaceRestore(
                        localId = binding.localId,
                        faceIndex = binding.faceIndex,
                        originalServerTextureId = binding.originalServerTextureId,
                    ),
                )
                it.remove()
            }
        }
        publishLocked()
        restores
    }

    /**
     * Promote [localTextureId] to a confirmed [serverAssetId] after grid upload succeeds.
     * Removes the local texture entry and all its bindings, returning every bound face so the
     * caller can apply [serverAssetId] to the simulator via `ObjectImage`.
     */
    fun promoteTexture(
        localTextureId: UUID,
        serverAssetId: UUID,
    ): List<LocalTextureFacePromotion> {
        require(!isLocalTextureId(serverAssetId)) {
            "Server asset UUID cannot be a synthetic local texture UUID ($serverAssetId)"
        }
        return synchronized(lock) {
            val _ = entries.remove(localTextureId)
            val promotions = ArrayList<LocalTextureFacePromotion>()
            val it = faceBindings.entries.iterator()
            while (it.hasNext()) {
                val binding = it.next().value
                if (binding.localTextureId == localTextureId) {
                    val _ = promotions.add(
                        LocalTextureFacePromotion(
                            localId = binding.localId,
                            faceIndex = binding.faceIndex,
                            serverAssetId = serverAssetId,
                        ),
                    )
                    it.remove()
                }
            }
            publishLocked()
            promotions
        }
    }

    /**
     * Sanitize a [TextureEntry] before sending an `ObjectImage` packet to the simulator so that
     * NO synthetic local texture UUID can ever be transmitted over the network.
     *
     * Any face (or default) carrying a synthetic local UUID is replaced with its recorded original
     * server UUID (or [Llsd.NIL_UUID] if none was recorded).
     */
    fun sanitizeForSimulator(
        localId: Long,
        textureEntry: TextureEntry,
    ): TextureEntry = synchronized(lock) {
        val sanitizedDefault = if (isLocalTextureId(textureEntry.default.textureId)) {
            val fallback = faceBindings[FaceKey(localId, -1)]?.originalServerTextureId
                ?: faceBindings[FaceKey(localId, 0)]?.originalServerTextureId
                ?: Llsd.NIL_UUID
            textureEntry.default.copy(textureId = fallback)
        } else {
            textureEntry.default
        }
        val explicitKeys = textureEntry.explicitFaces
        var changed = sanitizedDefault !== textureEntry.default
        val sanitizedFaces = HashMap<Int, FaceAppearance>(explicitKeys.size)
        for (faceIdx in explicitKeys) {
            val face = textureEntry.face(faceIdx)
            if (isLocalTextureId(face.textureId)) {
                val fallback = faceBindings[FaceKey(localId, faceIdx)]?.originalServerTextureId
                    ?: faceBindings[FaceKey(localId, -1)]?.originalServerTextureId
                    ?: sanitizedDefault.textureId
                sanitizedFaces[faceIdx] = face.copy(textureId = fallback)
                changed = true
            } else {
                sanitizedFaces[faceIdx] = face
            }
        }
        if (!changed) {
            textureEntry
        } else {
            TextureEntry(default = sanitizedDefault, faces = sanitizedFaces)
        }
    }

    /**
     * Clear all session-scoped local textures and face bindings (called on disconnect, logout,
     * or region change). Returns all cleared synthetic UUIDs so renderers can evict GPU memory.
     */
    fun clear(): Set<UUID> = synchronized(lock) {
        val cleared = entries.keys.toSet()
        entries.clear()
        faceBindings.clear()
        publishLocked()
        cleared
    }

    private fun evictEntryLocked(
        id: UUID,
        evictedIdsOut: MutableList<UUID>,
        restoresOut: MutableList<LocalTextureFaceRestore>?,
    ) {
        val removed = entries.remove(id) ?: return
        val _ = removed
        val _ = evictedIdsOut.add(id)
        val bindIter = faceBindings.entries.iterator()
        while (bindIter.hasNext()) {
            val binding = bindIter.next().value
            if (binding.localTextureId == id) {
                if (restoresOut != null) {
                    val _ = restoresOut.add(
                        LocalTextureFaceRestore(
                            localId = binding.localId,
                            faceIndex = binding.faceIndex,
                            originalServerTextureId = binding.originalServerTextureId,
                        ),
                    )
                }
                bindIter.remove()
            }
        }
    }

    private fun evictToBudgetLocked(
        targetMaxEntries: Int,
        targetMaxBytes: Long,
        protectedId: UUID?,
        evictedIdsOut: MutableList<UUID>,
        restoresOut: MutableList<LocalTextureFaceRestore>?,
        preserveAtLeastOneBound: Boolean = false,
    ): Int {
        var bytes = entries.values.sumOf { it.totalBytes }
        var evictedCount = 0
        if (entries.size <= targetMaxEntries && bytes <= targetMaxBytes) {
            return 0
        }
        val boundIds = faceBindings.values.mapTo(HashSet()) { it.localTextureId }
        // Pass 1: evict oldest unbound entries first so actively bound prim faces survive when possible.
        val unboundCandidates = entries.keys.filter { it != protectedId && it !in boundIds }
        for (id in unboundCandidates) {
            if (entries.size <= targetMaxEntries && bytes <= targetMaxBytes) break
            val entryBytes = entries[id]?.totalBytes ?: continue
            evictEntryLocked(id, evictedIdsOut, restoresOut)
            bytes -= entryBytes
            evictedCount += 1
        }
        // Pass 2: if still over budget, evict oldest remaining entries (excluding protectedId).
        val remainingCandidates = entries.keys.filter { it != protectedId }
        for (id in remainingCandidates) {
            if (entries.size <= targetMaxEntries && bytes <= targetMaxBytes) break
            if (preserveAtLeastOneBound && entries.size <= 1) break
            val entryBytes = entries[id]?.totalBytes ?: continue
            evictEntryLocked(id, evictedIdsOut, restoresOut)
            bytes -= entryBytes
            evictedCount += 1
        }
        return evictedCount
    }

    private fun nextSyntheticUuid(): UUID {
        val seq = sequence.getAndIncrement()
        val msb = LOCAL_UUID_PREFIX_MSB or (seq and 0x0FFFL)
        val lsb = LOCAL_UUID_VARIANT_LSB or ((clockMs() and 0x3FFF_FFFF_FFFFL) shl 16) or (seq and 0xFFFFL)
        return UUID(msb, lsb)
    }

    private fun publishLocked() {
        _entriesFlow.value = entries.values.toList()
        _bindingsFlow.value = faceBindings.values.toList()
    }

    companion object {
        const val MAX_DIMENSION: Int = 1024
        const val CONSTRAINED_MAX_DIMENSION: Int = 256
        const val DEFAULT_MAX_ENTRIES: Int = 16
        const val CONSTRAINED_MAX_ENTRIES: Int = 6
        const val DEFAULT_MAX_TOTAL_PIXEL_BYTES: Long = 32L * 1024L * 1024L
        const val CONSTRAINED_MAX_TOTAL_BYTES: Long = 4L * 1024L * 1024L

        fun maxDimensionForTier(tier: TextureMemoryTier): Int = when (tier) {
            TextureMemoryTier.CONSTRAINED -> CONSTRAINED_MAX_DIMENSION
            TextureMemoryTier.STANDARD -> MAX_DIMENSION
        }

        fun maxEntriesForTier(tier: TextureMemoryTier): Int = when (tier) {
            TextureMemoryTier.CONSTRAINED -> CONSTRAINED_MAX_ENTRIES
            TextureMemoryTier.STANDARD -> DEFAULT_MAX_ENTRIES
        }

        fun maxTotalBytesForTier(tier: TextureMemoryTier): Long = when (tier) {
            TextureMemoryTier.CONSTRAINED -> CONSTRAINED_MAX_TOTAL_BYTES
            TextureMemoryTier.STANDARD -> DEFAULT_MAX_TOTAL_PIXEL_BYTES
        }

        /** Create a [LocalTextureRegistry] sized for the given [TextureMemoryTier]. */
        fun forMemoryTier(
            tier: TextureMemoryTier,
            clockMs: () -> Long = System::currentTimeMillis,
        ): LocalTextureRegistry = LocalTextureRegistry(
            maxEntries = maxEntriesForTier(tier),
            maxTotalPixelBytes = maxTotalBytesForTier(tier),
            maxDimension = maxDimensionForTier(tier),
            clockMs = clockMs,
        )

        /**
         * Reserved 52-bit prefix (`4c504c54-4c54-4...` = ASCII `"LPLT-LT"` + UUID v4 nibble).
         * Any UUID matching this mask is strictly client-only and must never leave the device.
         */
        private const val LOCAL_UUID_PREFIX_MASK: Long = -0x1000L // 0xFFFF_FFFF_FFFF_F000L
        private const val LOCAL_UUID_PREFIX_MSB: Long = 0x4C50_4C54_4C54_4000L
        private const val LOCAL_UUID_VARIANT_LSB: Long = Long.MIN_VALUE // RFC 4122 variant 10xx

        private val LOCAL_UUID_REGEX = Regex(
            pattern = "4c504c54-4c54-4[0-9a-f]{3}-[89ab][0-9a-f]{3}-[0-9a-f]{12}",
            option = RegexOption.IGNORE_CASE,
        )

        /** O(1) stateless check whether [uuid] belongs to the synthetic local texture namespace. */
        fun isLocalTextureId(uuid: UUID): Boolean = (uuid.mostSignificantBits and LOCAL_UUID_PREFIX_MASK) == LOCAL_UUID_PREFIX_MSB &&
            (uuid.leastSignificantBits ushr 62) == 2L

        /** True when [text] (such as a `gltf_json` override document) embeds a synthetic local UUID. */
        fun containsSyntheticUuid(text: String): Boolean = LOCAL_UUID_REGEX.containsMatchIn(text)

        /** True when [textureEntry] contains any synthetic local texture UUID on any face or default. */
        fun containsSyntheticUuid(textureEntry: TextureEntry): Boolean {
            if (isLocalTextureId(textureEntry.default.textureId)) return true
            return textureEntry.explicitFaces.any { isLocalTextureId(textureEntry.face(it).textureId) }
        }

        /** True when [value] is a positive power of two. */
        fun isPowerOfTwo(value: Int): Boolean = value > 0 && (value and (value - 1)) == 0
    }
}
