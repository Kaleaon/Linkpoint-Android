package app.linkpoint.core

import app.linkpoint.core.appearance.BakedTextureLayer
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.net.Messages
import app.linkpoint.core.scene.AvatarTextureSlots
import app.linkpoint.core.scene.TextureEntry
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Epoch-scoped legacy bake cache keyed by [app.linkpoint.core.appearance.AppearanceBakeCoordinator]
 * region generation.
 *
 * All mutations and epoch checks serialize through a private leaf monitor that is never acquired
 * on the UI thread (only coroutine bake workers, region transitions, and UDP message handlers).
 */
internal class LegacyBakeCache {
    internal data class Snapshot(
        val bakedTextures: Map<Int, UUID>,
        val bakeCacheHashes: Map<Int, UUID>,
    ) {
        companion object {
            val EMPTY = Snapshot(emptyMap(), emptyMap())
        }
    }

    private val lock = Any()
    private var regionGeneration: Long = 0L
    private var cacheEpoch: Long = 0L
    private var hasCommittedBake: Boolean = false

    val bakedTextures = ConcurrentHashMap<Int, UUID>()
    val bakeCacheHashes = ConcurrentHashMap<Int, UUID>()
    private val localBakedRgba = LinkedHashMap<UUID, TextureData>(16, 0.75f, true)
    private val pendingEvictions = ArrayList<UUID>()

    @Volatile
    internal var onLocalBakedEvicted: ((UUID) -> Unit)? = null

    private fun notifyEvicted(evictedIds: List<UUID>) {
        if (evictedIds.isEmpty()) return
        val listener = onLocalBakedEvicted ?: return
        for (id in evictedIds) {
            listener(id)
        }
    }

    private fun drainPendingEvictionsLocked(): List<UUID> {
        if (pendingEvictions.isEmpty()) return emptyList()
        val drained = ArrayList(pendingEvictions)
        pendingEvictions.clear()
        return drained
    }

    internal fun currentRegionGeneration(): Long = synchronized(lock) { regionGeneration }

    internal fun currentCacheEpoch(): Long = synchronized(lock) { cacheEpoch }

    internal fun hasCommittedBakeForRegion(expectedRegionGeneration: Long): Boolean = synchronized(lock) {
        regionGeneration == expectedRegionGeneration && hasCommittedBake
    }

    /** Resolve a locally composited baked RGBA8 [TextureData] by its uploaded [assetId], or `null`. */
    internal fun resolveLocalBakedTextureData(assetId: UUID): TextureData? = synchronized(lock) {
        localBakedRgba[assetId]
    }

    /** Number of locally cached baked RGBA textures currently retained (bounded to <= 11). */
    internal fun localBakedRgbaCount(): Int = synchronized(lock) { localBakedRgba.size }

    /** Seed or replace a locally cached baked RGBA texture for [assetId] under [lock]. */
    internal fun putLocalBakedRgbaLocked(assetId: UUID, bakedRgba: BakedRgbaBuffer, replacedAssetId: UUID? = null) {
        if (replacedAssetId != null && replacedAssetId != assetId && replacedAssetId !in bakedTextures.values) {
            if (localBakedRgba.remove(replacedAssetId) != null) {
                val _ = pendingEvictions.add(replacedAssetId)
            }
        }
        val previous = localBakedRgba.put(assetId, toTopDownTextureData(bakedRgba))
        if (previous != null) {
            val _ = pendingEvictions.add(assetId)
        }
        while (localBakedRgba.size > MAX_LOCAL_BAKED_RGBA_ENTRIES) {
            val oldest = localBakedRgba.entries.iterator()
            if (!oldest.hasNext()) break
            val entry = oldest.next()
            oldest.remove()
            val _ = pendingEvictions.add(entry.key)
        }
    }

    /** Evict a locally cached baked RGBA texture if no active baked slot still references it. */
    internal fun evictUnusedLocalBakedRgbaLocked(assetId: UUID?) {
        if (assetId != null && assetId !in bakedTextures.values) {
            if (localBakedRgba.remove(assetId) != null) {
                val _ = pendingEvictions.add(assetId)
            }
        }
    }

