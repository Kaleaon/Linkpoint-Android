package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Vec3
import java.util.UUID

/**
 * Pure-Kotlin sticky mutable instance batch state shared between [StaticInstancePool] and unit
 * tests. Pre-allocated arrays have length [capacity] (a bounded tier up to
 * [StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH]); vacant slots hold
 * [StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID] and a zero-scale degenerate transform.
 */
internal class StickyStaticInstanceBatch<F, M, H>(
    val key: StaticInstanceBatchKey,
    val handle: H,
    val faces: List<F>,
    val materialInstances: List<M>,
    override val memberIds: LongArray,
    override val transforms: FloatArray,
    val memberTransformInputs: FloatArray,
    override val memberBoundRadii: FloatArray,
    val meshLod: String?,
    val referencedTextures: MutableSet<UUID>,
    var hasPreviewMip: Boolean,
    override val localHalfExtents: Vec3,
    var activeCount: Int,
    var lowOccupancySyncCount: Int = 0,
    override var transformsDirty: Boolean = false,
    override var boundsDirty: Boolean = false,
    val instanceColors: FloatArray = FloatArray(faces.size * memberIds.size * 4) { 1f },
    var colorsDirty: Boolean = false,
    var usesSecondaryMaterialMaps: Boolean = false,
) : StaticInstanceDirtyBatch {
    val capacity: Int
        get() = memberIds.size

    override val memberCount: Int
        get() = memberIds.size
}

/**
 * Pure-Kotlin sticky mutable slot allocator for static hardware instancing.
 * Retains visible members at their assigned `(batch, slotIndex)` across sync passes, absorbs
 * departures via zero-scale degenerate slots in place, assigns arrivals to existing vacant slots
 * without rebuilding buffers, allocates bounded capacity tiers only when no vacant slot fits, and
 * compacts or retires batches only on zero occupancy or sustained low occupancy past hysteresis.
 */
