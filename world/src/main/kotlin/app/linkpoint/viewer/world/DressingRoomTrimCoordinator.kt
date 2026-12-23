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
class DressingRoomTrimCoordinator<T : Any>(
    private val textureCache: DressingRoomTextureCache<T>,
) {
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
            textureCache.destroyAll { tex ->
                onBeforeDestroyTexture(tex)
                destroyTexture(tex)
                evictedCount++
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
                for (id in nonEssentialPbrTextureIds) {
                    for (tex in textureCache.remove(id)) {
                        onBeforeDestroyTexture(tex)
                        destroyTexture(tex)
                        evictedPbr = true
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
