package app.linkpoint.viewer.world

import app.linkpoint.core.MemoryTrimTier
import java.util.UUID

/**
 * Pure-Kotlin coordinator for [OfflineDressingRoomRenderer] memory-trim teardown and
 * post-trim texture reload scheduling.
 *
 * Guarantees that every evicted GPU texture is unbound from `Materials` before it is
 * destroyed, that retired material instances are reclaimed afterwards, and that evicted
 * textures are reloaded from disk cache once rendering resumes on a valid `SwapChain`.
 */
class DressingRoomTrimCoordinator<T : Any> private constructor(
    private val textureCache: DressingRoomTextureCache<T>,
    private val onEvictAllTextures: (((T) -> Unit, (T) -> Unit) -> Int)?,
    private val onEvictTextureIds: ((Set<UUID>, (T) -> Unit, (T) -> Unit) -> Int)?,
) {
    constructor(textureCache: DressingRoomTextureCache<T>) : this(
        textureCache = textureCache,
        onEvictAllTextures = null,
        onEvictTextureIds = null,
    )

    internal constructor(
        textureCache: DressingRoomTextureCache<T>,
        textureBudgetController: BuildStudioTextureBudgetController<T>,
    ) : this(
        textureCache = textureCache,
        onEvictAllTextures = { onBeforeDestroy, destroy ->
            textureBudgetController.evictAll(
                onBeforeDestroyTexture = onBeforeDestroy,
                destroyTexture = destroy,
            )
        },
        onEvictTextureIds = { ids, onBeforeDestroy, destroy ->
            textureBudgetController.evictIds(
                ids = ids,
                onBeforeDestroyTexture = onBeforeDestroy,
                destroyTexture = destroy,
            )
        },
    )

    @Volatile
    var texturesEvictedByTrim: Boolean = false
        private set

    fun executeTrim(
        tier: MemoryTrimTier,
        nonEssentialPbrTextureIds: Set<UUID>,
        fromStoppedHandler: Boolean,
        isFrameCallbackScheduled: Boolean,
        clearDrawnScene: () -> Unit,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
        trimMaterials: (aggressive: Boolean) -> Unit,
        reclaimRetiredMaterials: () -> Unit,
        markSceneDirty: () -> Unit,
        clearStagingPool: () -> Unit = {},
    ): Boolean {
        if (tier.isAggressive) {
            clearDrawnScene()
            if (!flushAndWait()) {
                clearStagingPool()
                markSceneDirty()
                return false
            }
            var evictedCount = 0
            val destroyCounting: (T) -> Unit = { tex ->
                destroyTexture(tex)
                evictedCount++
            }
            if (onEvictAllTextures != null) {
                val _ = onEvictAllTextures.invoke(onBeforeDestroyTexture, destroyCounting)
            } else {
                textureCache.destroyAll { tex ->
                    onBeforeDestroyTexture(tex)
                    destroyCounting(tex)
                }
            }
            trimMaterials(true)
            reclaimRetiredMaterials()
            clearStagingPool()
            if (evictedCount > 0) {
                texturesEvictedByTrim = true
            }
            markSceneDirty()
            return true
        } else {
            val hasCachedNonEssentialPbr =
                nonEssentialPbrTextureIds.isNotEmpty() &&
                    nonEssentialPbrTextureIds.any {
                        textureCache.colorTexture(it) != null || textureCache.linearTexture(it) != null
                    }
            var evictedPbr = false
            if (hasCachedNonEssentialPbr) {
                clearDrawnScene()
                if (!flushAndWait()) {
                    clearStagingPool()
                    markSceneDirty()
                    return false
                }
                val destroyMarking: (T) -> Unit = { tex ->
                    destroyTexture(tex)
                    evictedPbr = true
                }
                if (onEvictTextureIds != null) {
                    val _ = onEvictTextureIds.invoke(
                        nonEssentialPbrTextureIds,
                        onBeforeDestroyTexture,
                        destroyMarking,
                    )
                } else {
                    for (id in nonEssentialPbrTextureIds) {
                        for (tex in textureCache.remove(id)) {
                            onBeforeDestroyTexture(tex)
                            destroyMarking(tex)
                        }
                    }
                }
                trimMaterials(false)
                reclaimRetiredMaterials()
                clearStagingPool()
                if (evictedPbr) {
                    texturesEvictedByTrim = true
                    markSceneDirty()
                }
                return true
            }
            if (!flushAndWait()) {
                clearStagingPool()
                return false
            }
            trimMaterials(false)
            reclaimRetiredMaterials()
            clearStagingPool()
            return true
        }
    }

    /**
     * Executes a GPU cache invalidation flush (triggered by active-grid or bucket cache clears)
     * on the owning render thread.
     *
     * Cancels in-flight asset loads, clears the drawn scene, releases uploaded GPU textures after
     * bounded [flushAndWait] when [flushTextures] is true, trims materials, clears decoded assets,
     * and marks textures evicted so the next visible frame reloads fresh assets from disk.
     */
    fun executeGpuCacheFlush(
        flushTextures: Boolean,
        flushGeometry: Boolean,
        cancelAssetLoad: () -> Unit,
        clearDrawnScene: () -> Unit,
        flushAndWait: () -> Boolean,
        onBeforeDestroyTexture: (T) -> Unit,
        destroyTexture: (T) -> Unit,
        trimMaterials: () -> Unit,
        reclaimRetiredMaterials: () -> Unit,
        clearDecodedAssets: () -> Unit,
        markSceneDirty: () -> Unit,
        clearStagingPool: () -> Unit = {},
    ): Boolean {
        if (!flushTextures && !flushGeometry) {
            return true
        }
        cancelAssetLoad()
        clearDrawnScene()
        if (flushTextures) {
            if (!flushAndWait()) {
                clearStagingPool()
                clearDecodedAssets()
                markSceneDirty()
                return false
            }
            if (onEvictAllTextures != null) {
                val _ = onEvictAllTextures.invoke(onBeforeDestroyTexture, destroyTexture)
            } else {
                textureCache.destroyAll { tex ->
                    onBeforeDestroyTexture(tex)
                    destroyTexture(tex)
                }
            }
        }
        trimMaterials()
        reclaimRetiredMaterials()
        clearStagingPool()
        clearDecodedAssets()
        texturesEvictedByTrim = true
        markSceneDirty()
        return true
    }

    /**
     * Triggers [startAssetLoad] at most once after a trim evicted GPU textures, only when
     * rendering is active with a valid `SwapChain` and no load job is currently running.
     */
    fun reloadEvictedTexturesIfNeeded(
        hasValidSwapChain: Boolean,
        isLoadRunning: Boolean,
        startAssetLoad: () -> Unit,
    ): Boolean {
        if (!texturesEvictedByTrim || !hasValidSwapChain || isLoadRunning) {
            return false
        }
        texturesEvictedByTrim = false
        startAssetLoad()
        return true
    }

    /** Clears pending eviction state once an asset load uploads textures to the GPU cache. */
    fun onTexturesUploaded() {
        texturesEvictedByTrim = false
    }
}