internal class StickyStaticInstancePool<T, F, M, H>(
    private val compactionHysteresisPasses: Int = StaticInstancingPolicy.DEFAULT_COMPACTION_HYSTERESIS_PASSES,
    private val maxInstancesPerBatch: Int = StaticInstancingPolicy.MAX_INSTANCES_PER_BATCH,
) {
    internal val batchesByKey = LinkedHashMap<StaticInstanceBatchKey, ArrayList<StickyStaticInstanceBatch<F, M, H>>>()
    internal val memberToBatch = HashMap<Long, StickyStaticInstanceBatch<F, M, H>>()
    internal val memberToIndex = HashMap<Long, Int>()
    internal val memberMeshLod = HashMap<Long, String>()

    private val desiredByKey = LinkedHashMap<StaticInstanceBatchKey, ArrayList<T>>()
    private val desiredListPool = ArrayList<ArrayList<T>>()
    private val desiredMap = HashMap<Long, T>()
    private val assignedMemberIds = HashSet<Long>()
    private val pendingRelocationBatch = HashMap<Long, StickyStaticInstanceBatch<F, M, H>>()
    private val pendingRelocationSlot = HashMap<Long, Int>()
    private val unassignedScratch = ArrayList<T>()
    private var scratchTransforms = FloatArray(16)
    private val scratchBounds = FloatArray(6)

    var totalInstanceCount: Int = 0
        private set

    var totalBatchCount: Int = 0
        private set

    var hasPreviewMips: Boolean = false
        private set

    fun meshLodFor(localId: Long): String? = memberMeshLod[localId]

    fun hasMember(localId: Long): Boolean = localId in memberToBatch

    fun needsSpatialCellRelocation(
        localId: Long,
        posX: Float,
        posY: Float,
        posZ: Float,
        cellSizeMeters: Float = StaticInstancingPolicy.DEFAULT_SPATIAL_CELL_METERS,
    ): Boolean {
        val batch = memberToBatch[localId] ?: return false
        val slot = memberToIndex[localId] ?: return false
        val expectedKey = StaticInstancingPolicy.withSpatialCell(
            key = batch.key,
            posX = posX,
            posY = posY,
            posZ = posZ,
            boundRadius = batch.memberBoundRadii[slot],
            cellSizeMeters = cellSizeMeters,
        )
        return expectedKey != batch.key
    }

    fun slotOf(localId: Long): Pair<StickyStaticInstanceBatch<F, M, H>, Int>? {
        val batch = memberToBatch[localId] ?: return null
        val slot = memberToIndex[localId] ?: return null
        return batch to slot
    }

    fun forEachBatch(action: (StickyStaticInstanceBatch<F, M, H>) -> Unit) {
        for (list in batchesByKey.values) {
            for (i in list.indices) {
                action(list[i])
            }
        }
    }

    fun clearAll(destroyHandle: (StickyStaticInstanceBatch<F, M, H>) -> Unit) {
        for (list in batchesByKey.values) {
            for (i in list.indices) {
                destroyHandle(list[i])
            }
        }
        batchesByKey.clear()
        memberToBatch.clear()
        memberToIndex.clear()
        memberMeshLod.clear()
        totalInstanceCount = 0
        totalBatchCount = 0
        hasPreviewMips = false
    }

    fun removeBatchesWhere(
        predicate: (StickyStaticInstanceBatch<F, M, H>) -> Boolean,
        destroyHandle: (StickyStaticInstanceBatch<F, M, H>) -> Unit,
    ): Int {
        if (batchesByKey.isEmpty()) return 0
        var removedCount = 0
        val keyIt = batchesByKey.entries.iterator()
        while (keyIt.hasNext()) {
            val keyBatches = keyIt.next().value
            var writeIdx = 0
            for (i in keyBatches.indices) {
                val batch = keyBatches[i]
                if (predicate(batch)) {
                    destroyHandle(batch)
                    removedCount++
                } else {
                    keyBatches[writeIdx++] = batch
                }
            }
            while (keyBatches.size > writeIdx) {
                val _ = keyBatches.removeAt(keyBatches.size - 1)
            }
            if (keyBatches.isEmpty()) {
                keyIt.remove()
            }
        }
        if (removedCount == 0) return 0
        rebuildActiveLookupMaps()
        return removedCount
    }

    private fun rebuildActiveLookupMaps(
        onEachBatch: ((StickyStaticInstanceBatch<F, M, H>) -> Unit)? = null,
    ) {
        memberToBatch.clear()
        memberToIndex.clear()
        memberMeshLod.clear()
        var instanceCount = 0
        var batchCount = 0
        var anyPreview = false
        for (keyBatches in batchesByKey.values) {
            for (bIdx in keyBatches.indices) {
                val batch = keyBatches[bIdx]
                batchCount++
                onEachBatch?.invoke(batch)
                for (slot in 0 until batch.capacity) {
                    val id = batch.memberIds[slot]
                    if (id == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
                    memberToBatch[id] = batch
                    memberToIndex[id] = slot
                    batch.meshLod?.let { memberMeshLod[id] = it }
                }
                instanceCount += batch.activeCount
                if (batch.hasPreviewMip) anyPreview = true
            }
        }
        totalInstanceCount = instanceCount
        totalBatchCount = batchCount
        hasPreviewMips = anyPreview
    }

    fun syncBatches(
        groups: List<Pair<StaticInstanceBatchKey, List<T>>>,
        maxBatchCreations: Int = Int.MAX_VALUE,
        deferredMemberIds: MutableSet<Long>? = null,
        onRetainDeferredMember: ((Long) -> Unit)? = null,
        localIdOf: (T) -> Long,
        batchKeyOf: (T) -> StaticInstanceBatchKey,
        facesOf: (T) -> List<F>,
        materialsOf: (T) -> List<M>,
        meshLodOf: (T) -> String?,
        referencedTexturesOf: (T) -> Set<UUID>,
        hasPreviewMipOf: (T) -> Boolean,
        usesSecondaryMaterialMapsOf: (T) -> Boolean = { false },
        localHalfExtentsOf: (T) -> Vec3,
        posXOf: (T) -> Float,
        posYOf: (T) -> Float,
        posZOf: (T) -> Float,
        rotXOf: (T) -> Float,
        rotYOf: (T) -> Float,
        rotZOf: (T) -> Float,
        rotWOf: (T) -> Float,
        scaleXOf: (T) -> Float,
        scaleYOf: (T) -> Float,
        scaleZOf: (T) -> Float,
        faceColorsOf: ((T) -> FloatArray?)? = null,
        onMemberTransformOrMembershipChanged: ((prevX: Float, prevY: Float, prevZ: Float, prevR: Float, hasPrev: Boolean, newX: Float, newY: Float, newZ: Float, newR: Float, hasNew: Boolean) -> Unit)? = null,
        buildBatch: (
            key: StaticInstanceBatchKey,
            templateItem: T,
            memberIds: LongArray,
            transforms: FloatArray,
            memberTransformInputs: FloatArray,
            memberBoundRadii: FloatArray,
            unionBounds: FloatArray,
            referencedTextures: MutableSet<UUID>,
            hasPreviewMip: Boolean,
            activeCount: Int,
        ) -> StickyStaticInstanceBatch<F, M, H>,
        rebuildCompactedBatch: (
            oldBatch: StickyStaticInstanceBatch<F, M, H>,
            memberIds: LongArray,
            transforms: FloatArray,
            memberTransformInputs: FloatArray,
            memberBoundRadii: FloatArray,
            unionBounds: FloatArray,
            activeCount: Int,
        ) -> StickyStaticInstanceBatch<F, M, H>,
        destroyBatch: (StickyStaticInstanceBatch<F, M, H>) -> Unit,
        onUploadTransforms: (StickyStaticInstanceBatch<F, M, H>) -> Unit,
        onUploadColors: ((StickyStaticInstanceBatch<F, M, H>) -> Unit)? = null,
        onUpdateBounds: (StickyStaticInstanceBatch<F, M, H>, FloatArray) -> Unit,
        onFlushSceneMutations: (() -> Unit)? = null,
    ): StaticInstanceBatchSyncResult {
        // Recycle desiredByKey lists without per-sync allocation.
        for (list in desiredByKey.values) {
            list.clear()
            val _ = desiredListPool.add(list)
        }
        desiredByKey.clear()
        desiredMap.clear()
        assignedMemberIds.clear()
        pendingRelocationBatch.clear()
        pendingRelocationSlot.clear()

        for (gIdx in groups.indices) {
            val (key, items) = groups[gIdx]
            if (items.isEmpty()) continue
            val bucket = desiredByKey.getOrPut(key) {
                if (desiredListPool.isNotEmpty()) {
                    desiredListPool.removeAt(desiredListPool.size - 1)
                } else {
                    ArrayList()
                }
            }
            for (i in items.indices) {
                val _ = bucket.add(items[i])
            }
        }
        // Preserve MIN_INSTANCES_PER_BATCH (2): ignore any key with fewer than 2 visible items.
        val desiredIt = desiredByKey.entries.iterator()
        while (desiredIt.hasNext()) {
            val e = desiredIt.next()
            if (e.value.size < StaticInstancingPolicy.MIN_INSTANCES_PER_BATCH) {
                e.value.clear()
                val _ = desiredListPool.add(e.value)
                desiredIt.remove()
            } else {
                for (i in e.value.indices) {
                    val item = e.value[i]
                    desiredMap[localIdOf(item)] = item
                }
            }
        }

        var createdOrRebuilt = 0
        var deferred = false
        val budgetLimit = maxBatchCreations.coerceAtLeast(0)

        // Phase A: Retain visible compatible members in their sticky slots; vacate departures in place.
        for (keyBatches in batchesByKey.values) {
            for (bIdx in keyBatches.indices) {
                val batch = keyBatches[bIdx]
                var batchHasPreview = false
                var batchUsesSecondaryMaps = false
                for (slot in 0 until batch.capacity) {
                    val id = batch.memberIds[slot]
                    if (id == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
                    val desiredItem = desiredMap[id]
                    if (desiredItem != null &&
                        batchKeyOf(desiredItem) == batch.key &&
                        batch.faces == facesOf(desiredItem) &&
                        batch.materialInstances == materialsOf(desiredItem)
                    ) {
                        val _ = assignedMemberIds.add(id)
                        if (hasPreviewMipOf(desiredItem)) batchHasPreview = true
                        if (usesSecondaryMaterialMapsOf(desiredItem)) batchUsesSecondaryMaps = true
                        val px = posXOf(desiredItem)
                        val py = posYOf(desiredItem)
                        val pz = posZOf(desiredItem)
                        val rx = rotXOf(desiredItem)
                        val ry = rotYOf(desiredItem)
                        val rz = rotZOf(desiredItem)
                        val rw = rotWOf(desiredItem)
                        val sx = scaleXOf(desiredItem)
                        val sy = scaleYOf(desiredItem)
                        val sz = scaleZOf(desiredItem)
                        if (!StaticInstancingPolicy.memberTransformInputMatches(
                                stored = batch.memberTransformInputs,
                                index = slot,
                                px = px,
                                py = py,
                                pz = pz,
                                rx = rx,
                                ry = ry,
                                rz = rz,
                                rw = rw,
                                sx = sx,
                                sy = sy,
                                sz = sz,
                            )
                        ) {
                            val base = slot * 16
                            val prevX = batch.transforms[base + 12]
                            val prevY = batch.transforms[base + 13]
                            val prevZ = batch.transforms[base + 14]
                            val prevR = batch.memberBoundRadii[slot]
                            val _ = Geometry.transform(px, py, pz, rx, ry, rz, rw, sx, sy, sz, out = scratchTransforms)
                            StaticInstancingPolicy.writeTransformInputs(
                                out = batch.memberTransformInputs,
                                index = slot,
                                px = px,
                                py = py,
                                pz = pz,
                                rx = rx,
                                ry = ry,
                                rz = rz,
                                rw = rw,
                                sx = sx,
                                sy = sy,
                                sz = sz,
                            )
                            var changed = false
                            for (k in 0 until 16) {
                                if (batch.transforms[base + k] != scratchTransforms[k]) {
                                    changed = true
                                    break
                                }
                            }
                            val newR = StaticInstancingPolicy.computeBoundRadius(sx, sy, sz, batch.localHalfExtents)
                            if (changed) {
                                scratchTransforms.copyInto(batch.transforms, destinationOffset = base, startIndex = 0, endIndex = 16)
                                batch.memberBoundRadii[slot] = newR
                                batch.transformsDirty = true
                                batch.boundsDirty = true
                                onMemberTransformOrMembershipChanged?.invoke(
                                    prevX,
                                    prevY,
                                    prevZ,
                                    prevR,
                                    true,
                                    px,
                                    py,
                                    pz,
                                    newR,
                                    true,
                                )
                            } else {
                                batch.memberBoundRadii[slot] = newR
                            }
                        }
                        if (faceColorsOf != null && writeSlotColors(batch, slot, faceColorsOf(desiredItem))) {
                            batch.colorsDirty = true
                        }
                    } else if (desiredItem != null) {
                        // Member is still visible but changed key/faces/materials; hold its old
                        // slot until Phase B succeeds so over-budget deferral never causes pop-out.
                        pendingRelocationBatch[id] = batch
                        pendingRelocationSlot[id] = slot
                        if (batch.hasPreviewMip) batchHasPreview = true
                        if (batch.usesSecondaryMaterialMaps) batchUsesSecondaryMaps = true
                    } else if (deferredMemberIds != null && id in deferredMemberIds && id !in assignedMemberIds) {
                        // Member was deferred during candidate preparation; keep rendered in place.
                        val _ = assignedMemberIds.add(id)
                        if (batch.hasPreviewMip) batchHasPreview = true
                        if (batch.usesSecondaryMaterialMaps) batchUsesSecondaryMaps = true
                    } else {
                        vacateSlot(batch, slot, onMemberTransformOrMembershipChanged)
                    }
                }
                batch.hasPreviewMip = batchHasPreview
                batch.usesSecondaryMaterialMaps = batchUsesSecondaryMaps
            }
        }

        // Phase B: Assign entering/relocating members to existing vacant slots or new tiered batches.
        for ((key, items) in desiredByKey) {
            unassignedScratch.clear()
            for (i in items.indices) {
                val item = items[i]
                if (localIdOf(item) !in assignedMemberIds) {
                    val _ = unassignedScratch.add(item)
                }
            }
            if (unassignedScratch.isEmpty()) continue

            // First pass: fill vacant slots in existing compatible batches (0 rebuilds, 0 budget).
            val existingForKey = batchesByKey[key]
            var nextUnassignedIdx = 0
            if (existingForKey != null) {
                for (bIdx in existingForKey.indices) {
                    if (nextUnassignedIdx >= unassignedScratch.size) break
                    val batch = existingForKey[bIdx]
                    if (batch.activeCount >= batch.capacity) continue
                    for (slot in 0 until batch.capacity) {
                        if (nextUnassignedIdx >= unassignedScratch.size) break
                        if (batch.memberIds[slot] != StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
                        val candidate = unassignedScratch[nextUnassignedIdx]
                        if (batch.faces != facesOf(candidate) || batch.materialInstances != materialsOf(candidate)) {
                            continue
                        }
                        val id = localIdOf(candidate)
                        assignIntoVacantSlot(
                            batch = batch,
                            slot = slot,
                            item = candidate,
                            id = id,
                            referencedTexturesOf = referencedTexturesOf,
                            hasPreviewMipOf = hasPreviewMipOf,
                            usesSecondaryMaterialMapsOf = usesSecondaryMaterialMapsOf,
                            posXOf = posXOf,
                            posYOf = posYOf,
                            posZOf = posZOf,
                            rotXOf = rotXOf,
                            rotYOf = rotYOf,
                            rotZOf = rotZOf,
                            rotWOf = rotWOf,
                            scaleXOf = scaleXOf,
                            scaleYOf = scaleYOf,
                            scaleZOf = scaleZOf,
                            faceColorsOf = faceColorsOf,
                            onMemberTransformOrMembershipChanged = onMemberTransformOrMembershipChanged,
                        )
                        val _ = assignedMemberIds.add(id)
                        completePendingRelocation(id, onMemberTransformOrMembershipChanged)
                        nextUnassignedIdx++
                    }
                }
            }

            // Second pass: allocate new bounded-tier batches for remaining unassigned members.
            val chunkLimit = maxInstancesPerBatch.coerceAtLeast(StaticInstancingPolicy.MIN_INSTANCES_PER_BATCH)
            while (nextUnassignedIdx < unassignedScratch.size) {
                val remaining = unassignedScratch.size - nextUnassignedIdx
                val chunkEnd = nextUnassignedIdx + minOf(remaining, chunkLimit)
                val chunkSize = chunkEnd - nextUnassignedIdx
                val decision = StaticInstancingPolicy.resolveStaticBatchSyncDecision(
                    canReuseExisting = false,
                    createdOrRebuilt = createdOrRebuilt,
                    maxBatchCreations = budgetLimit,
                )
                if (decision == StaticBatchSyncDecision.DEFER_OVER_BUDGET) {
                    deferred = true
                    for (i in nextUnassignedIdx until chunkEnd) {
                        val id = localIdOf(unassignedScratch[i])
                        deferredMemberIds?.let { val _ = it.add(id) }
                        onRetainDeferredMember?.invoke(id)
                        // If this member had a pending relocation from an old batch, keep it there.
                        if (id in pendingRelocationBatch) {
                            val _ = pendingRelocationBatch.remove(id)
                            val _ = pendingRelocationSlot.remove(id)
                            val _ = assignedMemberIds.add(id)
                        }
                    }
                    nextUnassignedIdx = chunkEnd
                    continue
                }

                val capacity = StaticInstancingPolicy.selectCapacityTier(chunkSize, chunkLimit)
                val template = unassignedScratch[nextUnassignedIdx]
                val localHalf = localHalfExtentsOf(template)
                val memberIds = LongArray(capacity) { StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID }
                val transforms = FloatArray(capacity * 16)
                val memberTransformInputs = FloatArray(capacity * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE)
                val memberBoundRadii = FloatArray(capacity)
                val batchTextures = HashSet<UUID>()
                var batchHasPreview = false
                var batchUsesSecondaryMaps = false

                for (slot in 0 until chunkSize) {
                    val item = unassignedScratch[nextUnassignedIdx + slot]
                    val id = localIdOf(item)
                    memberIds[slot] = id
                    val px = posXOf(item)
                    val py = posYOf(item)
                    val pz = posZOf(item)
                    val rx = rotXOf(item)
                    val ry = rotYOf(item)
                    val rz = rotZOf(item)
                    val rw = rotWOf(item)
                    val sx = scaleXOf(item)
                    val sy = scaleYOf(item)
                    val sz = scaleZOf(item)
                    val _ = Geometry.transform(px, py, pz, rx, ry, rz, rw, sx, sy, sz, out = scratchTransforms)
                    scratchTransforms.copyInto(transforms, destinationOffset = slot * 16, startIndex = 0, endIndex = 16)
                    StaticInstancingPolicy.writeTransformInputs(
                        out = memberTransformInputs,
                        index = slot,
                        px = px,
                        py = py,
                        pz = pz,
                        rx = rx,
                        ry = ry,
                        rz = rz,
                        rw = rw,
                        sx = sx,
                        sy = sy,
                        sz = sz,
                    )
                    memberBoundRadii[slot] = StaticInstancingPolicy.computeBoundRadius(sx, sy, sz, localHalf)
                    if (hasPreviewMipOf(item)) batchHasPreview = true
                    if (usesSecondaryMaterialMapsOf(item)) batchUsesSecondaryMaps = true
                    val _ = batchTextures.addAll(referencedTexturesOf(item))
                    val _ = assignedMemberIds.add(id)
                    completePendingRelocation(id, onMemberTransformOrMembershipChanged)
                }
                for (slot in chunkSize until capacity) {
                    StaticInstancingPolicy.writeVacantTransform(transforms, slot)
                }
                val bounds = StaticInstancingPolicy.computeUnionBounds(
                    transforms = transforms,
                    memberBoundRadii = memberBoundRadii,
                    count = capacity,
                    outCenterHalfExtents = scratchBounds,
                    memberIds = memberIds,
                )
                createdOrRebuilt++
                val built = buildBatch(
                    key,
                    template,
                    memberIds,
                    transforms,
                    memberTransformInputs,
                    memberBoundRadii,
                    bounds,
                    batchTextures,
                    batchHasPreview,
                    chunkSize,
                )
                built.usesSecondaryMaterialMaps = batchUsesSecondaryMaps
                if (faceColorsOf != null) {
                    for (slot in 0 until chunkSize) {
                        val _ = writeSlotColors(built, slot, faceColorsOf(unassignedScratch[nextUnassignedIdx + slot]))
                    }
                    built.colorsDirty = true
                }
                val _ = batchesByKey.getOrPut(key) { ArrayList() }.add(built)
                nextUnassignedIdx = chunkEnd
            }
        }

        // Phase C: Retire empty batches and compact sustained low-occupancy batches past hysteresis.
        val keyIt = batchesByKey.entries.iterator()
        while (keyIt.hasNext()) {
            val entry = keyIt.next()
            val keyBatches = entry.value
            // Step C1: retire batches with 0 active members immediately.
            var writeIdx = 0
            for (i in keyBatches.indices) {
                val batch = keyBatches[i]
                if (batch.activeCount <= 0) {
                    destroyBatch(batch)
                } else {
                    keyBatches[writeIdx++] = batch
                }
            }
            while (keyBatches.size > writeIdx) {
                val _ = keyBatches.removeAt(keyBatches.size - 1)
            }

            // Step C2: evaluate hysteresis low-occupancy compaction on surviving batches.
            var bIdx = 0
            while (bIdx < keyBatches.size) {
                val batch = keyBatches[bIdx]
                var otherVacantSlots = 0
                for (otherIdx in keyBatches.indices) {
                    if (otherIdx == bIdx) continue
                    val other = keyBatches[otherIdx]
                    if (other.faces == batch.faces && other.materialInstances == batch.materialInstances) {
                        otherVacantSlots += (other.capacity - other.activeCount)
                    }
                }
                if (StaticInstancingPolicy.isLowOccupancyBatch(
                        activeCount = batch.activeCount,
                        capacity = batch.capacity,
                        otherVacantSlotsInKey = otherVacantSlots,
                    )
                ) {
                    batch.lowOccupancySyncCount++
                    if (batch.lowOccupancySyncCount >= compactionHysteresisPasses.coerceAtLeast(1)) {
                        if (otherVacantSlots >= batch.activeCount) {
                            // Zero-budget migration into vacant slots of other compatible batches.
                            migrateBatchMembersIntoOthers(batch, bIdx, keyBatches)
                            destroyBatch(batch)
                            val _ = keyBatches.removeAt(bIdx)
                            continue
                        } else if (StaticInstancingPolicy.selectCapacityTier(batch.activeCount, maxInstancesPerBatch) < batch.capacity &&
                            createdOrRebuilt < budgetLimit
                        ) {
                            val newCapacity = StaticInstancingPolicy.selectCapacityTier(batch.activeCount, maxInstancesPerBatch)
                            val compacted = compactBatchToCapacity(
                                oldBatch = batch,
                                newCapacity = newCapacity,
                                rebuildCompactedBatch = rebuildCompactedBatch,
                            )
                            destroyBatch(batch)
                            keyBatches[bIdx] = compacted
                            createdOrRebuilt++
                        }
                    }
                } else {
                    batch.lowOccupancySyncCount = 0
                }
                bIdx++
            }
            if (keyBatches.isEmpty()) {
                keyIt.remove()
            }
        }

        // Phase D: Upload dirty transforms/bounds, rebuild active-only lookup maps, flush scene ops.
        rebuildActiveLookupMaps { batch ->
            if (batch.transformsDirty) {
                onUploadTransforms(batch)
                batch.transformsDirty = false
                batch.boundsDirty = true
            }
            if (batch.colorsDirty) {
                onUploadColors?.invoke(batch)
                batch.colorsDirty = false
            }
            if (batch.boundsDirty) {
                val bounds = StaticInstancingPolicy.computeUnionBounds(
                    transforms = batch.transforms,
                    memberBoundRadii = batch.memberBoundRadii,
                    count = batch.capacity,
                    outCenterHalfExtents = scratchBounds,
                    memberIds = batch.memberIds,
                )
                onUpdateBounds(batch, bounds)
                batch.boundsDirty = false
            }
        }
        onFlushSceneMutations?.invoke()
        return StaticInstanceBatchSyncResult(
            createdOrRebuilt = createdOrRebuilt,
            deferred = deferred,
        )
    }

    private fun vacateSlot(
        batch: StickyStaticInstanceBatch<F, M, H>,
        slot: Int,
        onMemberTransformOrMembershipChanged: ((Float, Float, Float, Float, Boolean, Float, Float, Float, Float, Boolean) -> Unit)?,
    ) {
        if (batch.memberIds[slot] == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) return
        val base = slot * 16
        val prevX = batch.transforms[base + 12]
        val prevY = batch.transforms[base + 13]
        val prevZ = batch.transforms[base + 14]
        val prevR = batch.memberBoundRadii[slot]
        batch.memberIds[slot] = StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID
        batch.activeCount = (batch.activeCount - 1).coerceAtLeast(0)
        StaticInstancingPolicy.writeVacantTransform(batch.transforms, slot)
        batch.memberBoundRadii[slot] = 0f
        resetSlotColors(batch, slot)
        batch.transformsDirty = true
        batch.boundsDirty = true
        onMemberTransformOrMembershipChanged?.invoke(prevX, prevY, prevZ, prevR, true, 0f, 0f, 0f, 0f, false)
    }

    private fun completePendingRelocation(
        id: Long,
        onMemberTransformOrMembershipChanged: ((Float, Float, Float, Float, Boolean, Float, Float, Float, Float, Boolean) -> Unit)?,
    ) {
        val oldBatch = pendingRelocationBatch.remove(id) ?: return
        val oldSlot = pendingRelocationSlot.remove(id) ?: return
        if (oldBatch.memberIds[oldSlot] == id) {
            vacateSlot(oldBatch, oldSlot, onMemberTransformOrMembershipChanged)
        }
    }

    private fun assignIntoVacantSlot(
        batch: StickyStaticInstanceBatch<F, M, H>,
        slot: Int,
        item: T,
        id: Long,
        referencedTexturesOf: (T) -> Set<UUID>,
        hasPreviewMipOf: (T) -> Boolean,
        usesSecondaryMaterialMapsOf: (T) -> Boolean,
        posXOf: (T) -> Float,
        posYOf: (T) -> Float,
        posZOf: (T) -> Float,
        rotXOf: (T) -> Float,
        rotYOf: (T) -> Float,
        rotZOf: (T) -> Float,
        rotWOf: (T) -> Float,
        scaleXOf: (T) -> Float,
        scaleYOf: (T) -> Float,
        scaleZOf: (T) -> Float,
        faceColorsOf: ((T) -> FloatArray?)?,
        onMemberTransformOrMembershipChanged: ((Float, Float, Float, Float, Boolean, Float, Float, Float, Float, Boolean) -> Unit)?,
    ) {
        val px = posXOf(item)
        val py = posYOf(item)
        val pz = posZOf(item)
        val rx = rotXOf(item)
        val ry = rotYOf(item)
        val rz = rotZOf(item)
        val rw = rotWOf(item)
        val sx = scaleXOf(item)
        val sy = scaleYOf(item)
        val sz = scaleZOf(item)
        val _ = Geometry.transform(px, py, pz, rx, ry, rz, rw, sx, sy, sz, out = scratchTransforms)
        scratchTransforms.copyInto(batch.transforms, destinationOffset = slot * 16, startIndex = 0, endIndex = 16)
        StaticInstancingPolicy.writeTransformInputs(
            out = batch.memberTransformInputs,
            index = slot,
            px = px,
            py = py,
            pz = pz,
            rx = rx,
            ry = ry,
            rz = rz,
            rw = rw,
            sx = sx,
            sy = sy,
            sz = sz,
        )
        val newR = StaticInstancingPolicy.computeBoundRadius(sx, sy, sz, batch.localHalfExtents)
        batch.memberIds[slot] = id
        batch.memberBoundRadii[slot] = newR
        batch.activeCount++
        batch.lowOccupancySyncCount = 0
        val _ = batch.referencedTextures.addAll(referencedTexturesOf(item))
        if (hasPreviewMipOf(item)) batch.hasPreviewMip = true
        if (usesSecondaryMaterialMapsOf(item)) batch.usesSecondaryMaterialMaps = true
        if (faceColorsOf != null) {
            val _ = writeSlotColors(batch, slot, faceColorsOf(item))
            batch.colorsDirty = true
        }
        batch.transformsDirty = true
        batch.boundsDirty = true
        onMemberTransformOrMembershipChanged?.invoke(0f, 0f, 0f, 0f, false, px, py, pz, newR, true)
    }

    private fun migrateBatchMembersIntoOthers(
        source: StickyStaticInstanceBatch<F, M, H>,
        sourceIdx: Int,
        keyBatches: List<StickyStaticInstanceBatch<F, M, H>>,
    ) {
        var targetBatchIdx = 0
        var targetSlot = 0
        for (srcSlot in 0 until source.capacity) {
            val id = source.memberIds[srcSlot]
            if (id == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
            while (targetBatchIdx < keyBatches.size) {
                if (targetBatchIdx == sourceIdx) {
                    targetBatchIdx++
                    targetSlot = 0
                    continue
                }
                val target = keyBatches[targetBatchIdx]
                if (target.activeCount >= target.capacity ||
                    target.faces != source.faces ||
                    target.materialInstances != source.materialInstances
                ) {
                    targetBatchIdx++
                    targetSlot = 0
                    continue
                }
                while (targetSlot < target.capacity && target.memberIds[targetSlot] != StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) {
                    targetSlot++
                }
                if (targetSlot < target.capacity) {
                    target.memberIds[targetSlot] = id
                    source.transforms.copyInto(
                        destination = target.transforms,
                        destinationOffset = targetSlot * 16,
                        startIndex = srcSlot * 16,
                        endIndex = srcSlot * 16 + 16,
                    )
                    source.memberTransformInputs.copyInto(
                        destination = target.memberTransformInputs,
                        destinationOffset = targetSlot * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE,
                        startIndex = srcSlot * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE,
                        endIndex = srcSlot * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE + StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE,
                    )
                    target.memberBoundRadii[targetSlot] = source.memberBoundRadii[srcSlot]
                    copySlotColors(
                        src = source.instanceColors,
                        srcCapacity = source.capacity,
                        srcSlot = srcSlot,
                        dst = target.instanceColors,
                        dstCapacity = target.capacity,
                        dstSlot = targetSlot,
                        faceCount = source.faces.size,
                    )
                    target.colorsDirty = true
                    target.activeCount++
                    target.lowOccupancySyncCount = 0
                    val _ = target.referencedTextures.addAll(source.referencedTextures)
                    if (source.hasPreviewMip) target.hasPreviewMip = true
                    if (source.usesSecondaryMaterialMaps) target.usesSecondaryMaterialMaps = true
                    target.transformsDirty = true
                    target.boundsDirty = true
                    targetSlot++
                    break
                } else {
                    targetBatchIdx++
                    targetSlot = 0
                }
            }
        }
    }

    private fun compactBatchToCapacity(
        oldBatch: StickyStaticInstanceBatch<F, M, H>,
        newCapacity: Int,
        rebuildCompactedBatch: (
            oldBatch: StickyStaticInstanceBatch<F, M, H>,
            memberIds: LongArray,
            transforms: FloatArray,
            memberTransformInputs: FloatArray,
            memberBoundRadii: FloatArray,
            unionBounds: FloatArray,
            activeCount: Int,
        ) -> StickyStaticInstanceBatch<F, M, H>,
    ): StickyStaticInstanceBatch<F, M, H> {
        val memberIds = LongArray(newCapacity) { StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID }
        val transforms = FloatArray(newCapacity * 16)
        val memberTransformInputs = FloatArray(newCapacity * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE)
        val memberBoundRadii = FloatArray(newCapacity)
        var dstSlot = 0
        for (srcSlot in 0 until oldBatch.capacity) {
            val id = oldBatch.memberIds[srcSlot]
            if (id == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
            memberIds[dstSlot] = id
            oldBatch.transforms.copyInto(
                destination = transforms,
                destinationOffset = dstSlot * 16,
                startIndex = srcSlot * 16,
                endIndex = srcSlot * 16 + 16,
            )
            oldBatch.memberTransformInputs.copyInto(
                destination = memberTransformInputs,
                destinationOffset = dstSlot * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE,
                startIndex = srcSlot * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE,
                endIndex = srcSlot * StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE + StaticInstancingPolicy.TRANSFORM_INPUT_STRIDE,
            )
            memberBoundRadii[dstSlot] = oldBatch.memberBoundRadii[srcSlot]
            dstSlot++
        }
        for (slot in dstSlot until newCapacity) {
            StaticInstancingPolicy.writeVacantTransform(transforms, slot)
        }
        val bounds = StaticInstancingPolicy.computeUnionBounds(
            transforms = transforms,
            memberBoundRadii = memberBoundRadii,
            count = newCapacity,
            outCenterHalfExtents = scratchBounds,
            memberIds = memberIds,
        )
        val compacted = rebuildCompactedBatch(
            oldBatch,
            memberIds,
            transforms,
            memberTransformInputs,
            memberBoundRadii,
            bounds,
            dstSlot,
        )
        compacted.usesSecondaryMaterialMaps = oldBatch.usesSecondaryMaterialMaps
        var colorDstSlot = 0
        for (srcSlot in 0 until oldBatch.capacity) {
            if (oldBatch.memberIds[srcSlot] == StaticInstancingPolicy.VACANT_SLOT_MEMBER_ID) continue
            copySlotColors(
                src = oldBatch.instanceColors,
                srcCapacity = oldBatch.capacity,
                srcSlot = srcSlot,
                dst = compacted.instanceColors,
                dstCapacity = newCapacity,
                dstSlot = colorDstSlot,
                faceCount = oldBatch.faces.size,
            )
            colorDstSlot++
        }
        compacted.colorsDirty = true
        return compacted
    }

    private fun writeSlotColors(
        batch: StickyStaticInstanceBatch<F, M, H>,
        slot: Int,
        faceColors: FloatArray?,
    ): Boolean {
        val faceCount = batch.faces.size
        if (faceCount == 0 || faceColors == null) return false
        val capacity = batch.capacity
        val dst = batch.instanceColors
        var changed = false
        for (f in 0 until faceCount) {
            val srcBase = f * 4
            if (srcBase + 3 >= faceColors.size) break
            val dstBase = (f * capacity + slot) * 4
            if (dstBase + 3 >= dst.size) break
            for (k in 0 until 4) {
                val next = faceColors[srcBase + k]
                if (dst[dstBase + k] != next) {
                    dst[dstBase + k] = next
                    changed = true
                }
            }
        }
        return changed
    }

    private fun resetSlotColors(
        batch: StickyStaticInstanceBatch<F, M, H>,
        slot: Int,
    ) {
        val faceCount = batch.faces.size
        if (faceCount == 0) return
        val capacity = batch.capacity
        val dst = batch.instanceColors
        for (f in 0 until faceCount) {
            val dstBase = (f * capacity + slot) * 4
            if (dstBase + 3 >= dst.size) break
            dst[dstBase] = 1f
            dst[dstBase + 1] = 1f
            dst[dstBase + 2] = 1f
            dst[dstBase + 3] = 1f
        }
    }

    private fun copySlotColors(
        src: FloatArray,
        srcCapacity: Int,
        srcSlot: Int,
        dst: FloatArray,
        dstCapacity: Int,
        dstSlot: Int,
        faceCount: Int,
    ) {
        for (f in 0 until faceCount) {
            val srcBase = (f * srcCapacity + srcSlot) * 4
            val dstBase = (f * dstCapacity + dstSlot) * 4
            if (srcBase + 3 >= src.size || dstBase + 3 >= dst.size) break
            dst[dstBase] = src[srcBase]
            dst[dstBase + 1] = src[srcBase + 1]
            dst[dstBase + 2] = src[srcBase + 2]
            dst[dstBase + 3] = src[srcBase + 3]
        }
    }
}
