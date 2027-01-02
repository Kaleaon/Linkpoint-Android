package app.linkpoint.viewer.world.shared

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import kotlinx.coroutines.CoroutineScope
import java.util.UUID

/**
 * Shared thread-safe bounded LRU background cache base class for CPU synthetic PBR texture
 * packers.
 *
 * Wraps [AsyncSplitPackCache] with synchronized compression target configuration, uniform
 * source-texture and local-texture eviction, and forwarding lifecycle methods so each packer
 * subclass only implements its fetch-and-pack logic in [getOrEnqueue].
 */
abstract class PbrPackCacheBase<K, V>(
    maxEntries: Int,
    maxBytes: Long,
    workerScope: CoroutineScope,
    ownsScope: Boolean,
    workerPermitLimiter: SplitPackWorkerPermitLimiter,
    targetPixelFormat: TexturePixelFormat,
    blockCompressor: TextureBlockCompressor?,
    private val fallbackUncompressedFormat: TexturePixelFormat,
    isDisallowedKey: (K) -> Boolean,
    private val referencesSourceTexture: (K, UUID) -> Boolean,
    private val referencesLocalTexture: (K) -> Boolean,
    estimatedBytesOf: (V) -> Long,
) {
    private val compressionLock = Any()
    private var activeTargetPixelFormat: TexturePixelFormat = targetPixelFormat
    private var activeBlockCompressor: TextureBlockCompressor? = blockCompressor

    private val delegate = AsyncSplitPackCache<K, V>(
        maxEntries = maxEntries,
        maxBytes = maxBytes,
        workerScope = workerScope,
        ownsScope = ownsScope,
        workerPermitLimiter = workerPermitLimiter,
        isDisallowedKey = isDisallowedKey,
        estimatedBytesOf = estimatedBytesOf,
    )

    val maxEntries: Int get() = delegate.maxEntries
    val maxBytes: Long get() = delegate.maxBytes
    val maxConcurrentWorkers: Int get() = delegate.maxConcurrentWorkers

    /** Monotonically increasing counter incremented whenever a background pack completes. */
    val readyGeneration: Long get() = delegate.readyGeneration

    val size: Int get() = delegate.size
    val totalBytes: Long get() = delegate.totalBytes

    /** Admitted current-generation work, including active jobs and permit waiters. */
    internal val pendingJobCount: Int get() = delegate.pendingJobCount

    /** Peek a packed result without triggering background work. */
    fun get(key: K): V? = delegate.get(key)

    /** Directly insert a pre-packed result (used by tests and synchronous helpers). */
    fun put(key: K, result: V): List<K> = delegate.put(key, result)

    /**
     * Returns the cached packed result for [key] if resident, or enqueues a single deduplicated
     * background worker job that fetches required uncompressed source textures via
     * [fetchUncompressed], packs them, and stores the result.
     */
    abstract fun getOrEnqueue(
        key: K,
        fetchUncompressed: suspend (id: UUID, targetMaxDimension: Int) -> TextureData?,
        onReady: ((K) -> Unit)? = null,
    ): V?

    protected fun enqueueOrGet(
        key: K,
        onReady: ((K) -> Unit)? = null,
        pack: suspend (K) -> V?,
    ): V? = delegate.getOrEnqueue(key = key, onReady = onReady, pack = pack)

    protected fun activeCompression(): Pair<TexturePixelFormat, TextureBlockCompressor?> = synchronized(compressionLock) {
        activeTargetPixelFormat to activeBlockCompressor
    }

    /**
     * Configures background block compression for newly packed textures. Clears cached entries
     * and cancels stale in-flight jobs whenever the effective output pixel format changes
     * (e.g. across Filament <-> OpenGL ES backend swaps).
     */
    fun configureCompression(
        targetPixelFormat: TexturePixelFormat,
        blockCompressor: TextureBlockCompressor?,
    ) {
        val shouldClear = synchronized(compressionLock) {
            val previousEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = activeTargetPixelFormat,
                blockCompressor = activeBlockCompressor,
                fallbackUncompressedFormat = fallbackUncompressedFormat,
            )
            val nextEffective = resolveEffectiveSyntheticPbrTargetFormat(
                targetFormat = targetPixelFormat,
                blockCompressor = blockCompressor,
                fallbackUncompressedFormat = fallbackUncompressedFormat,
            )
            activeTargetPixelFormat = targetPixelFormat
            activeBlockCompressor = blockCompressor
            previousEffective != nextEffective
        }
        if (shouldClear) {
            clear()
        }
    }

    /**
     * Evicts all cached packed results (and cancels any matching in-flight pack jobs) whose key
     * references [sourceId].
     */
    fun evictBySourceTextureId(sourceId: UUID): Int = delegate.evictWhere { referencesSourceTexture(it, sourceId) }

    /**
     * Evicts all cached packed results (and cancels any matching in-flight pack jobs) referencing
     * any synthetic Local Texture UUID.
     */
    fun evictLocalTextures(): Int = delegate.evictWhere { referencesLocalTexture(it) }

    /** Updates entry and byte limits and immediately evicts eldest entries exceeding the new budget. */
    fun resize(newMaxEntries: Int, newMaxBytes: Long) {
        delegate.resize(newMaxEntries, newMaxBytes)
    }

    /** Evicts cached CPU-packed results under OS memory pressure (all if [aggressive], half otherwise). */
    fun trimMemory(aggressive: Boolean) {
        delegate.trimMemory(aggressive)
    }

    /** Adjusts the maximum concurrent packing jobs for [deviceTier]. */
    fun updateWorkerConcurrency(
        deviceTier: DeviceTier,
        availableProcessors: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        delegate.updateWorkerConcurrency(
            deviceTier = deviceTier,
            availableProcessors = availableProcessors,
        )
    }

    /** Clears cached results and cancels this cache's stale generation of active/queued jobs. */
    fun clear() {
        delegate.clear()
    }

    /** Cancels background worker scope if owned by this cache and clears entries. */
    fun close() {
        delegate.close()
    }
}