    /**
     * Release all locally cached uncompressed baked RGBA8 buffers under memory pressure while
     * keeping [bakedTextures], [bakeCacheHashes], [regionGeneration], [cacheEpoch], and
     * [hasCommittedBake] intact so appearance snapshots and in-flight commits keep working.
     */
    internal fun trimMemory() {
        val evictedIds = synchronized(lock) {
            if (pendingEvictions.isEmpty() && localBakedRgba.isEmpty()) {
                return@synchronized emptyList<UUID>()
            }
            val cleared = ArrayList<UUID>(localBakedRgba.size + pendingEvictions.size)
            val _ = cleared.addAll(pendingEvictions)
            pendingEvictions.clear()
            val _ = cleared.addAll(localBakedRgba.keys)
            localBakedRgba.clear()
            cleared
        }
        notifyEvicted(evictedIds)
    }

    /**
     * Invalidate all cached legacy bake textures and hashes and advance the cache epoch.
     * Monotonically advances [regionGeneration] so an out-of-order invalidation for an
     * older region generation can never rewind the active epoch.
     */
    internal fun invalidate(targetRegionGeneration: Long) {
        val evictedIds = synchronized(lock) {
            if (targetRegionGeneration > regionGeneration) {
                regionGeneration = targetRegionGeneration
            }
            cacheEpoch++
            hasCommittedBake = false
            bakedTextures.clear()
            bakeCacheHashes.clear()
            val cleared = ArrayList<UUID>(localBakedRgba.size + pendingEvictions.size)
            val _ = cleared.addAll(pendingEvictions)
            pendingEvictions.clear()
            val _ = cleared.addAll(localBakedRgba.keys)
            localBakedRgba.clear()
            cleared
        }
        notifyEvicted(evictedIds)
    }

    /**
     * Capture the current cache epoch for a legacy bake starting in [bakeRegionGeneration].
     * If the cache still reflects an older region generation, it is cleared and advanced to
     * [bakeRegionGeneration]. Returns [STALE_EPOCH] if the cache has already advanced past
     * [bakeRegionGeneration].
     */
    internal fun captureBakeEpoch(bakeRegionGeneration: Long): Long {
        var evictedIds: List<UUID> = emptyList()
        val epoch = synchronized(lock) {
            when {
                bakeRegionGeneration < regionGeneration -> STALE_EPOCH

                bakeRegionGeneration > regionGeneration -> {
                    regionGeneration = bakeRegionGeneration
                    cacheEpoch++
                    hasCommittedBake = false
                    bakedTextures.clear()
                    bakeCacheHashes.clear()
                    val cleared = ArrayList<UUID>(localBakedRgba.size + pendingEvictions.size)
                    val _ = cleared.addAll(pendingEvictions)
                    pendingEvictions.clear()
                    val _ = cleared.addAll(localBakedRgba.keys)
                    localBakedRgba.clear()
                    evictedIds = cleared
                    cacheEpoch
                }

                else -> cacheEpoch
            }
        }
        notifyEvicted(evictedIds)
        return epoch
    }

    /**
     * Reconcile cached legacy slots against an authoritative self `AvatarAppearance` update.
     * Under SSA, clears all cached entries; on legacy regions, evicts any slot whose cached
     * UUID differs from the simulator's non-unset authoritative texture while retaining
     * matching self-echoes.
     */
    internal fun reconcileAuthoritativeAppearance(
        currentRegionGeneration: Long,
        isSsaEnabled: Boolean,
        authoritativeTe: TextureEntry?,
    ) {
        val evictedIds = synchronized(lock) {
            if (isSsaEnabled || currentRegionGeneration != regionGeneration) {
                if (currentRegionGeneration > regionGeneration) {
                    regionGeneration = currentRegionGeneration
                }
                cacheEpoch++
                hasCommittedBake = false
                bakedTextures.clear()
                bakeCacheHashes.clear()
                val cleared = ArrayList<UUID>(localBakedRgba.size + pendingEvictions.size)
                val _ = cleared.addAll(pendingEvictions)
                pendingEvictions.clear()
                val _ = cleared.addAll(localBakedRgba.keys)
                localBakedRgba.clear()
                return@synchronized cleared
            }
            if (authoritativeTe == null) return@synchronized emptyList<UUID>()
            val allIndices = HashSet<Int>(bakedTextures.size + bakeCacheHashes.size)
            val _ = allIndices.addAll(bakedTextures.keys)
            val _ = allIndices.addAll(bakeCacheHashes.keys)
            for (bakeIdx in allIndices) {
                val slot = AvatarTextureSlots.bakedIndexToSlot(bakeIdx) ?: continue
                if (slot !in authoritativeTe.explicitFaces) continue
                val simTexId = authoritativeTe.face(slot).textureId
                if (simTexId == Messages.NULL_UUID || AvatarTextureSlots.isUnsetTexture(simTexId)) continue
                val cachedTexId = bakedTextures[bakeIdx]
                if (cachedTexId != simTexId) {
                    val _ = bakedTextures.remove(bakeIdx)
                    val _ = bakeCacheHashes.remove(bakeIdx)
                    evictUnusedLocalBakedRgbaLocked(cachedTexId)
                }
            }
            drainPendingEvictionsLocked()
        }
        notifyEvicted(evictedIds)
    }

