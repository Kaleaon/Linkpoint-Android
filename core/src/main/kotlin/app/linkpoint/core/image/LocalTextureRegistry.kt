package app.linkpoint.core.image

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.llsd.Llsd
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.MaterialOverride
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.max

/** Tier-derived dimension, entry-count, resident-byte, and on-disk quota limits for local textures. */
data class LocalTextureBudget(
    val maxDimension: Int,
    val maxEntries: Int,
    val maxTotalBytes: Long,
    val maxDiskEntries: Int = LocalTextureRegistry.DEFAULT_MAX_DISK_ENTRIES,
    val maxDiskBytes: Long = LocalTextureRegistry.DEFAULT_MAX_DISK_BYTES,
)

/** Result of a [LocalTextureRegistry.trimMemory] or budget-tightening pass. */
data class LocalTextureTrimResult(
    val evictedTextureIds: List<UUID>,
    val faceRestores: List<LocalTextureFaceRestore>,
    val evictedMaterialIds: List<UUID> = emptyList(),
    val pbrFaceRestores: List<LocalPbrFaceRestore> = emptyList(),
    val clearedBomSlots: List<Int> = emptyList(),
)

/**
 * Bounded, session-scoped client-only texture registered for zero-L$ prim face and BoM preview.
 *
 * [id] is a synthetic UUID from [LocalTextureRegistry]'s reserved private namespace
 * (`isLocalTextureId(id) == true`) and MUST NEVER be transmitted to a simulator in `ObjectImage`,
 * `AgentSetAppearance`, or `ModifyMaterialParams`.
 */
class LocalTextureEntry(
    val id: UUID,
    val displayName: String,
    val width: Int,
    val height: Int,
    val hasAlpha: Boolean,
    val textureData: TextureData,
    val pngBytes: ByteArray = ByteArray(0),
    val createdAtMs: Long,
    val contentVersion: Long = 0L,
) {
    /** Approximate resident pixel memory across all mip levels in bytes. */
    val pixelBytes: Long = textureData.levels.sumOf { it.size.toLong() }

    /** Total resident JVM heap bytes retained by this entry (mip levels + any retained PNG bytes). */
    val residentBytes: Long = pixelBytes + pngBytes.size.toLong()
}

