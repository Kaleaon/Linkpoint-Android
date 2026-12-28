package app.linkpoint.core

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

    internal fun currentRegionGeneration(): Long = synchronized(lock) { regionGeneration }

    internal fun currentCacheEpoch(): Long = synchronized(lock) { cacheEpoch }

    internal fun hasCommittedBakeForRegion(expectedRegionGeneration: Long): Boolean = synchronized(lock) {
        regionGeneration == expectedRegionGeneration && hasCommittedBake
    }

    /**
     * Invalidate all cached legacy bake textures and hashes and advance the cache epoch.
     * Monotonically advances [regionGeneration] so an out-of-order invalidation for an
     * older region generation can never rewind the active epoch.
     */
    internal fun invalidate(targetRegionGeneration: Long) {
        synchronized(lock) {
            if (targetRegionGeneration > regionGeneration) {
                regionGeneration = targetRegionGeneration
            }
            cacheEpoch++
            hasCommittedBake = false
            bakedTextures.clear()
            bakeCacheHashes.clear()
        }
    }

    /**
     * Capture the current cache epoch for a legacy bake starting in [bakeRegionGeneration].
     * If the cache still reflects an older region generation, it is cleared and advanced to
     * [bakeRegionGeneration]. Returns [STALE_EPOCH] if the cache has already advanced past
     * [bakeRegionGeneration].
     */
    internal fun captureBakeEpoch(bakeRegionGeneration: Long): Long = synchronized(lock) {
        when {
            bakeRegionGeneration < regionGeneration -> STALE_EPOCH

            bakeRegionGeneration > regionGeneration -> {
                regionGeneration = bakeRegionGeneration
                cacheEpoch++
                hasCommittedBake = false
                bakedTextures.clear()
                bakeCacheHashes.clear()
                cacheEpoch
            }

            else -> cacheEpoch
        }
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
        synchronized(lock) {
            if (isSsaEnabled || currentRegionGeneration != regionGeneration) {
                if (currentRegionGeneration > regionGeneration) {
                    regionGeneration = currentRegionGeneration
                }
                cacheEpoch++
                hasCommittedBake = false
                bakedTextures.clear()
                bakeCacheHashes.clear()
                return
            }
            if (authoritativeTe == null) return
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
                }
            }
        }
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
    ): T? = synchronized(lock) {
        if (expectedCacheEpoch == STALE_EPOCH ||
            regionGeneration != expectedRegionGeneration ||
            cacheEpoch != expectedCacheEpoch
        ) {
            return@synchronized null
        }
        val result = commit(bakedTextures, bakeCacheHashes)
        if (bakedTextures.isNotEmpty() || bakeCacheHashes.isNotEmpty()) {
            hasCommittedBake = true
        }
        result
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
    }
}