    /**
     * Atomically verify [expectedRegionGeneration] and [expectedCacheEpoch] before running [commit]
     * to mutate [bakedTextures] and [bakeCacheHashes]. Returns `null` without invoking [commit]
     * if the region or cache epoch no longer matches.
     */
    internal fun <T> commitBake(
        expectedRegionGeneration: Long,
        expectedCacheEpoch: Long,
        commit: (bakedTextures: MutableMap<Int, UUID>, bakeCacheHashes: MutableMap<Int, UUID>) -> T,
    ): T? {
        var evictedIds: List<UUID> = emptyList()
        val result = synchronized(lock) {
            if (expectedCacheEpoch == STALE_EPOCH ||
                regionGeneration != expectedRegionGeneration ||
                cacheEpoch != expectedCacheEpoch
            ) {
                return@synchronized null
            }
            val committed = commit(bakedTextures, bakeCacheHashes)
            if (bakedTextures.isNotEmpty() || bakeCacheHashes.isNotEmpty()) {
                hasCommittedBake = true
            }
            evictedIds = drainPendingEvictionsLocked()
            committed
        }
        notifyEvicted(evictedIds)
        return result
    }

    /**
     * Snapshot cached baked textures and hashes for `sendAgentSetAppearance`.
     * Returns [Snapshot.EMPTY] unless [currentRegionGeneration] matches and at least one legacy
     * bake has committed in this region epoch.
     */
    internal fun snapshotForAppearanceSend(currentRegionGeneration: Long): Snapshot = synchronized(lock) {
        if (regionGeneration != currentRegionGeneration || !hasCommittedBake) {
            return@synchronized Snapshot.EMPTY
        }
        if (bakedTextures.isEmpty() && bakeCacheHashes.isEmpty()) {
            return@synchronized Snapshot.EMPTY
        }
        Snapshot(
            bakedTextures = HashMap(bakedTextures),
            bakeCacheHashes = HashMap(bakeCacheHashes),
        )
    }

    /**
     * Snapshot cached baked textures for `handleRebakeAvatarTextures` in [currentRegionGeneration].
     * Returns an empty map if the region generation does not match.
     */
    internal fun snapshotBakedTexturesForRegion(currentRegionGeneration: Long): Map<Int, UUID> = synchronized(lock) {
        if (regionGeneration != currentRegionGeneration || bakedTextures.isEmpty()) {
            return@synchronized emptyMap()
        }
        HashMap(bakedTextures)
    }

    companion object {
        internal const val STALE_EPOCH: Long = -1L
        internal val MAX_LOCAL_BAKED_RGBA_ENTRIES: Int = BakedTextureLayer.entries.size

        private fun toTopDownTextureData(baked: BakedRgbaBuffer): TextureData {
            val w = baked.width
            val h = baked.height
            val src = baked.rgbaTopDown
            val byteCount = if (w > 0 && h > 0) minOf(src.size, w * h * 4) else 0
            var hasAlpha = false
            var allZeroAlpha = true
            var aIdx = 3
            while (aIdx < byteCount) {
                val a = src[aIdx].toInt() and 0xFF
                if (a != 255) hasAlpha = true
                if (a != 0) allZeroAlpha = false
                aIdx += 4
            }
            return TextureData(
                width = w,
                height = h,
                hasAlpha = hasAlpha,
                levels = listOf(src),
                isFullyTransparent = hasAlpha && allZeroAlpha,
                isPreviewMip = false,
                targetMaxDimension = maxOf(w, h),
                pixelFormat = TexturePixelFormat.RGBA8,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = true,
            )
        }
    }
}