/** Identifies a client-only Bakes on Mesh channel override bound to a synthetic local texture. */
data class LocalBomChannelBinding(
    val bakedSlot: Int,
    val localTextureId: UUID,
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

/** How much of a local-texture promotion actually reached the simulator. */
enum class PromotionDispatchKind {
    /** No prim faces were bound, so there was nothing to dispatch. */
    NOTHING_BOUND,

    /** Every bound prim was sent the server texture UUID. */
    FULLY_DISPATCHED,

    /** Some bound prims were sent the server texture UUID, others were not. */
    PARTIALLY_DISPATCHED,

    /** Prims were bound but none were sent the server texture UUID. */
    NONE_DISPATCHED,
}

/**
 * Outcome of promoting a local texture to a confirmed server asset: [boundPrims] distinct
 * prims had bound faces, [dispatchedPrims] of them were actually sent `ObjectImage` while
 * connected. A local-only scene update is not dispatch, so callers must only claim the
 * promotion landed on the grid when [shouldClaimPromoted] is true.
 */
data class PromotionDispatchStatus(
    val boundPrims: Int,
    val dispatchedPrims: Int,
) {
    val kind: PromotionDispatchKind
        get() = when {
            boundPrims <= 0 -> PromotionDispatchKind.NOTHING_BOUND
            dispatchedPrims >= boundPrims -> PromotionDispatchKind.FULLY_DISPATCHED
            dispatchedPrims > 0 -> PromotionDispatchKind.PARTIALLY_DISPATCHED
            else -> PromotionDispatchKind.NONE_DISPATCHED
        }

    val shouldClaimPromoted: Boolean
        get() = kind == PromotionDispatchKind.FULLY_DISPATCHED

    companion object {
        /** Build a status with untrusted counts clamped to a coherent range. */
        fun of(
            boundPrims: Int,
            dispatchedPrims: Int,
        ): PromotionDispatchStatus {
            val bound = boundPrims.coerceAtLeast(0)
            return PromotionDispatchStatus(
                boundPrims = bound,
                dispatchedPrims = dispatchedPrims.coerceIn(0, bound),
            )
        }
    }
}

/**
 * Session-scoped client-only PBR material entry referencing synthetic local texture UUIDs for
 * Base Color, Normal, and packed ORM (shared by `METALLIC_ROUGHNESS` and `OCCLUSION`).
 *
 * [id] and all three component texture UUIDs belong to [LocalTextureRegistry]'s reserved private
 * namespace and MUST NEVER be transmitted to a simulator.
 */
data class LocalPbrMaterialEntry(
    val id: UUID,
    val displayName: String,
    val baseColorTextureId: UUID,
    val normalTextureId: UUID,
    val ormTextureId: UUID,
    val material: GltfMaterial,
    val params: PbrSynthesisParams,
    val createdAtMs: Long,
) {
    val textureIds: List<UUID>
        get() = listOf(baseColorTextureId, normalTextureId, ormTextureId)
}

/** Identifies a single prim face bound to a client-only local PBR material override. */
data class LocalPbrFaceBinding(
    val localId: Long,
    val faceIndex: Int,
    val localMaterialId: UUID,
    val originalServerMaterialId: UUID?,
    val originalServerOverride: MaterialOverride?,
)

/** Describes a face whose PBR material/override should be restored locally after removal/eviction. */
data class LocalPbrFaceRestore(
    val localId: Long,
    val faceIndex: Int,
    val originalServerMaterialId: UUID?,
    val originalServerOverride: MaterialOverride?,
)

/** Describes a face promoted from a local PBR material preview to a confirmed server material asset UUID. */
data class LocalPbrFacePromotion(
    val localId: Long,
    val faceIndex: Int,
    val serverMaterialAssetId: UUID,
)

/**
 * Session-scoped registry of client-only Local Textures (Firestorm Local Texture parity).
 *
 * - Assigns synthetic UUIDs in a reserved client-only namespace so packet guards can reject them
 *   statelessly in O(1) even after disconnect or registry reset.
 * - Enforces tier-scoped power-of-two dimension caps (`<= maxDimension`, bounded by [MAX_DIMENSION])
 *   and bounded resident-memory budgets ([maxEntries] and [maxTotalBytes]), accounting for both
 *   mip-chain pixel bytes and any retained PNG bytes, evicting the oldest entries when limits are
 *   exceeded.
 * - Tracks per-prim-face bindings `(localId, faceIndex)` along with each face's original server
 *   texture UUID so simulator packets (`ObjectImage`) can always be sanitized and local previews
 *   can be cleanly reverted or promoted to a real server asset UUID upon confirmed upload.
 */
class LocalTextureRegistry(
    maxEntries: Int = DEFAULT_MAX_ENTRIES,
    maxTotalPixelBytes: Long = DEFAULT_MAX_TOTAL_PIXEL_BYTES,
    maxDimension: Int = MAX_DIMENSION,
    private val clockMs: () -> Long = System::currentTimeMillis,
    private val onEvictedFaces: (List<LocalTextureFaceRestore>) -> Unit = {},
    private val externalTextureExists: (UUID) -> Boolean = { false },
    private val onEvictedPbrFaces: (List<LocalPbrFaceRestore>) -> Unit = {},
    private val onClearedBomSlots: (List<Int>) -> Unit = {},
) : LocalTextureStore {
    private val lock = Any()
    private val sequence = AtomicLong(1L)
    private val entries = LinkedHashMap<UUID, LocalTextureEntry>()
    private val faceBindings = LinkedHashMap<FaceKey, LocalTextureFaceBinding>()
    private val bomBindings = LinkedHashMap<Int, LocalBomChannelBinding>()
    private val pbrMaterials = LinkedHashMap<UUID, LocalPbrMaterialEntry>()
    private val pbrFaceBindings = LinkedHashMap<FaceKey, LocalPbrFaceBinding>()

    @Volatile
    private var _maxDimension: Int = maxDimension.coerceIn(1, MAX_DIMENSION)

    @Volatile
    private var _maxEntries: Int = maxEntries.coerceAtLeast(1)

    @Volatile
    private var _maxTotalBytes: Long = maxTotalPixelBytes.coerceAtLeast(1L)

    /** Active tier-scoped maximum width/height for registered local textures. */
    override val maxDimension: Int get() = _maxDimension

    /** Active tier-scoped maximum number of retained local texture entries. */
    override val maxEntries: Int get() = _maxEntries

    /** Active tier-scoped maximum resident bytes (mip levels + any retained PNG bytes). */
    override val maxTotalBytes: Long get() = _maxTotalBytes

    private val _entriesFlow = MutableStateFlow<List<LocalTextureEntry>>(emptyList())

    /** Observable list of active session-scoped local textures (newest last). */
    override val activeEntries: StateFlow<List<LocalTextureEntry>> = _entriesFlow.asStateFlow()

    private val _bindingsFlow = MutableStateFlow<List<LocalTextureFaceBinding>>(emptyList())

    /** Observable list of active prim-face local texture bindings. */
    val activeBindings: StateFlow<List<LocalTextureFaceBinding>> = _bindingsFlow.asStateFlow()

    private val _bomBindingsFlow = MutableStateFlow<List<LocalBomChannelBinding>>(emptyList())

    /** Observable list of active client-only BoM channel local texture preview bindings. */
    val activeBomBindings: StateFlow<List<LocalBomChannelBinding>> = _bomBindingsFlow.asStateFlow()

    private val _pbrMaterialsFlow = MutableStateFlow<List<LocalPbrMaterialEntry>>(emptyList())

    /** Observable list of active session-scoped local PBR materials (newest last). */
    val activePbrMaterials: StateFlow<List<LocalPbrMaterialEntry>> = _pbrMaterialsFlow.asStateFlow()

    private val _pbrBindingsFlow = MutableStateFlow<List<LocalPbrFaceBinding>>(emptyList())

    /** Observable list of active prim-face local PBR material bindings. */
    val activePbrBindings: StateFlow<List<LocalPbrFaceBinding>> = _pbrBindingsFlow.asStateFlow()

    private data class FaceKey(
        val localId: Long,
        val faceIndex: Int,
    )

    /** Total mip-chain pixel bytes currently held by registered local textures. */
    val totalPixelBytes: Long
        get() = synchronized(lock) { entries.values.sumOf { it.pixelBytes } }

    /** Total resident JVM heap bytes (mip levels + any retained PNG bytes) currently held. */
    override val totalResidentBytes: Long
        get() = synchronized(lock) { entries.values.sumOf { it.residentBytes } }

    /** Number of registered local textures in the current session. */
    override val size: Int
        get() = synchronized(lock) { entries.size }

    /**
     * Reconfigure active dimension, entry-count, and resident-byte budgets (e.g. when runtime
     * GPU probing reclassifies [DeviceTier]). Evicts oldest entries that exceed the new caps and
     * notifies [onEvictedFaces] for any affected prim faces.
     */
    override fun updateBudget(
        maxDimension: Int,
        maxEntries: Int,
        maxTotalBytes: Long,
    ): LocalTextureTrimResult {
        val clampedDim = maxDimension.coerceIn(1, MAX_DIMENSION)
        val clampedEntries = maxEntries.coerceAtLeast(1)
        val clampedBytes = maxTotalBytes.coerceAtLeast(1L)
        val result = synchronized(lock) {
            _maxDimension = clampedDim
            _maxEntries = clampedEntries
            _maxTotalBytes = clampedBytes
            evictToLimitsLocked(
                targetMaxEntries = clampedEntries,
                targetMaxBytes = clampedBytes,
                protectedIds = emptySet(),
            )
        }
        if (result.faceRestores.isNotEmpty()) {
            onEvictedFaces(result.faceRestores)
        }
        if (result.pbrFaceRestores.isNotEmpty()) {
            onEvictedPbrFaces(result.pbrFaceRestores)
        }
        if (result.clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(result.clearedBomSlots)
        }
        return result
    }

    /**
     * Release local texture memory under OS memory pressure.
     *
     * - When [aggressive] is `false`, halves the active entry-count and resident-byte ceilings
     *   and evicts oldest entries until resident usage fits within the halved budget.
     * - When [aggressive] is `true`, clears all local textures, local PBR materials, and face bindings.
     *
     * Returns all evicted synthetic UUIDs (for GPU eviction) and affected prim faces (for local
     * restoration without sending simulator packets).
     */
    override fun trimMemory(aggressive: Boolean): LocalTextureTrimResult {
        val result = synchronized(lock) {
            if (entries.isEmpty() && faceBindings.isEmpty() && bomBindings.isEmpty() && pbrMaterials.isEmpty() && pbrFaceBindings.isEmpty()) {
                return@synchronized LocalTextureTrimResult(emptyList(), emptyList())
            }
            if (aggressive) {
                val evictedIds = entries.keys.toList()
                val evictedMatIds = pbrMaterials.keys.toList()
                val clearedBom = bomBindings.keys.toList()
                val restores = faceBindings.values.map { binding ->
                    LocalTextureFaceRestore(
                        localId = binding.localId,
                        faceIndex = binding.faceIndex,
                        originalServerTextureId = binding.originalServerTextureId,
                    )
                }
                val pbrRestores = pbrFaceBindings.values.map { binding ->
                    LocalPbrFaceRestore(
                        localId = binding.localId,
                        faceIndex = binding.faceIndex,
                        originalServerMaterialId = binding.originalServerMaterialId,
                        originalServerOverride = binding.originalServerOverride,
                    )
                }
                entries.clear()
                faceBindings.clear()
                bomBindings.clear()
                pbrMaterials.clear()
                pbrFaceBindings.clear()
                publishLocked()
                LocalTextureTrimResult(
                    evictedTextureIds = evictedIds,
                    faceRestores = restores,
                    evictedMaterialIds = evictedMatIds,
                    pbrFaceRestores = pbrRestores,
                    clearedBomSlots = clearedBom,
                )
            } else {
                val targetEntries = (_maxEntries / 2).coerceAtLeast(1)
                val targetBytes = (_maxTotalBytes / 2L).coerceAtLeast(1L)
                evictToLimitsLocked(
                    targetMaxEntries = targetEntries,
                    targetMaxBytes = targetBytes,
                    protectedIds = emptySet(),
                )
            }
        }
        if (result.clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(result.clearedBomSlots)
        }
        return result
    }

    /**
     * Register a bounded power-of-two RGBA8 bottom-up local texture and return its synthetic entry
     * along with any evicted synthetic UUIDs that callers should evict from GPU texture caches.
     *
     * Inputs larger than the active tier's [maxDimension] are automatically box-downsampled to fit
     * [maxDimension] before mip-chain generation.
     */
    override fun register(
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
        usage: TextureUsage,
    ): Pair<LocalTextureEntry, List<UUID>> {
        val entry = buildTextureEntry(
            displayName = displayName,
            width = width,
            height = height,
            rgbaBottomUp = rgbaBottomUp,
            hasAlpha = hasAlpha,
            pngBytes = pngBytes,
            usage = usage,
        )
        val trimResult = synchronized(lock) {
            entries[entry.id] = entry
            val result = evictToLimitsLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedIds = setOf(entry.id),
            )
            // Always publish because the new entry was added even if nothing was evicted.
            if (result.evictedTextureIds.isEmpty()) {
                publishLocked()
            }
            result
        }
        if (trimResult.faceRestores.isNotEmpty()) {
            onEvictedFaces(trimResult.faceRestores)
        }
        if (trimResult.pbrFaceRestores.isNotEmpty()) {
            onEvictedPbrFaces(trimResult.pbrFaceRestores)
        }
        if (trimResult.clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(trimResult.clearedBomSlots)
        }
        return entry to trimResult.evictedTextureIds
    }

    /**
     * Replace the RGBA8 pixel data, regenerated mip chain, and PNG export bytes for an existing
     * synthetic [localTextureId] in place without minting a new synthetic UUID.
     *
     * Preserves [LocalTextureEntry.id], [LocalTextureEntry.displayName], [LocalTextureEntry.createdAtMs],
     * all prim-face bindings, and all BoM channel bindings while enforcing the active tier-scoped
     * [maxDimension] and [maxTotalBytes] caps. Returns `null` if [localTextureId] is not registered.
     */
    fun updatePixels(
        localTextureId: UUID,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray = ByteArray(0),
        usage: TextureUsage? = null,
    ): Pair<LocalTextureEntry, List<UUID>>? {
        if (!isLocalTextureId(localTextureId)) return null
        val existing = synchronized(lock) { entries[localTextureId] } ?: return null
        val effectiveUsage = usage ?: existing.textureData.usage
        val updated = buildTextureEntry(
            displayName = existing.displayName,
            width = width,
            height = height,
            rgbaBottomUp = rgbaBottomUp,
            hasAlpha = hasAlpha,
            pngBytes = pngBytes,
            usage = effectiveUsage,
            existingId = existing.id,
            createdAtMs = existing.createdAtMs,
            contentVersion = existing.contentVersion + 1L,
        )
        val trimResult = synchronized(lock) {
            if (!entries.containsKey(localTextureId)) return null
            entries[localTextureId] = updated
            val result = evictToLimitsLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedIds = setOf(localTextureId),
            )
            if (result.evictedTextureIds.isEmpty()) {
                publishLocked()
            }
            result
        }
        if (trimResult.faceRestores.isNotEmpty()) {
            onEvictedFaces(trimResult.faceRestores)
        }
        if (trimResult.pbrFaceRestores.isNotEmpty()) {
            onEvictedPbrFaces(trimResult.pbrFaceRestores)
        }
        if (trimResult.clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(trimResult.clearedBomSlots)
        }
        return updated to trimResult.evictedTextureIds
    }

    /**
     * Atomically register a synthesized PBR material pack (Base Color, Normal, and packed ORM)
     * within the active tier-scoped `maxDimension`, `maxEntries`, and `maxTotalBytes` budgets.
     *
     * All three textures are protected from evicting each other during budget enforcement. Returns
     * the new [LocalPbrMaterialEntry] along with any evicted synthetic texture UUIDs for GPU cleanup.
     */
    fun registerPbrMaterial(
        displayName: String,
        maps: SynthesizedPbrMaps,
    ): Pair<LocalPbrMaterialEntry, List<UUID>> {
        val cleanName = displayName.trim().ifBlank { "Local PBR Material" }.take(52)
        val baseEntry = buildTextureEntry(
            displayName = "$cleanName (Base)",
            width = maps.size,
            height = maps.size,
            rgbaBottomUp = maps.baseColorRgbaBottomUp,
            hasAlpha = false,
            pngBytes = ByteArray(0),
            usage = TextureUsage.SRGB_COLOR,
        )
        val normalEntry = buildTextureEntry(
            displayName = "$cleanName (Normal)",
            width = maps.size,
            height = maps.size,
            rgbaBottomUp = maps.normalRgbaBottomUp,
            hasAlpha = false,
            pngBytes = ByteArray(0),
            usage = TextureUsage.LINEAR_DATA,
        )
        val ormEntry = buildTextureEntry(
            displayName = "$cleanName (ORM)",
            width = maps.size,
            height = maps.size,
            rgbaBottomUp = maps.ormRgbaBottomUp,
            hasAlpha = false,
            pngBytes = ByteArray(0),
            usage = TextureUsage.LINEAR_DATA,
        )
        val materialId = nextSyntheticUuid()
        val material = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            metallicFactor = 1f,
            roughnessFactor = 1f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseEntry.id,
                TextureSlot.NORMAL to normalEntry.id,
                TextureSlot.METALLIC_ROUGHNESS to ormEntry.id,
                TextureSlot.OCCLUSION to ormEntry.id,
            ),
            normalScale = 1f,
            occlusionStrength = 1f,
        )
        val pbrEntry = LocalPbrMaterialEntry(
            id = materialId,
            displayName = cleanName,
            baseColorTextureId = baseEntry.id,
            normalTextureId = normalEntry.id,
            ormTextureId = ormEntry.id,
            material = material,
            params = maps.params,
            createdAtMs = clockMs(),
        )
        val protected = setOf(baseEntry.id, normalEntry.id, ormEntry.id)
        val trimResult = synchronized(lock) {
            entries[baseEntry.id] = baseEntry
            entries[normalEntry.id] = normalEntry
            entries[ormEntry.id] = ormEntry
            pbrMaterials[materialId] = pbrEntry
            val result = evictToLimitsLocked(
                targetMaxEntries = _maxEntries,
                targetMaxBytes = _maxTotalBytes,
                protectedIds = protected,
            )
            if (result.evictedTextureIds.isEmpty()) {
                publishLocked()
            }
            result
        }
        if (trimResult.faceRestores.isNotEmpty()) {
            onEvictedFaces(trimResult.faceRestores)
        }
        if (trimResult.pbrFaceRestores.isNotEmpty()) {
            onEvictedPbrFaces(trimResult.pbrFaceRestores)
        }
        if (trimResult.clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(trimResult.clearedBomSlots)
        }
        return pbrEntry to trimResult.evictedTextureIds
    }

    private fun buildTextureEntry(
        displayName: String,
        width: Int,
        height: Int,
        rgbaBottomUp: ByteArray,
        hasAlpha: Boolean,
        pngBytes: ByteArray,
        usage: TextureUsage,
        existingId: UUID? = null,
        createdAtMs: Long = clockMs(),
        contentVersion: Long = 0L,
    ): LocalTextureEntry {
        require(width in 1..MAX_DIMENSION && isPowerOfTwo(width)) {
            "Local texture width must be a power of two in 1..$MAX_DIMENSION (got $width)"
        }
        require(height in 1..MAX_DIMENSION && isPowerOfTwo(height)) {
            "Local texture height must be a power of two in 1..$MAX_DIMENSION (got $height)"
        }
        val expectedBytes = width.toLong() * height.toLong() * 4L
        require(rgbaBottomUp.size.toLong() == expectedBytes) {
            "Expected $expectedBytes RGBA8 bytes for ${width}x$height, got ${rgbaBottomUp.size}"
        }
        val activeMaxDim = _maxDimension
        val capped = if (width > activeMaxDim || height > activeMaxDim) {
            TextureOps.downsampleToMaxDimension(
                img = J2kImage(width = width, height = height, components = 4, data = rgbaBottomUp),
                targetMaxDimension = activeMaxDim,
                usage = usage,
            )
        } else {
            null
        }
        val finalWidth = capped?.width ?: width
        val finalHeight = capped?.height ?: height
        val finalRgba = capped?.data ?: rgbaBottomUp
        val cleanName = displayName.trim().ifBlank { "Local Texture" }.take(63)
        val levels = TextureOps.mipChain(finalRgba, finalWidth, finalHeight, usage)
        val isFullyTransparent = isRgbaFullyTransparent(finalRgba, hasAlpha)
        val textureData = TextureData(
            width = finalWidth,
            height = finalHeight,
            hasAlpha = hasAlpha,
            levels = levels,
            isFullyTransparent = isFullyTransparent,
            isPreviewMip = false,
            targetMaxDimension = max(finalWidth, finalHeight),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = usage,
            isTopDown = false,
        )
        val syntheticId = existingId ?: nextSyntheticUuid()
        return LocalTextureEntry(
            id = syntheticId,
            displayName = cleanName,
            width = finalWidth,
            height = finalHeight,
            hasAlpha = hasAlpha,
            textureData = textureData,
            pngBytes = if (pngBytes.isEmpty()) ByteArray(0) else pngBytes.copyOf(),
            createdAtMs = createdAtMs,
            contentVersion = contentVersion,
        )
    }

    private fun evictToLimitsLocked(
        targetMaxEntries: Int,
        targetMaxBytes: Long,
        protectedIds: Set<UUID>,
    ): LocalTextureTrimResult {
        val evictedIds = ArrayList<UUID>()
        val restores = ArrayList<LocalTextureFaceRestore>()
        val evictedMatIds = ArrayList<UUID>()
        val pbrRestores = ArrayList<LocalPbrFaceRestore>()
        val clearedBomSlots = ArrayList<Int>()
        var bytes = entries.values.sumOf { it.residentBytes }
        val iterator = entries.entries.iterator()
        while (iterator.hasNext() && (entries.size > targetMaxEntries || bytes > targetMaxBytes)) {
            val oldest = iterator.next()
            if (oldest.key in protectedIds) continue
            iterator.remove()
            bytes -= oldest.value.residentBytes
            val _ = evictedIds.add(oldest.key)
            val bindIter = faceBindings.entries.iterator()
            while (bindIter.hasNext()) {
                val binding = bindIter.next().value
                if (binding.localTextureId == oldest.key) {
                    val _ = restores.add(
                        LocalTextureFaceRestore(
                            localId = binding.localId,
                            faceIndex = binding.faceIndex,
                            originalServerTextureId = binding.originalServerTextureId,
                        ),
                    )
                    bindIter.remove()
                }
            }
            removeBomBindingsForTextureLocked(oldest.key, clearedBomSlots)
            cascadePbrEvictionForTextureLocked(oldest.key, evictedMatIds, pbrRestores)
        }
        if (evictedIds.isNotEmpty() || evictedMatIds.isNotEmpty() || clearedBomSlots.isNotEmpty()) {
            publishLocked()
        }
        return LocalTextureTrimResult(
            evictedTextureIds = evictedIds,
            faceRestores = restores,
            evictedMaterialIds = evictedMatIds,
            pbrFaceRestores = pbrRestores,
            clearedBomSlots = clearedBomSlots,
        )
    }

    private fun removeBomBindingsForTextureLocked(
        localTextureId: UUID,
        clearedSlotsOut: MutableList<Int>? = null,
    ) {
        val bomIter = bomBindings.entries.iterator()
        while (bomIter.hasNext()) {
            val binding = bomIter.next().value
            if (binding.localTextureId == localTextureId) {
                clearedSlotsOut?.let { val _ = it.add(binding.bakedSlot) }
                bomIter.remove()
            }
        }
    }

    private fun cascadePbrEvictionForTextureLocked(
        evictedTextureId: UUID,
        evictedMatIds: MutableList<UUID>,
        pbrRestores: MutableList<LocalPbrFaceRestore>,
    ) {
        val matIter = pbrMaterials.entries.iterator()
        while (matIter.hasNext()) {
            val matEntry = matIter.next().value
            if (evictedTextureId in matEntry.textureIds) {
                matIter.remove()
                val _ = evictedMatIds.add(matEntry.id)
                collectPbrFaceRestoresLocked(matEntry.id, pbrRestores)
            }
        }
    }

    private fun collectPbrFaceRestoresLocked(
        localMaterialId: UUID,
        out: MutableList<LocalPbrFaceRestore>,
    ) {
        val bindIter = pbrFaceBindings.entries.iterator()
        while (bindIter.hasNext()) {
            val binding = bindIter.next().value
            if (binding.localMaterialId == localMaterialId) {
                val _ = out.add(
                    LocalPbrFaceRestore(
                        localId = binding.localId,
                        faceIndex = binding.faceIndex,
                        originalServerMaterialId = binding.originalServerMaterialId,
                        originalServerOverride = binding.originalServerOverride,
                    ),
                )
                bindIter.remove()
            }
        }
    }

    /** Look up a registered [LocalTextureEntry] by its synthetic [id]. */
    override fun get(id: UUID): LocalTextureEntry? = synchronized(lock) { entries[id] }

    /** Look up a registered [LocalPbrMaterialEntry] by its synthetic [id]. */
    fun getPbrMaterial(id: UUID): LocalPbrMaterialEntry? = synchronized(lock) { pbrMaterials[id] }

    /** Resolve a client-only [GltfMaterial] for [id], or `null` if not a registered local PBR material. */
    fun resolvePbrMaterial(id: UUID): GltfMaterial? {
        if (!isLocalTextureId(id)) return null
        return synchronized(lock) { pbrMaterials[id]?.material }
    }

    /** Resolve decoded GPU-ready [TextureData] for [id], or `null` if not a registered local texture. */
    override fun resolveTextureData(id: UUID): TextureData? {
        if (!isLocalTextureId(id)) return null
        return synchronized(lock) { entries[id]?.textureData }
    }

    /** Return retained PNG bytes for [id], or `null` if none are held in memory. */
    override fun readPngBytes(id: UUID): ByteArray? = synchronized(lock) {
        entries[id]?.pngBytes?.takeIf { it.isNotEmpty() }
    }

    /**
     * Record a client-only binding of [localMaterialId] onto `(localId, faceIndex)`.
     * Preserves the earliest non-synthetic [originalServerMaterialId] and [originalServerOverride].
     */
    fun bindPbrFace(
        localId: Long,
        faceIndex: Int,
        localMaterialId: UUID,
        originalServerMaterialId: UUID?,
        originalServerOverride: MaterialOverride?,
    ): Boolean {
        require(isLocalTextureId(localMaterialId)) {
            "Expected synthetic local PBR material UUID, got $localMaterialId"
        }
        val safeOriginalId = originalServerMaterialId?.takeUnless { isLocalTextureId(it) }
        synchronized(lock) {
            if (!pbrMaterials.containsKey(localMaterialId)) return false
            val key = FaceKey(localId, faceIndex)
            val existing = pbrFaceBindings[key]
            pbrFaceBindings[key] = LocalPbrFaceBinding(
                localId = localId,
                faceIndex = faceIndex,
                localMaterialId = localMaterialId,
                originalServerMaterialId = existing?.originalServerMaterialId ?: safeOriginalId,
                originalServerOverride = if (existing != null) existing.originalServerOverride else originalServerOverride,
            )
            publishLocked()
            return true
        }
    }

    /** Unbind a single prim face's local PBR preview and return its restore info if bound. */
    fun unbindPbrFace(localId: Long, faceIndex: Int): LocalPbrFaceRestore? = synchronized(lock) {
        val removed = pbrFaceBindings.remove(FaceKey(localId, faceIndex)) ?: return@synchronized null
        publishLocked()
        LocalPbrFaceRestore(
            localId = removed.localId,
            faceIndex = removed.faceIndex,
            originalServerMaterialId = removed.originalServerMaterialId,
            originalServerOverride = removed.originalServerOverride,
        )
    }

    /** Return the active local PBR binding for `(localId, faceIndex)`, if any. */
    fun pbrBindingForFace(localId: Long, faceIndex: Int): LocalPbrFaceBinding? = synchronized(lock) {
        pbrFaceBindings[FaceKey(localId, faceIndex)]
    }

    /** Return all active prim-face bindings targeting [localMaterialId]. */
    fun pbrBindingsForMaterial(localMaterialId: UUID): List<LocalPbrFaceBinding> = synchronized(lock) {
        pbrFaceBindings.values.filter { it.localMaterialId == localMaterialId }
    }

    /**
     * Remove a registered local PBR material and its three component textures, returning all
     * removed synthetic texture UUIDs (for GPU cleanup) and affected prim faces (for local restore).
     */
    fun removePbrMaterial(localMaterialId: UUID): Pair<List<UUID>, List<LocalPbrFaceRestore>> = synchronized(lock) {
        val removed = pbrMaterials.remove(localMaterialId)
        val removedTexIds = ArrayList<UUID>()
        val restores = ArrayList<LocalPbrFaceRestore>()
        collectPbrFaceRestoresLocked(localMaterialId, restores)
        if (removed != null) {
            for (texId in removed.textureIds) {
                if (entries.remove(texId) != null) {
                    val _ = removedTexIds.add(texId)
                }
            }
        }
        publishLocked()
        removedTexIds to restores
    }

    /**
     * Promote [localMaterialId] to a confirmed [serverMaterialAssetId] after pack upload succeeds.
     * Removes the local PBR material, its component textures, and all its face bindings, returning
     * the removed texture UUIDs (for GPU eviction) and the list of bound faces to promote.
     */
    fun promotePbrMaterial(
        localMaterialId: UUID,
        serverMaterialAssetId: UUID,
    ): Pair<List<UUID>, List<LocalPbrFacePromotion>> {
        require(!isLocalTextureId(serverMaterialAssetId)) {
            "Server material asset UUID cannot be a synthetic local UUID ($serverMaterialAssetId)"
        }
        return synchronized(lock) {
            val removed = pbrMaterials.remove(localMaterialId)
            val removedTexIds = ArrayList<UUID>()
            if (removed != null) {
                for (texId in removed.textureIds) {
                    if (entries.remove(texId) != null) {
                        val _ = removedTexIds.add(texId)
                    }
                }
            }
            val promotions = ArrayList<LocalPbrFacePromotion>()
            val it = pbrFaceBindings.entries.iterator()
            while (it.hasNext()) {
                val binding = it.next().value
                if (binding.localMaterialId == localMaterialId) {
                    val _ = promotions.add(
                        LocalPbrFacePromotion(
                            localId = binding.localId,
                            faceIndex = binding.faceIndex,
                            serverMaterialAssetId = serverMaterialAssetId,
                        ),
                    )
                    it.remove()
                }
            }
            publishLocked()
            removedTexIds to promotions
        }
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
            if (!entries.containsKey(localTextureId) && !externalTextureExists(localTextureId)) return false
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
     * Record a client-only Bakes on Mesh preview override for [bakedSlot] (an official
     * `AvatarTextureSlots.*_BAKED` slot) pointing to [localTextureId].
     *
     * Does NOT mutate server-baked UUIDs or `AvatarAppearanceState` and never transmits over
     * simulator packets.
     */
    fun bindBomChannel(
        bakedSlot: Int,
        localTextureId: UUID,
    ): Boolean {
        require(isLocalTextureId(localTextureId)) {
            "Expected synthetic local texture UUID, got $localTextureId"
        }
        if (bakedSlot !in AvatarTextureSlots.BAKED_INDEX_TO_SLOT) return false
        synchronized(lock) {
            if (!entries.containsKey(localTextureId)) return false
            bomBindings[bakedSlot] = LocalBomChannelBinding(
                bakedSlot = bakedSlot,
                localTextureId = localTextureId,
            )
            publishLocked()
            return true
        }
    }

    /** Remove a client-only BoM channel preview override for [bakedSlot]. Returns true if removed. */
    fun unbindBomChannel(bakedSlot: Int): Boolean = synchronized(lock) {
        val removed = bomBindings.remove(bakedSlot) != null
        if (removed) publishLocked()
        removed
    }

    /** Return the active client-only BoM override binding for [bakedSlot], if any. */
    fun bomBindingForSlot(bakedSlot: Int): LocalBomChannelBinding? = synchronized(lock) {
        bomBindings[bakedSlot]
    }

    /**
     * Resolve the client-only synthetic local texture UUID bound to BoM [bakedSlot], or `null`
     * if no preview override is active or the entry was evicted.
     */
    fun resolveBomOverride(bakedSlot: Int): UUID? = synchronized(lock) {
        val id = bomBindings[bakedSlot]?.localTextureId ?: return@synchronized null
        if (entries.containsKey(id)) id else null
    }

    /** Return all active client-only BoM channel bindings targeting [localTextureId]. */
    fun bomBindingsForTexture(localTextureId: UUID): List<LocalBomChannelBinding> = synchronized(lock) {
        bomBindings.values.filter { it.localTextureId == localTextureId }
    }

    /**
     * Remove a registered local texture and unbind all prim faces referencing it.
     * Returns the list of faces whose original server texture should be restored locally.
     */
    override fun removeTexture(localTextureId: UUID): List<LocalTextureFaceRestore> {
        val (restores, pbrRestores, clearedBomSlots) = synchronized(lock) {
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
            val clearedBomSlots = ArrayList<Int>()
            removeBomBindingsForTextureLocked(localTextureId, clearedBomSlots)
            val evictedMats = ArrayList<UUID>()
            val pbrRestores = ArrayList<LocalPbrFaceRestore>()
            cascadePbrEvictionForTextureLocked(localTextureId, evictedMats, pbrRestores)
            publishLocked()
            Triple(restores, pbrRestores, clearedBomSlots)
        }
        if (pbrRestores.isNotEmpty()) {
            onEvictedPbrFaces(pbrRestores)
        }
        if (clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(clearedBomSlots)
        }
        return restores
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
        val (promotions, clearedBomSlots) = synchronized(lock) {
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
            val clearedBomSlots = ArrayList<Int>()
            removeBomBindingsForTextureLocked(localTextureId, clearedBomSlots)
            publishLocked()
            promotions to clearedBomSlots
        }
        if (clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(clearedBomSlots)
        }
        return promotions
    }

    /**
     * Sanitize a [TextureEntry] before sending an `ObjectImage` packet to the simulator so that
     * NO synthetic local texture UUID (or caller-specified disallowed UUID such as an unpromoted
     * bundled studio texture) can ever be transmitted over the network.
     *
     * Any face (or default) carrying a synthetic local UUID or a UUID in [disallowedIds] is
     * replaced with its recorded original server UUID (or [Llsd.NIL_UUID] if none was recorded).
     */
    fun sanitizeForSimulator(
        localId: Long,
        textureEntry: TextureEntry,
        disallowedIds: Set<UUID> = emptySet(),
    ): TextureEntry = synchronized(lock) {
        fun prohibited(id: UUID): Boolean = isLocalTextureId(id) || id in disallowedIds
        fun allowedFallback(id: UUID?): UUID? = id?.takeUnless(::prohibited)
        val sanitizedDefault = if (prohibited(textureEntry.default.textureId)) {
            val fallback = allowedFallback(faceBindings[FaceKey(localId, -1)]?.originalServerTextureId)
                ?: allowedFallback(faceBindings[FaceKey(localId, 0)]?.originalServerTextureId)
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
            if (prohibited(face.textureId)) {
                val fallback = allowedFallback(faceBindings[FaceKey(localId, faceIdx)]?.originalServerTextureId)
                    ?: allowedFallback(faceBindings[FaceKey(localId, -1)]?.originalServerTextureId)
                    ?: allowedFallback(sanitizedDefault.textureId)
                    ?: Llsd.NIL_UUID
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
     * Clear only transient online prim-face and BoM channel bindings without deleting registered
     * texture entries (used on logout or region change when textures are backed by
     * [StudioLocalAssetStore]). Returns all synthetic UUIDs that had active face or BoM bindings.
     */
    fun clearFaceBindings(): Set<UUID> {
        val (boundIds, clearedBomSlots) = synchronized(lock) {
            val boundIds = faceBindings.values.mapTo(LinkedHashSet()) { it.localTextureId }
            for (binding in pbrFaceBindings.values) {
                val mat = pbrMaterials[binding.localMaterialId]
                if (mat != null) {
                    val _ = boundIds.addAll(mat.textureIds)
                }
            }
            val clearedBomSlots = bomBindings.keys.toList()
            for (binding in bomBindings.values) {
                val _ = boundIds.add(binding.localTextureId)
            }
            if (faceBindings.isNotEmpty() || pbrFaceBindings.isNotEmpty() || bomBindings.isNotEmpty()) {
                faceBindings.clear()
                pbrFaceBindings.clear()
                bomBindings.clear()
                publishLocked()
            }
            boundIds to clearedBomSlots
        }
        if (clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(clearedBomSlots)
        }
        return boundIds
    }

    /**
     * Clear all session-scoped local textures and face bindings (called on disconnect, logout,
     * or region change). Returns all cleared synthetic UUIDs so renderers can evict GPU memory.
     */
    fun clear(): Set<UUID> {
        val (cleared, clearedBomSlots) = synchronized(lock) {
            val cleared = LinkedHashSet<UUID>(entries.size + faceBindings.size + bomBindings.size)
            val _ = cleared.addAll(entries.keys)
            for (binding in faceBindings.values) {
                val _ = cleared.add(binding.localTextureId)
            }
            val clearedBomSlots = bomBindings.keys.toList()
            for (binding in bomBindings.values) {
                val _ = cleared.add(binding.localTextureId)
            }
            entries.clear()
            faceBindings.clear()
            bomBindings.clear()
            pbrMaterials.clear()
            pbrFaceBindings.clear()
            publishLocked()
            cleared to clearedBomSlots
        }
        if (clearedBomSlots.isNotEmpty()) {
            onClearedBomSlots(clearedBomSlots)
        }
        return cleared
    }

    private fun nextSyntheticUuid(): UUID = generateSyntheticUuid(sequence.getAndIncrement(), clockMs())

    private fun publishLocked() {
        _entriesFlow.value = entries.values.toList()
        _bindingsFlow.value = faceBindings.values.toList()
        _bomBindingsFlow.value = bomBindings.values.toList()
        _pbrMaterialsFlow.value = pbrMaterials.values.toList()
        _pbrBindingsFlow.value = pbrFaceBindings.values.toList()
    }

    companion object {
        const val MAX_DIMENSION: Int = 1024
        const val DEFAULT_MAX_ENTRIES: Int = 16
        const val DEFAULT_MAX_TOTAL_PIXEL_BYTES: Long = 32L * 1024L * 1024L
        const val DEFAULT_MAX_TOTAL_BYTES: Long = DEFAULT_MAX_TOTAL_PIXEL_BYTES
        const val CONSTRAINED_MAX_ENTRIES: Int = 8
        const val CONSTRAINED_MAX_TOTAL_BYTES: Long = 4L * 1024L * 1024L
        const val CONSTRAINED_MAX_DISK_ENTRIES: Int = 32
        const val CONSTRAINED_MAX_DISK_BYTES: Long = 32L * 1024L * 1024L
        const val DEFAULT_MAX_DISK_ENTRIES: Int = 128
        const val DEFAULT_MAX_DISK_BYTES: Long = 128L * 1024L * 1024L

        /**
         * Derive tier-scoped dimension, entry-count, resident-byte, and on-disk quota limits from
         * [deviceTier] and [TextureMemoryTier].
         *
         * - [DeviceTier.CONSTRAINED]: 256 px max dimension, 8 RAM entries, 4 MiB resident cap,
         *   32 persisted disk entries, 32 MiB disk cap.
         * - [DeviceTier.STANDARD] / [DeviceTier.HIGH_END]: 1024 px max dimension, 16 RAM entries,
         *   32 MiB resident cap, 128 persisted disk entries, 128 MiB disk cap.
         */
        fun budgetForTier(deviceTier: DeviceTier): LocalTextureBudget {
            val memoryTier = TextureMemoryTier.fromDeviceTier(deviceTier)
            return when (deviceTier) {
                DeviceTier.CONSTRAINED -> LocalTextureBudget(
                    maxDimension = memoryTier.maxDimension.coerceIn(1, MAX_DIMENSION),
                    maxEntries = CONSTRAINED_MAX_ENTRIES,
                    maxTotalBytes = CONSTRAINED_MAX_TOTAL_BYTES,
                    maxDiskEntries = CONSTRAINED_MAX_DISK_ENTRIES,
                    maxDiskBytes = CONSTRAINED_MAX_DISK_BYTES,
                )

                DeviceTier.STANDARD, DeviceTier.HIGH_END -> LocalTextureBudget(
                    maxDimension = memoryTier.maxAllowedDimension.coerceIn(1, MAX_DIMENSION),
                    maxEntries = DEFAULT_MAX_ENTRIES,
                    maxTotalBytes = DEFAULT_MAX_TOTAL_BYTES,
                    maxDiskEntries = DEFAULT_MAX_DISK_ENTRIES,
                    maxDiskBytes = DEFAULT_MAX_DISK_BYTES,
                )
            }
        }

        /** Create a [LocalTextureRegistry] configured with [budgetForTier] for [deviceTier]. */
        fun forDeviceTier(
            deviceTier: DeviceTier,
            clockMs: () -> Long = System::currentTimeMillis,
            onEvictedFaces: (List<LocalTextureFaceRestore>) -> Unit = {},
            externalTextureExists: (UUID) -> Boolean = { false },
            onEvictedPbrFaces: (List<LocalPbrFaceRestore>) -> Unit = {},
            onClearedBomSlots: (List<Int>) -> Unit = {},
        ): LocalTextureRegistry {
            val budget = budgetForTier(deviceTier)
            return LocalTextureRegistry(
                maxEntries = budget.maxEntries,
                maxTotalPixelBytes = budget.maxTotalBytes,
                maxDimension = budget.maxDimension,
                clockMs = clockMs,
                onEvictedFaces = onEvictedFaces,
                externalTextureExists = externalTextureExists,
                onEvictedPbrFaces = onEvictedPbrFaces,
                onClearedBomSlots = onClearedBomSlots,
            )
        }

        /** Generate a synthetic UUID in the reserved `4c504c54-4c54-4...` client-only namespace. */
        fun generateSyntheticUuid(sequence: Long, timestampMs: Long): UUID {
            val msb = LOCAL_UUID_PREFIX_MSB or (sequence and 0x0FFFL)
            val lsb = LOCAL_UUID_VARIANT_LSB or ((timestampMs and 0x3FFF_FFFF_FFFFL) shl 16) or (sequence and 0xFFFFL)
            return UUID(msb, lsb)
        }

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

        /** True when [material] references any synthetic local texture UUID in any slot. */
        fun containsSyntheticUuid(material: GltfMaterial): Boolean = material.referencedTextureIds().any { isLocalTextureId(it) }

        /** True when [material] references any synthetic local texture UUID in `normMap` or `specMap`. */
        fun containsSyntheticUuid(material: LegacyMaterial): Boolean = (material.normMap?.let(::isLocalTextureId) == true) ||
            (material.specMap?.let(::isLocalTextureId) == true)

        /**
         * Sanitize an avatar [TextureEntry] before sending `AgentSetAppearance` so NO synthetic
         * local texture UUID can ever be transmitted to a simulator.
         */
        fun sanitizeAvatarTextureEntry(textureEntry: TextureEntry): TextureEntry {
            if (!containsSyntheticUuid(textureEntry)) return textureEntry
            val cleanDefault = if (isLocalTextureId(textureEntry.default.textureId)) {
                textureEntry.default.copy(textureId = AvatarTextureSlots.IMG_DEFAULT_AVATAR)
            } else {
                textureEntry.default
            }
            val cleanFaces = HashMap<Int, FaceAppearance>(textureEntry.explicitFaces.size)
            for (slot in textureEntry.explicitFaces) {
                val face = textureEntry.face(slot)
                cleanFaces[slot] = if (isLocalTextureId(face.textureId)) {
                    face.copy(textureId = AvatarTextureSlots.IMG_DEFAULT_AVATAR)
                } else {
                    face
                }
            }
            return TextureEntry(default = cleanDefault, faces = cleanFaces)
        }

        /**
         * Return a copy of [material] with any synthetic local texture slots stripped so private
         * client-only UUIDs can never be serialized into outbound `ModifyMaterialParams` requests.
         */
        fun stripSyntheticTextures(material: GltfMaterial): GltfMaterial {
            if (!containsSyntheticUuid(material)) return material
            val cleanTextures = material.textures.filterValues { !isLocalTextureId(it) }
            val cleanTransforms = material.transforms.filterKeys { it in cleanTextures }
            return material.copy(
                textures = cleanTextures,
                transforms = cleanTransforms,
                occlusionStrength = if (TextureSlot.OCCLUSION in cleanTextures || TextureSlot.METALLIC_ROUGHNESS in cleanTextures) {
                    material.occlusionStrength
                } else {
                    0f
                },
                specularTextureId = material.specularTextureId?.takeUnless(::isLocalTextureId),
                specularColorTextureId = material.specularColorTextureId?.takeUnless(::isLocalTextureId),
                transmissionTextureId = material.transmissionTextureId?.takeUnless(::isLocalTextureId),
                thicknessTextureId = material.thicknessTextureId?.takeUnless(::isLocalTextureId),
            )
        }

        /** True when [value] is a positive power of two. */
        fun isPowerOfTwo(value: Int): Boolean = value > 0 && (value and (value - 1)) == 0

        /**
         * True when [hasAlpha] is enabled and every pixel in the non-empty RGBA8 [rgba] buffer
         * has an alpha byte of `0`, matching [TextureOps.toTopDownRgba].
         */
        internal fun isRgbaFullyTransparent(rgba: ByteArray, hasAlpha: Boolean): Boolean {
            if (!hasAlpha || rgba.size < 4) return false
            var i = 3
            while (i < rgba.size) {
                if (rgba[i] != 0.toByte()) return false
                i += 4
            }
            return true
        }
    }
}
