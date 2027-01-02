package app.linkpoint.viewer.world.shared

import java.util.UUID

/**
 * Render-thread reverse index mapping texture UUIDs (both pending/desired and active/applied)
 * to the region-scoped [RegionObjectKey]s (`regionHandle`, `localId`) of drawn objects that
 * depend on them.
 *
 * Shared across the GLES and Filament renderers so texture uploads refresh only the `K`
 * affected objects in `O(|uploaded| + K)` time with zero per-frame allocations when paired
 * with a reusable scratch [MutableSet].
 *
 * Must be mutated and queried exclusively on the owning renderer's render thread.
 */
class SharedTextureDependencyIndex {
    private val textureToObjects = HashMap<UUID, HashSet<RegionObjectKey>>()
    private val objectToTextures = HashMap<RegionObjectKey, HashSet<UUID>>()
    private val recordedUploadedTextures = HashSet<UUID>()

    val isNotEmpty: Boolean
        get() = textureToObjects.isNotEmpty()

    val trackedTextureCount: Int
        get() = textureToObjects.size

    val trackedObjectCount: Int
        get() = objectToTextures.size

    fun containsObject(key: RegionObjectKey): Boolean = key in objectToTextures

    fun record(
        textureId: UUID,
        key: RegionObjectKey,
    ) {
        val objSet = textureToObjects.getOrPut(textureId) { HashSet(4) }
        val _ = objSet.add(key)
        val texSet = objectToTextures.getOrPut(key) { HashSet(4) }
        val _ = texSet.add(textureId)
    }

    fun recordAll(
        textureIds: Array<UUID?>,
        key: RegionObjectKey,
    ) {
        for (i in textureIds.indices) {
            val id = textureIds[i]
            if (id != null) {
                record(id, key)
            }
        }
    }

    fun recordAll(
        textureIds: Set<UUID>?,
        key: RegionObjectKey,
    ) {
        if (textureIds.isNullOrEmpty()) return
        for (id in textureIds) {
            record(id, key)
        }
    }

    fun clearObject(key: RegionObjectKey) {
        val texSet = objectToTextures.remove(key) ?: return
        for (texId in texSet) {
            val objSet = textureToObjects[texId] ?: continue
            val _ = objSet.remove(key)
            if (objSet.isEmpty()) {
                val _ = textureToObjects.remove(texId)
            }
        }
    }

    fun clear() {
        textureToObjects.clear()
        objectToTextures.clear()
        recordedUploadedTextures.clear()
    }

    /**
     * Record a successful asset upload regardless of which renderer pass triggered it.
     * Only remember textures currently awaited by retained draw items; unrelated uploads
     * need no object patch and cannot grow this set.
     */
    fun recordUploadedTexture(textureId: UUID) {
        if (textureId in textureToObjects) {
            val _ = recordedUploadedTextures.add(textureId)
        }
    }

    /** Consume pending upload notifications once, after their GPU uploads have completed. */
    fun collectRecordedUploads(outKeys: MutableSet<RegionObjectKey>): Boolean {
        val matched = collectAffectedObjects(recordedUploadedTextures, outKeys)
        recordedUploadedTextures.clear()
        return matched
    }

    /**
     * Collects all [RegionObjectKey]s affected by any texture UUID in [uploadedIds] into
     * [outKeys]. Returns `true` if at least one object was matched.
     */
    fun collectAffectedObjects(
        uploadedIds: Set<UUID>,
        outKeys: MutableSet<RegionObjectKey>,
    ): Boolean {
        if (uploadedIds.isEmpty() || textureToObjects.isEmpty()) return false
        var matched = false
        for (texId in uploadedIds) {
            val objSet = textureToObjects[texId] ?: continue
            for (key in objSet) {
                val _ = outKeys.add(key)
                matched = true
            }
        }
        return matched
    }

    /**
     * Dispatches [onAffectedRoot] for every root-region object (`regionHandle == 0L`) whose
     * indexed textures intersect [uploadedIds], reusing [scratchKeys] without allocating.
     * Returns the number of root keys dispatched.
     */
    inline fun forEachAffectedRootObject(
        uploadedIds: Set<UUID>,
        scratchKeys: MutableSet<RegionObjectKey>,
        onAffectedRoot: (localId: Long) -> Unit,
    ): Int {
        if (uploadedIds.isEmpty() || !isNotEmpty) return 0
        scratchKeys.clear()
        if (!collectAffectedObjects(uploadedIds, scratchKeys)) return 0
        var dispatched = 0
        for (key in scratchKeys) {
            if (key.regionHandle != 0L) continue
            onAffectedRoot(key.localId)
            dispatched++
        }
        return dispatched
    }

    /**
     * Dispatches [onAffectedNeighbor] for every neighbor-region object (`regionHandle != 0L`)
     * whose indexed textures intersect [uploadedIds], reusing [scratchKeys] without allocating.
     * Returns the number of neighbor keys dispatched.
     */
    inline fun forEachAffectedNeighborObject(
        uploadedIds: Set<UUID>,
        scratchKeys: MutableSet<RegionObjectKey>,
        onAffectedNeighbor: (key: RegionObjectKey) -> Unit,
    ): Int {
        if (uploadedIds.isEmpty() || !isNotEmpty) return 0
        scratchKeys.clear()
        if (!collectAffectedObjects(uploadedIds, scratchKeys)) return 0
        var dispatched = 0
        for (key in scratchKeys) {
            if (key.regionHandle == 0L) continue
            onAffectedNeighbor(key)
            dispatched++
        }
        return dispatched
    }
}
