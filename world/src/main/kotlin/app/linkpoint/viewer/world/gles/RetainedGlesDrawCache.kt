package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.shared.RegionObjectKey
import java.util.UUID
import java.util.concurrent.atomic.AtomicLong

/**
 * Retained dirty-invalidated draw-list cache that decouples cheap in-place camera-distance
 * re-sorting from full `GlesDrawItem` reconstruction:
 * - Fine tier ([cameraCellMeters], default 0.5 m): updates `distSq` and re-sorts transparent
 *   faces back-to-front in place without invoking `builder`.
 * - Medium tier ([opaqueResortDistanceMeters], default 4.0 m): updates `distSq` and re-sorts
 *   opaque faces front-to-back (early-Z) in place without invoking `builder`.
 * - Coarse tier ([fullRebuildDistanceMeters], default 8.0 m): triggers a full `builder` rebuild
 *   to refresh distance-based texture LOD and secondary material map bindings.
 */
class RetainedGlesDrawCache<T>(
    private val cameraCellMeters: Float = DEFAULT_CAMERA_CELL_METERS,
    private val opaqueResortDistanceMeters: Float = DEFAULT_OPAQUE_RESORT_METERS,
    private val fullRebuildDistanceMeters: Float = DEFAULT_FULL_REBUILD_METERS,
) {
    private var cachedBuckets: GlesDrawListBuckets<T>? = null
    private var cachedOpaque: MutableList<GlesDrawItem<T>>? = null
    private var cachedTransmissive: MutableList<GlesDrawItem<T>>? = null
    private var cachedTransparent: MutableList<GlesDrawItem<T>>? = null
    private var cachedOpaqueBatches: MutableList<GlesInstanceBatch<T>>? = null
    private val referencedTextureIdCounts = HashMap<Int, Int>()
    private val referencedTextureUuids = HashSet<UUID>()
    private var lastSceneVersion: Long = -1L
    private var lastGlowOn: Boolean = true
    private var lastCamCellX: Int = Int.MIN_VALUE
    private var lastCamCellY: Int = Int.MIN_VALUE
    private var lastCamCellZ: Int = Int.MIN_VALUE
    private var lastOpaqueSortCamX: Float = Float.NaN
    private var lastOpaqueSortCamY: Float = Float.NaN
    private var lastOpaqueSortCamZ: Float = Float.NaN
    private var lastRebuildCamX: Float = Float.NaN
    private var lastRebuildCamY: Float = Float.NaN
    private var lastRebuildCamZ: Float = Float.NaN
    private val invalidationEpoch = AtomicLong(1L)

    @Volatile private var lastBuiltEpoch: Long = 0L
    private var transparentResortPending: Boolean = false

    var reuseHits: Long = 0L
        private set
    var distanceResortHits: Long = 0L
        private set
    var transparentResortCount: Long = 0L
        private set
    var opaqueResortCount: Long = 0L
        private set
    var rebuildCount: Long = 0L
        private set
    var objectPatchCount: Long = 0L
        private set

    internal val isDirty: Boolean
        get() = invalidationEpoch.get() != lastBuiltEpoch

    internal val isTransparentSortDirty: Boolean
        get() = transparentResortPending

    internal fun isTextureReferenced(glId: Int): Boolean = referencedTextureIdCounts.containsKey(glId)

    internal fun isTextureUuidReferenced(id: UUID): Boolean = referencedTextureUuids.contains(id)

    fun invalidate() {
        val _ = invalidationEpoch.incrementAndGet()
    }

    /**
     * Marks cached transparent draw items as needing an in-place distance update and back-to-front
     * re-sort on the next [getOrRebuild] call without triggering a full draw-list rebuild.
     */
    fun invalidateTransparentSort() {
        transparentResortPending = true
    }

    /**
     * Synchronously rebinds or clears [oldGlId] in cached draw buckets before the GL texture
     * handle is deleted.
     *
     * - If [oldGlId] is not referenced by any cached draw item, this is an O(1) no-op and [dirty]
     *   remains unchanged.
     * - If [replacementGlId] is non-zero (preview-mip promotion or media replacement), matching
     *   diffuse and PBR texture handles and their flip-Y flags are rebound in place to
     *   [replacementFlipY] without invalidating the cache.
     * - If [replacementGlId] is `null` or `0` (LRU eviction or media pruning), matching diffuse
     *   handles fall back to [whiteTextureId], matching PBR map handles reset to `0` with their
     *   corresponding map flags and flip-Y flags cleared to `false`, and the cache is marked dirty
     *   so the next frame rebuilds.
     */
    fun onBeforeDestroyTexture(
        oldGlId: Int,
        replacementGlId: Int?,
        whiteTextureId: Int,
        replacementFlipY: Boolean = false,
        replacementIsSrgb: Boolean = false,
    ) {
        if (oldGlId == 0 || !referencedTextureIdCounts.containsKey(oldGlId)) return
        val replacement = replacementGlId?.takeIf { it != 0 }
        if (replacement == oldGlId) return

        var matched = false
        cachedOpaque?.let { opaque ->
            if (rebindOrClearDrawItemsTexture(opaque, oldGlId, replacement, whiteTextureId, replacementFlipY, replacementIsSrgb)) {
                matched = true
                refreshOpaqueBatchesInPlace(opaque)
            }
        }
        cachedTransmissive?.let { transmissive ->
            if (rebindOrClearDrawItemsTexture(transmissive, oldGlId, replacement, whiteTextureId, replacementFlipY, replacementIsSrgb)) {
                matched = true
            }
        }
        cachedTransparent?.let { transparent ->
            if (rebindOrClearDrawItemsTexture(transparent, oldGlId, replacement, whiteTextureId, replacementFlipY, replacementIsSrgb)) {
                matched = true
            }
        }

        val oldCount = referencedTextureIdCounts.remove(oldGlId) ?: 0
        if (!matched) return

        if (replacement != null) {
            incrementTextureRef(replacement, oldCount.coerceAtLeast(1))
        } else {
            if (whiteTextureId != 0) {
                incrementTextureRef(whiteTextureId, oldCount.coerceAtLeast(1))
            }
            invalidate()
        }
    }

    /** Convenience overload of [replaceObjectItems] keyed by [RegionObjectKey]. */
    fun replaceObjectItems(
        key: RegionObjectKey,
        newItems: List<GlesDrawItem<T>>,
    ): Boolean = replaceObjectItems(
        localId = key.localId,
        newItems = newItems,
        regionHandle = key.regionHandle,
    )

    /**
     * Incrementally replaces only the draw items belonging to `([regionHandle], [localId])` inside
     * the cached opaque, transmissive, and transparent buckets without triggering a full-scene
     * rebuild.
     *
     * - Returns `false` if the cache is currently empty or dirty (caller relies on [getOrRebuild]).
     * - When the object's items remain in the same bucket(s) with matching counts and primary sort
     *   keys, replaces items in place without re-sorting.
     * - When items change bucket (e.g. opaque -> transparent via `AlphaResolver.resolve`), change
     *   count (e.g. face hidden or silhouette added/removed), or change primary sort keys, updates
     *   and re-sorts only the affected bucket(s).
     * - Maintains [referencedTextureIdCounts] and [referencedTextureUuids] so
     *   [onBeforeDestroyTexture] eviction safety remains exact.
     */
    fun replaceObjectItems(
        localId: Long,
        newItems: List<GlesDrawItem<T>>,
        regionHandle: Long = 0L,
    ): Boolean {
        if (isDirty || cachedBuckets == null) return false
        val opaque = cachedOpaque ?: return false
        val transmissive = cachedTransmissive ?: return false
        val transparent = cachedTransparent ?: return false

        val newOpaque = ArrayList<GlesDrawItem<T>>(newItems.size)
        val newTransmissive = ArrayList<GlesDrawItem<T>>(newItems.size)
        val newTransparent = ArrayList<GlesDrawItem<T>>(newItems.size)
        for (i in newItems.indices) {
            val item = newItems[i]
            when {
                item.isTransparent -> {
                    val _ = newTransparent.add(item)
                }

                isGlesTransmissiveDrawItem(item) -> {
                    val _ = newTransmissive.add(item)
                }

                else -> {
                    val _ = newOpaque.add(item)
                }
            }
        }

        // Fast-check existing counts for (regionHandle, localId) in opaque, transmissive, & transparent buckets.
        var oldOpaqueCount = 0
        for (i in opaque.indices) {
            val item = opaque[i]
            if (item.regionHandle == regionHandle && item.localId == localId) oldOpaqueCount++
        }
        var oldTransmissiveCount = 0
        for (i in transmissive.indices) {
            val item = transmissive[i]
            if (item.regionHandle == regionHandle && item.localId == localId) oldTransmissiveCount++
        }
        var oldTransparentCount = 0
        for (i in transparent.indices) {
            val item = transparent[i]
            if (item.regionHandle == regionHandle && item.localId == localId) oldTransparentCount++
        }

        // Update opaque bucket.
        if (oldOpaqueCount == newOpaque.size) {
            if (oldOpaqueCount > 0) {
                var sortKeyChanged = false
                var newIdx = 0
                for (i in opaque.indices) {
                    val old = opaque[i]
                    if (old.regionHandle != regionHandle || old.localId != localId) continue
                    val replacement = newOpaque[newIdx++]
                    if (!GlesDrawListPlanner.opaquePrimarySortKeyMatches(old, replacement)) {
                        sortKeyChanged = true
                    }
                    decrementItemTextureRefs(old)
                    incrementItemTextureRefs(replacement)
                    opaque[i] = replacement
                }
                if (sortKeyChanged) {
                    GlesDrawListPlanner.sortOpaqueInPlace(opaque)
                }
            }
        } else {
            if (oldOpaqueCount > 0) {
                var writeIdx = 0
                for (readIdx in opaque.indices) {
                    val item = opaque[readIdx]
                    if (item.regionHandle == regionHandle && item.localId == localId) {
                        decrementItemTextureRefs(item)
                    } else {
                        if (writeIdx != readIdx) {
                            opaque[writeIdx] = item
                        }
                        writeIdx++
                    }
                }
                for (trimIdx in opaque.size - 1 downTo writeIdx) {
                    val _ = opaque.removeAt(trimIdx)
                }
            }
            for (i in newOpaque.indices) {
                val item = newOpaque[i]
                incrementItemTextureRefs(item)
                val _ = opaque.add(item)
            }
            if (newOpaque.isNotEmpty() && opaque.size > 1) {
                GlesDrawListPlanner.sortOpaqueInPlace(opaque)
            }
        }

        // Update transmissive bucket (back-to-front sorted like transparent).
        if (oldTransmissiveCount == newTransmissive.size) {
            if (oldTransmissiveCount > 0) {
                var distChanged = false
                var newIdx = 0
                for (i in transmissive.indices) {
                    val old = transmissive[i]
                    if (old.regionHandle != regionHandle || old.localId != localId) continue
                    val replacement = newTransmissive[newIdx++]
                    if (old.distSq != replacement.distSq) {
                        distChanged = true
                    }
                    decrementItemTextureRefs(old)
                    incrementItemTextureRefs(replacement)
                    transmissive[i] = replacement
                }
                if (distChanged && transmissive.size > 1) {
                    GlesDrawListPlanner.sortTransparentInPlace(transmissive)
                }
            }
        } else {
            if (oldTransmissiveCount > 0) {
                var writeIdx = 0
                for (readIdx in transmissive.indices) {
                    val item = transmissive[readIdx]
                    if (item.regionHandle == regionHandle && item.localId == localId) {
                        decrementItemTextureRefs(item)
                    } else {
                        if (writeIdx != readIdx) {
                            transmissive[writeIdx] = item
                        }
                        writeIdx++
                    }
                }
                for (trimIdx in transmissive.size - 1 downTo writeIdx) {
                    val _ = transmissive.removeAt(trimIdx)
                }
            }
            for (i in newTransmissive.indices) {
                val item = newTransmissive[i]
                incrementItemTextureRefs(item)
                val _ = transmissive.add(item)
            }
            if (newTransmissive.isNotEmpty() && transmissive.size > 1) {
                GlesDrawListPlanner.sortTransparentInPlace(transmissive)
            }
        }

        // Update transparent bucket.
        if (oldTransparentCount == newTransparent.size) {
            if (oldTransparentCount > 0) {
                var distChanged = false
                var newIdx = 0
                for (i in transparent.indices) {
                    val old = transparent[i]
                    if (old.regionHandle != regionHandle || old.localId != localId) continue
                    val replacement = newTransparent[newIdx++]
                    if (old.distSq != replacement.distSq) {
                        distChanged = true
                    }
                    decrementItemTextureRefs(old)
                    incrementItemTextureRefs(replacement)
                    transparent[i] = replacement
                }
                if (distChanged && transparent.size > 1) {
                    GlesDrawListPlanner.sortTransparentInPlace(transparent)
                }
            }
        } else {
            if (oldTransparentCount > 0) {
                var writeIdx = 0
                for (readIdx in transparent.indices) {
                    val item = transparent[readIdx]
                    if (item.regionHandle == regionHandle && item.localId == localId) {
                        decrementItemTextureRefs(item)
                    } else {
                        if (writeIdx != readIdx) {
                            transparent[writeIdx] = item
                        }
                        writeIdx++
                    }
                }
                for (trimIdx in transparent.size - 1 downTo writeIdx) {
                    val _ = transparent.removeAt(trimIdx)
                }
            }
            for (i in newTransparent.indices) {
                val item = newTransparent[i]
                incrementItemTextureRefs(item)
                val _ = transparent.add(item)
            }
            if (newTransparent.isNotEmpty() && transparent.size > 1) {
                GlesDrawListPlanner.sortTransparentInPlace(transparent)
            }
        }

        if (oldOpaqueCount > 0 || newOpaque.isNotEmpty()) {
            refreshOpaqueBatchesInPlace(opaque)
        }
        objectPatchCount++
        return true
    }

    /**
     * Scans currently unbound texture slots in cached draw buckets and binds any that became
     * resident (e.g. after predictive preload warmup) without invalidating the draw list.
     *
     * Returns `true` only when a structural change requires a full rebuild.
     */
    fun rebindPendingResidentTextures(
        whiteTextureId: Int,
        resolveBinding: (UUID, GlesTextureSlot) -> GlesResolvedTextureBinding?,
        onItemBecameTransparent: ((Long) -> Unit)? = null,
        onRegionItemBecameTransparent: ((Long, Long) -> Unit)? = null,
    ): Boolean {
        if (isDirty || cachedBuckets == null || referencedTextureUuids.isEmpty()) {
            return false
        }
        return applyIncrementalTextureUpdates(
            uploadedIds = null,
            whiteTextureId = whiteTextureId,
            resolveBinding = resolveBinding,
            onItemBecameTransparent = onItemBecameTransparent,
            onRegionItemBecameTransparent = onRegionItemBecameTransparent,
        )
    }

    private fun applyIncrementalTextureUpdates(
        uploadedIds: Set<UUID>?,
        whiteTextureId: Int,
        resolveBinding: (UUID, GlesTextureSlot) -> GlesResolvedTextureBinding?,
        onItemBecameTransparent: ((Long) -> Unit)?,
        onRegionItemBecameTransparent: ((Long, Long) -> Unit)? = null,
    ): Boolean {
        val opaque = cachedOpaque
        val transmissive = cachedTransmissive
        val transparent = cachedTransparent
        val recordGlId: (Int) -> Unit = { glId ->
            if (glId != 0) {
                incrementTextureRef(glId, 1)
            }
        }
        var requiresFullRebuild = false
        var opaqueSortKeyChanged = false
        var opaqueUpdated = false
        var movedToTransparent = false

        if (transparent != null && transparent.isNotEmpty()) {
            val res =
                applyUploadedTexturesToDrawItems(
                    items = transparent,
                    uploadedIds = uploadedIds,
                    whiteTextureId = whiteTextureId,
                    resolveBinding = resolveBinding,
                    onGlIdBound = recordGlId,
                    onItemBecameTransparent = onItemBecameTransparent,
                    onRegionItemBecameTransparent = onRegionItemBecameTransparent,
                )
            if (res.requiresFullRebuild) requiresFullRebuild = true
        }

        if (transmissive != null && transmissive.isNotEmpty()) {
            val res =
                applyUploadedTexturesToDrawItems(
                    items = transmissive,
                    uploadedIds = uploadedIds,
                    whiteTextureId = whiteTextureId,
                    resolveBinding = resolveBinding,
                    onGlIdBound = recordGlId,
                    onItemBecameTransparent = onItemBecameTransparent,
                    onRegionItemBecameTransparent = onRegionItemBecameTransparent,
                )
            if (res.requiresFullRebuild) requiresFullRebuild = true
            if (res.bucketChanged) {
                if (transparent != null) {
                    var writeIdx = 0
                    for (readIdx in transmissive.indices) {
                        val item = transmissive[readIdx]
                        if (item.isTransparent) {
                            transparent += item
                            movedToTransparent = true
                        } else {
                            if (writeIdx != readIdx) {
                                transmissive[writeIdx] = item
                            }
                            writeIdx++
                        }
                    }
                    for (trimIdx in transmissive.size - 1 downTo writeIdx) {
                        val _ = transmissive.removeAt(trimIdx)
                    }
                } else {
                    requiresFullRebuild = true
                }
            }
        }

        if (opaque != null && opaque.isNotEmpty()) {
            val res =
                applyUploadedTexturesToDrawItems(
                    items = opaque,
                    uploadedIds = uploadedIds,
                    whiteTextureId = whiteTextureId,
                    resolveBinding = resolveBinding,
                    onGlIdBound = recordGlId,
                    onItemBecameTransparent = onItemBecameTransparent,
                    onRegionItemBecameTransparent = onRegionItemBecameTransparent,
                )
            if (res.requiresFullRebuild) requiresFullRebuild = true
            if (res.opaqueSortKeyChanged) opaqueSortKeyChanged = true
            if (res.updatedCount > 0) opaqueUpdated = true
            if (res.bucketChanged) {
                if (transparent != null) {
                    var writeIdx = 0
                    for (readIdx in opaque.indices) {
                        val item = opaque[readIdx]
                        if (item.isTransparent) {
                            transparent += item
                            movedToTransparent = true
                        } else {
                            if (writeIdx != readIdx) {
                                opaque[writeIdx] = item
                            }
                            writeIdx++
                        }
                    }
                    for (trimIdx in opaque.size - 1 downTo writeIdx) {
                        val _ = opaque.removeAt(trimIdx)
                    }
                } else {
                    requiresFullRebuild = true
                }
            }
        }

        if (movedToTransparent && transparent != null && transparent.isNotEmpty()) {
            GlesDrawListPlanner.sortTransparentInPlace(transparent)
            transparentResortPending = true
        }
        if (opaqueSortKeyChanged && opaque != null && opaque.isNotEmpty()) {
            GlesDrawListPlanner.sortOpaqueInPlace(opaque)
        }
        if (opaque != null && (opaqueSortKeyChanged || movedToTransparent || opaqueUpdated)) {
            refreshOpaqueBatchesInPlace(opaque)
        }
        return requiresFullRebuild
    }

    fun getOrRebuild(
        sceneVersion: Long,
        glowOn: Boolean,
        camX: Float,
        camY: Float,
        camZ: Float,
        hasPendingTextures: Boolean,
        builder: () -> List<GlesDrawItem<T>>,
    ): GlesDrawListBuckets<T> {
        val cellSize =
            if (cameraCellMeters.isFinite()) cameraCellMeters.coerceAtLeast(0.1f) else DEFAULT_CAMERA_CELL_METERS
        val cx = kotlin.math.floor((camX / cellSize).toDouble()).toInt()
        val cy = kotlin.math.floor((camY / cellSize).toDouble()).toInt()
        val cz = kotlin.math.floor((camZ / cellSize).toDouble()).toInt()

        val coarseThreshold =
            if (fullRebuildDistanceMeters.isFinite()) {
                fullRebuildDistanceMeters.coerceAtLeast(0.1f)
            } else {
                DEFAULT_FULL_REBUILD_METERS
            }
        val coarseThresholdSq = coarseThreshold * coarseThreshold
        val rebuildDx = camX - lastRebuildCamX
        val rebuildDy = camY - lastRebuildCamY
        val rebuildDz = camZ - lastRebuildCamZ
        val rebuildDistSq = rebuildDx * rebuildDx + rebuildDy * rebuildDy + rebuildDz * rebuildDz

        val existing = cachedBuckets
        if (!isDirty &&
            existing != null &&
            !hasPendingTextures &&
            sceneVersion == lastSceneVersion &&
            glowOn == lastGlowOn &&
            rebuildDistSq < coarseThresholdSq
        ) {
            val fineCellChanged = cx != lastCamCellX || cy != lastCamCellY || cz != lastCamCellZ
            val opaqueThreshold =
                if (opaqueResortDistanceMeters.isFinite()) {
                    opaqueResortDistanceMeters.coerceAtLeast(0.1f)
                } else {
                    DEFAULT_OPAQUE_RESORT_METERS
                }
            val opaqueThresholdSq = opaqueThreshold * opaqueThreshold
            val opaqueDx = camX - lastOpaqueSortCamX
            val opaqueDy = camY - lastOpaqueSortCamY
            val opaqueDz = camZ - lastOpaqueSortCamZ
            val opaqueDistSq = opaqueDx * opaqueDx + opaqueDy * opaqueDy + opaqueDz * opaqueDz
            val mediumThresholdReached = !(opaqueDistSq < opaqueThresholdSq)

            var resorted = false
            val transmissive = cachedTransmissive
            val transparent = cachedTransparent
            if (fineCellChanged || transparentResortPending) {
                if (transmissive != null && transmissive.isNotEmpty()) {
                    updateDistancesInPlace(transmissive, camX, camY, camZ)
                    GlesDrawListPlanner.sortTransparentInPlace(transmissive)
                    resorted = true
                }
                if (transparent != null && transparent.isNotEmpty()) {
                    updateDistancesInPlace(transparent, camX, camY, camZ)
                    GlesDrawListPlanner.sortTransparentInPlace(transparent)
                    transparentResortCount++
                    resorted = true
                }
                lastCamCellX = cx
                lastCamCellY = cy
                lastCamCellZ = cz
                transparentResortPending = false
            }

            if (mediumThresholdReached) {
                val opaque = cachedOpaque
                if (opaque != null && opaque.isNotEmpty()) {
                    updateDistancesInPlace(opaque, camX, camY, camZ)
                    GlesDrawListPlanner.sortOpaqueInPlace(opaque)
                    refreshOpaqueBatchesInPlace(opaque)
                    opaqueResortCount++
                    resorted = true
                }
                lastOpaqueSortCamX = camX
                lastOpaqueSortCamY = camY
                lastOpaqueSortCamZ = camZ
            }

            if (resorted) {
                distanceResortHits++
            } else {
                reuseHits++
            }
            return existing
        }

        val buildEpoch = invalidationEpoch.get()
        val items = builder()
        val planned = GlesDrawListPlanner.planDrawLists(items)
        cachedBuckets = planned
        cachedOpaque = planned.opaque as? MutableList<GlesDrawItem<T>>
        cachedTransmissive = planned.transmissive as? MutableList<GlesDrawItem<T>>
        cachedTransparent = planned.transparent as? MutableList<GlesDrawItem<T>>
        cachedOpaqueBatches = planned.opaqueBatches as? MutableList<GlesInstanceBatch<T>>
        rebuildReferencedTextureIds(planned)
        lastSceneVersion = sceneVersion
        lastGlowOn = glowOn
        lastCamCellX = cx
        lastCamCellY = cy
        lastCamCellZ = cz
        lastOpaqueSortCamX = camX
        lastOpaqueSortCamY = camY
        lastOpaqueSortCamZ = camZ
        lastRebuildCamX = camX
        lastRebuildCamY = camY
        lastRebuildCamZ = camZ
        lastBuiltEpoch = if (hasPendingTextures) buildEpoch - 1L else buildEpoch
        transparentResortPending = false
        rebuildCount++
        return planned
    }

    private fun refreshOpaqueBatchesInPlace(opaque: List<GlesDrawItem<T>>) {
        val batches = cachedOpaqueBatches
        if (batches != null) {
            batches.clear()
            val _ = batches.addAll(GlesDrawListPlanner.planOpaqueInstanceBatches(opaque))
        }
    }

    fun clear() {
        cachedBuckets = null
        cachedOpaque = null
        cachedTransmissive = null
        cachedTransparent = null
        cachedOpaqueBatches = null
        referencedTextureIdCounts.clear()
        referencedTextureUuids.clear()
        lastSceneVersion = -1L
        lastCamCellX = Int.MIN_VALUE
        lastCamCellY = Int.MIN_VALUE
        lastCamCellZ = Int.MIN_VALUE
        lastOpaqueSortCamX = Float.NaN
        lastOpaqueSortCamY = Float.NaN
        lastOpaqueSortCamZ = Float.NaN
        lastRebuildCamX = Float.NaN
        lastRebuildCamY = Float.NaN
        lastRebuildCamZ = Float.NaN
        invalidate()
        transparentResortPending = false
    }

    private fun updateDistancesInPlace(
        items: MutableList<GlesDrawItem<T>>,
        camX: Float,
        camY: Float,
        camZ: Float,
    ) {
        for (i in items.indices) {
            val item = items[i]
            if (item.modelMatrix.size >= 16) {
                item.distSq = computeGlesDrawItemDistSq(item, camX, camY, camZ)
            }
        }
    }

    private fun rebuildReferencedTextureIds(buckets: GlesDrawListBuckets<T>) {
        referencedTextureIdCounts.clear()
        referencedTextureUuids.clear()
        recordTextureIds(buckets.opaque)
        recordTextureIds(buckets.transmissive)
        recordTextureIds(buckets.transparent)
    }

    private fun recordTextureIds(items: List<GlesDrawItem<T>>) {
        for (i in items.indices) {
            incrementItemTextureRefs(items[i])
        }
    }

    private fun incrementItemTextureRefs(item: GlesDrawItem<T>) {
        if (item.textureGlId != 0) incrementTextureRef(item.textureGlId, 1)
        if (item.normalTexGlId != 0) incrementTextureRef(item.normalTexGlId, 1)
        if (item.mrTexGlId != 0) incrementTextureRef(item.mrTexGlId, 1)
        if (item.emissiveTexGlId != 0) incrementTextureRef(item.emissiveTexGlId, 1)
        if (item.occlusionTexGlId != 0) incrementTextureRef(item.occlusionTexGlId, 1)
        if (item.specularTexGlId != 0) incrementTextureRef(item.specularTexGlId, 1)
        if (item.transmissionThicknessTexGlId != 0) incrementTextureRef(item.transmissionThicknessTexGlId, 1)
        if (item.clearcoatTexGlId != 0) incrementTextureRef(item.clearcoatTexGlId, 1)
        if (item.clearcoatNormalTexGlId != 0) incrementTextureRef(item.clearcoatNormalTexGlId, 1)
        if (item.sheenTexGlId != 0) incrementTextureRef(item.sheenTexGlId, 1)
        if (item.anisotropyTexGlId != 0) incrementTextureRef(item.anisotropyTexGlId, 1)
        item.diffuseTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.normalTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.mrTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.emissiveTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.occlusionTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.specularTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.transmissionThicknessTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.clearcoatTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.clearcoatNormalTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.sheenTextureId?.let { val _ = referencedTextureUuids.add(it) }
        item.anisotropyTextureId?.let { val _ = referencedTextureUuids.add(it) }
    }

    private fun decrementItemTextureRefs(item: GlesDrawItem<T>) {
        if (item.textureGlId != 0) decrementTextureRef(item.textureGlId)
        if (item.normalTexGlId != 0) decrementTextureRef(item.normalTexGlId)
        if (item.mrTexGlId != 0) decrementTextureRef(item.mrTexGlId)
        if (item.emissiveTexGlId != 0) decrementTextureRef(item.emissiveTexGlId)
        if (item.occlusionTexGlId != 0) decrementTextureRef(item.occlusionTexGlId)
        if (item.specularTexGlId != 0) decrementTextureRef(item.specularTexGlId)
        if (item.transmissionThicknessTexGlId != 0) decrementTextureRef(item.transmissionThicknessTexGlId)
        if (item.clearcoatTexGlId != 0) decrementTextureRef(item.clearcoatTexGlId)
        if (item.clearcoatNormalTexGlId != 0) decrementTextureRef(item.clearcoatNormalTexGlId)
        if (item.sheenTexGlId != 0) decrementTextureRef(item.sheenTexGlId)
        if (item.anisotropyTexGlId != 0) decrementTextureRef(item.anisotropyTexGlId)
    }

    private fun incrementTextureRef(
        glId: Int,
        delta: Int,
    ) {
        if (glId == 0 || delta <= 0) return
        referencedTextureIdCounts[glId] = (referencedTextureIdCounts[glId] ?: 0) + delta
    }

    private fun decrementTextureRef(glId: Int) {
        if (glId == 0) return
        val current = referencedTextureIdCounts[glId] ?: return
        if (current <= 1) {
            val _ = referencedTextureIdCounts.remove(glId)
        } else {
            referencedTextureIdCounts[glId] = current - 1
        }
    }

    companion object {
        const val DEFAULT_CAMERA_CELL_METERS = 0.5f
        const val DEFAULT_OPAQUE_RESORT_METERS = 4.0f
        const val DEFAULT_FULL_REBUILD_METERS = 8.0f
    }
}
