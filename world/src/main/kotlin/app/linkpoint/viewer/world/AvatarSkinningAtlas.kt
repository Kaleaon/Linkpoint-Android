package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.LlMesh
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer

/**
 * Per-skeleton packed `SkinningBuffer` slab manager with reference-counted slice deduplication,
 * dynamic slab growth/overflow, strict rebind-before-destroy ordering, and single-JNI batched
 * matrix uploads per active slab per pose tick.
 *
 * Pools are isolated by `(PoolOwnerKind, ownerLocalId)` so classic avatar bodies + rigged
 * attachments (`AVATAR`) and in-world or attached Animesh linksets (`ANIMESH`) never share slabs
 * or pose revisions even if an Animesh linkset is attached to an avatar.
 *
 * Parameterized over buffer type [B] (bound to Filament's `SkinningBuffer` in [AvatarRenderer])
 * so all allocation, deduplication, growth, overflow, batched upload, and teardown invariants can
 * be verified in pure-JVM unit tests without native Filament JNI.
 *
 * Render-thread only; intentionally unsynchronized.
 */
internal class AvatarSkinningAtlas<B : Any>(
    private val createBuffer: (boneCount: Int) -> B,
    private val destroyBuffer: (B) -> Unit,
    private val uploadMatrices: (buffer: B, data: ByteBuffer, boneCount: Int, offset: Int) -> Unit,
    private val initialSlabBones: Int = DEFAULT_INITIAL_SLAB_BONES,
    private val maxSlabBones: Int = DEFAULT_MAX_SLAB_BONES,
) {
    init {
        require(initialSlabBones >= SharedBoneStagingBuffer.MAX_GPU_BONES) {
            "initialSlabBones ($initialSlabBones) must be >= ${SharedBoneStagingBuffer.MAX_GPU_BONES}"
        }
        require(maxSlabBones >= initialSlabBones) {
            "maxSlabBones ($maxSlabBones) must be >= initialSlabBones ($initialSlabBones)"
        }
    }

    /**
     * Structural deduplication key for `(LlMesh.MeshSkin, activeJointIndices, boneCount)` within
     * a single avatar's slab pool. Attachments sharing an identical key produce identical flattened
     * bone palettes for every [AvatarPose] and therefore share a single reference-counted slice.
     */
    internal class SkinSliceKey(
        val skin: LlMesh.MeshSkin,
        val activeJointIndices: IntArray?,
        val boneCount: Int,
    ) {
        private val cachedHash: Int = computeHash(skin, activeJointIndices, boneCount)

        override fun hashCode(): Int = cachedHash

        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is SkinSliceKey) return false
            if (cachedHash != other.cachedHash || boneCount != other.boneCount) return false
            if (!intArraysEqual(activeJointIndices, other.activeJointIndices)) return false
            if (skin === other.skin) return true
            return skinsEqual(skin, other.skin)
        }

        private companion object {
            fun computeHash(
                skin: LlMesh.MeshSkin,
                activeJointIndices: IntArray?,
                boneCount: Int,
            ): Int {
                var h = boneCount
                h = 31 * h + (activeJointIndices?.contentHashCode() ?: 0)
                h = 31 * h + skin.jointNames.hashCode()
                h = 31 * h + skin.bindShape.contentHashCode()
                h = 31 * h + (skin.pelvisOffset?.toBits() ?: 0)
                for (i in skin.inverseBind.indices) {
                    h = 31 * h + skin.inverseBind[i].contentHashCode()
                }
                val alt = skin.altInverseBind
                if (alt != null) {
                    h = 31 * h + alt.size
                    for (i in alt.indices) {
                        h = 31 * h + alt[i].contentHashCode()
                    }
                }
                return h
            }

            fun intArraysEqual(a: IntArray?, b: IntArray?): Boolean = when {
                a === b -> true
                a == null || b == null -> false
                else -> a.contentEquals(b)
            }

            fun matrixListsEqual(a: List<FloatArray>?, b: List<FloatArray>?): Boolean {
                if (a === b) return true
                if (a == null || b == null || a.size != b.size) return false
                for (i in a.indices) {
                    if (!a[i].contentEquals(b[i])) return false
                }
                return true
            }

            fun skinsEqual(a: LlMesh.MeshSkin, b: LlMesh.MeshSkin): Boolean = a.pelvisOffset == b.pelvisOffset &&
                a.jointNames == b.jointNames &&
                a.bindShape.contentEquals(b.bindShape) &&
                matrixListsEqual(a.inverseBind, b.inverseBind) &&
                matrixListsEqual(a.altInverseBind, b.altInverseBind)
        }
    }

    internal data class FreeRange(
        var offset: Int,
        var count: Int,
    ) {
        val end: Int get() = offset + count
    }

    /** A contiguous `(offset, boneCount)` slice inside a [Slab], potentially shared across attachments. */
    internal class Slice<B : Any>(
        val key: SkinSliceKey,
        val slab: Slab<B>,
        val offset: Int,
        val boneCount: Int,
    ) {
        var refCount: Int = 0
        var lastUploadedPoseRevision: Long = Long.MIN_VALUE
        var dirtyForFlush: Boolean = false
        var pendingPose: AvatarPose? = null
        var pendingPoseRevision: Long = Long.MIN_VALUE
        val bindings: MutableList<SliceHandle<B>> = mutableListOf()
    }

    /** Skeleton pool ownership namespace keeping avatar and Animesh pose revisions isolated. */
    internal enum class PoolOwnerKind {
        AVATAR,
        ANIMESH,
    }

    /** Typed pool key isolating [PoolOwnerKind.AVATAR] and [PoolOwnerKind.ANIMESH] slab pools. */
    internal data class PoolKey(
        val kind: PoolOwnerKind,
        val ownerLocalId: Long,
    )

    /** Per-entity handle referencing a (possibly deduplicated) [Slice]. */
    internal class SliceHandle<B : Any>(
        val poolKey: PoolKey,
        val slice: Slice<B>,
    ) {
        internal var onRebind: ((buffer: B, offset: Int) -> Unit)? = null
        internal var released: Boolean = false

        val ownerKind: PoolOwnerKind get() = poolKey.kind
        val ownerLocalId: Long get() = poolKey.ownerLocalId
        val avatarLocalId: Long get() = poolKey.ownerLocalId
        val buffer: B get() = slice.slab.buffer
        val offset: Int get() = slice.offset
        val boneCount: Int get() = slice.boneCount
    }

    /** A single GPU `SkinningBuffer` slab owned by one avatar. */
    internal class Slab<B : Any>(
        var buffer: B,
        var capacity: Int,
    ) {
        /** CPU mirror of this slab's bone matrices so batched span uploads never corrupt clean slices. */
        var shadowPalette: FloatArray = createIdentityPalette(capacity)
        val freeRanges: MutableList<FreeRange> = mutableListOf(FreeRange(0, capacity))
        val activeSlices: MutableList<Slice<B>> = mutableListOf()
        val dirtySlices: MutableList<Slice<B>> = mutableListOf()
        var queuedForFlush: Boolean = false

        /** Exclusive upper bound of active bone indices currently allocated in this slab. */
        fun activeHighWaterMark(): Int {
            var maxEnd = 0
            for (i in activeSlices.indices) {
                val end = activeSlices[i].offset + activeSlices[i].boneCount
                if (end > maxEnd) maxEnd = end
            }
            return maxEnd
        }
    }

    private class SkeletonPool<B : Any> {
        val slabs: MutableList<Slab<B>> = mutableListOf()
        val slicesByKey: HashMap<SkinSliceKey, Slice<B>> = HashMap()
    }

    private val pools = HashMap<PoolKey, SkeletonPool<B>>()
    private val dirtySlabs = ArrayList<Slab<B>>()
    private var stagingDirectBuffer: ByteBuffer? = null
    private var stagingFloatView: FloatBuffer? = null
    private var flattenScratch: FloatArray? = null

    /** Total number of active skeleton pools across both [PoolOwnerKind.AVATAR] and [PoolOwnerKind.ANIMESH]. */
    val activePoolCount: Int get() = pools.size

    /** Number of avatars currently owning at least one active slab. */
    val activeAvatarCount: Int get() = pools.keys.count { it.kind == PoolOwnerKind.AVATAR }

    /** Number of Animesh roots currently owning at least one active slab. */
    val activeAnimeshCount: Int get() = pools.keys.count { it.kind == PoolOwnerKind.ANIMESH }

    /** Total number of active slabs across all skeleton pools. */
    val activeSlabCount: Int
        get() {
            var total = 0
            for (pool in pools.values) total += pool.slabs.size
            return total
        }

    /** Number of active slabs currently owned by `(ownerKind, ownerLocalId)`. */
    fun slabCountForPool(ownerKind: PoolOwnerKind, ownerLocalId: Long): Int = pools[PoolKey(ownerKind, ownerLocalId)]?.slabs?.size ?: 0

    /** Number of unique deduplicated slices currently owned by `(ownerKind, ownerLocalId)`. */
    fun uniqueSliceCountForPool(ownerKind: PoolOwnerKind, ownerLocalId: Long): Int = pools[PoolKey(ownerKind, ownerLocalId)]?.slicesByKey?.size ?: 0

    /** Number of active slabs currently owned by [avatarLocalId]. */
    fun slabCountForAvatar(avatarLocalId: Long): Int = slabCountForPool(PoolOwnerKind.AVATAR, avatarLocalId)

    /** Number of unique deduplicated slices currently owned by [avatarLocalId]. */
    fun uniqueSliceCountForAvatar(avatarLocalId: Long): Int = uniqueSliceCountForPool(PoolOwnerKind.AVATAR, avatarLocalId)

    /** Number of active slabs currently owned by [animeshRootLocalId]. */
    fun slabCountForAnimesh(animeshRootLocalId: Long): Int = slabCountForPool(PoolOwnerKind.ANIMESH, animeshRootLocalId)

    /** Number of unique deduplicated slices currently owned by [animeshRootLocalId]. */
    fun uniqueSliceCountForAnimesh(animeshRootLocalId: Long): Int = uniqueSliceCountForPool(PoolOwnerKind.ANIMESH, animeshRootLocalId)

    /**
     * Acquire a `(offset, boneCount)` slice in `(ownerKind, ownerLocalId)`'s shared slab pool.
     *
     * If an identical `(skin, activeJointIndices, boneCount)` slice already exists in this pool,
     * its reference count is incremented and the same slice is reused. Otherwise a contiguous range
     * is allocated from an existing slab, growing up to [maxSlabBones] or overflowing to a new
     * secondary slab when full.
     */
    fun acquire(
        ownerKind: PoolOwnerKind,
        ownerLocalId: Long,
        skin: LlMesh.MeshSkin,
        activeJointIndices: IntArray?,
        boneCount: Int,
    ): SliceHandle<B> {
        require(boneCount in 1..SharedBoneStagingBuffer.MAX_GPU_BONES) {
            "boneCount ($boneCount) must be in 1..${SharedBoneStagingBuffer.MAX_GPU_BONES}"
        }
        val poolKey = PoolKey(ownerKind, ownerLocalId)
        val pool = pools.getOrPut(poolKey) { SkeletonPool() }
        val key = SkinSliceKey(skin, activeJointIndices, boneCount)
        val existing = pool.slicesByKey[key]
        if (existing != null) {
            val handle = SliceHandle(poolKey, existing)
            existing.refCount++
            existing.bindings.add(handle)
            return handle
        }

        val (slab, offset) = allocateRange(pool, boneCount)
        val slice = Slice(key = key, slab = slab, offset = offset, boneCount = boneCount)
        val handle = SliceHandle(poolKey, slice)
        slice.refCount = 1
        slice.bindings.add(handle)
        slab.activeSlices.add(slice)
        pool.slicesByKey[key] = slice
        return handle
    }

    /** Acquire a slice in [avatarLocalId]'s [PoolOwnerKind.AVATAR] slab pool. */
    fun acquire(
        avatarLocalId: Long,
        skin: LlMesh.MeshSkin,
        activeJointIndices: IntArray?,
        boneCount: Int,
    ): SliceHandle<B> = acquire(
        ownerKind = PoolOwnerKind.AVATAR,
        ownerLocalId = avatarLocalId,
        skin = skin,
        activeJointIndices = activeJointIndices,
        boneCount = boneCount,
    )

    /** Register the renderable rebind callback invoked if the handle's slab later grows. */
    fun bind(handle: SliceHandle<B>, onRebind: (buffer: B, offset: Int) -> Unit) {
        if (handle.released) return
        handle.onRebind = onRebind
    }

    /**
     * Queue [handle]'s slice as dirty for the current pose tick's batched flush.
     * Multiple attachments sharing a deduplicated slice coalesce into one flatten + upload.
     */
    fun markSliceDirty(
        handle: SliceHandle<B>,
        pose: AvatarPose,
        poseRevision: Long,
    ) {
        if (handle.released) return
        val slice = handle.slice
        if (slice.lastUploadedPoseRevision == poseRevision && !slice.dirtyForFlush) {
            return
        }
        slice.pendingPose = pose
        slice.pendingPoseRevision = poseRevision
        if (!slice.dirtyForFlush) {
            slice.dirtyForFlush = true
            val slab = slice.slab
            slab.dirtySlices.add(slice)
            if (!slab.queuedForFlush) {
                slab.queuedForFlush = true
                dirtySlabs.add(slab)
            }
        }
    }

    /**
     * Immediately flatten and upload a single slice (used on initial attachment spawn or
     * standalone non-batched reskin). Skips redundant work if the deduplicated slice was already
     * uploaded at [poseRevision]. Returns the flattened 0-based palette if flattened, or `null`
     * if skipped/already up-to-date.
     */
    fun uploadSliceImmediate(
        handle: SliceHandle<B>,
        pose: AvatarPose,
        poseRevision: Long,
        forceUpload: Boolean = false,
        flatten: (skin: LlMesh.MeshSkin, pose: AvatarPose, activeJointIndices: IntArray?, scratch: FloatArray?) -> FloatArray,
    ): FloatArray? {
        if (handle.released) return null
        val slice = handle.slice
        if (!forceUpload && poseRevision >= 0L && slice.lastUploadedPoseRevision == poseRevision) {
            return null
        }
        val flat = flatten(slice.key.skin, pose, slice.key.activeJointIndices, flattenScratch)
        flattenScratch = flat
        val neededFloats = slice.boneCount * SharedBoneStagingBuffer.FLOATS_PER_BONE
        if (flat.size < neededFloats) return null
        val slab = slice.slab
        System.arraycopy(flat, 0, slab.shadowPalette, slice.offset * SharedBoneStagingBuffer.FLOATS_PER_BONE, neededFloats)
        val directBuf = stageRange(slab.shadowPalette, slice.offset, slice.boneCount)
        uploadMatrices(slab.buffer, directBuf, slice.boneCount, slice.offset)
        if (poseRevision >= 0L) {
            slice.lastUploadedPoseRevision = poseRevision
        }
        slice.dirtyForFlush = false
        slice.pendingPose = null
        return flat
    }

    /**
     * Flush all slabs dirtied during the current frame, flattening each unique dirty slice once
     * and issuing **at most one** [uploadMatrices] JNI call per active dirty slab.
     *
     * Returns the number of slab upload calls issued.
     */
    fun flushDirtySlabs(
        flatten: (skin: LlMesh.MeshSkin, pose: AvatarPose, activeJointIndices: IntArray?, scratch: FloatArray?) -> FloatArray,
        onSliceFlattened: (slice: Slice<B>, flatPalette: FloatArray, poseRevision: Long) -> Unit = { _, _, _ -> },
    ): Int {
        if (dirtySlabs.isEmpty()) return 0
        var uploadCount = 0
        for (sIdx in dirtySlabs.indices) {
            val slab = dirtySlabs[sIdx]
            slab.queuedForFlush = false
            val dirty = slab.dirtySlices
            if (dirty.isEmpty()) continue
            var minOffset = Int.MAX_VALUE
            var maxEnd = 0
            for (i in dirty.indices) {
                val slice = dirty[i]
                slice.dirtyForFlush = false
                val pose = slice.pendingPose
                val poseRev = slice.pendingPoseRevision
                slice.pendingPose = null
                if (pose == null || slice.refCount <= 0) continue
                if (poseRev >= 0L && slice.lastUploadedPoseRevision == poseRev) continue
                val flat = flatten(slice.key.skin, pose, slice.key.activeJointIndices, flattenScratch)
                flattenScratch = flat
                val neededFloats = slice.boneCount * SharedBoneStagingBuffer.FLOATS_PER_BONE
                if (flat.size < neededFloats) continue
                System.arraycopy(flat, 0, slab.shadowPalette, slice.offset * SharedBoneStagingBuffer.FLOATS_PER_BONE, neededFloats)
                slice.lastUploadedPoseRevision = poseRev
                if (slice.offset < minOffset) minOffset = slice.offset
                val end = slice.offset + slice.boneCount
                if (end > maxEnd) maxEnd = end
                onSliceFlattened(slice, flat, poseRev)
            }
            dirty.clear()
            if (minOffset < maxEnd) {
                val span = maxEnd - minOffset
                val directBuf = stageRange(slab.shadowPalette, minOffset, span)
                uploadMatrices(slab.buffer, directBuf, span, minOffset)
                uploadCount++
            }
        }
        dirtySlabs.clear()
        return uploadCount
    }

    /**
     * Release an attachment's [handle]. Callers MUST remove and destroy all Filament entities
     * referencing this handle BEFORE calling [release], so that when the last slice in a slab
     * is freed, [destroyBuffer] runs with zero live renderables referencing the slab.
     */
    fun release(handle: SliceHandle<B>) {
        if (handle.released) return
        handle.released = true
        handle.onRebind = null
        val slice = handle.slice
        val _ = slice.bindings.remove(handle)
        slice.refCount--
        if (slice.refCount > 0) return

        val slab = slice.slab
        slice.dirtyForFlush = false
        slice.pendingPose = null
        val _ = slab.dirtySlices.remove(slice)
        val _ = slab.activeSlices.remove(slice)
        val pool = pools[handle.poolKey]
        val _ = pool?.slicesByKey?.remove(slice.key)
        freeRange(slab, slice.offset, slice.boneCount)

        if (slab.activeSlices.isEmpty()) {
            slab.dirtySlices.clear()
            slab.queuedForFlush = false
            val _ = dirtySlabs.remove(slab)
            val _ = pool?.slabs?.remove(slab)
            if (pool != null && pool.slabs.isEmpty()) {
                val _ = pools.remove(handle.poolKey)
            }
            destroyBuffer(slab.buffer)
        }
    }

    /** Release reusable staging buffers; they are reallocated lazily on the next upload. */
    fun trimStagingBuffers() {
        stagingDirectBuffer = null
        stagingFloatView = null
        flattenScratch = null
    }

    /** Destroy all remaining slabs and release staging memory (called during renderer teardown). */
    fun clear() {
        clearInternal(destroyBuffers = true)
    }

    /**
     * Release all Kotlin pool, slice, and staging state without invoking [destroyBuffer] on GPU
     * slabs (called during stalled-engine CPU-only emergency teardown when live renderables may
     * still reference pooled `SkinningBuffer` slabs and native `Engine.destroy*` calls are
     * forbidden).
     */
    fun clearCpuOnly() {
        clearInternal(destroyBuffers = false)
    }

    private fun clearInternal(destroyBuffers: Boolean) {
        dirtySlabs.clear()
        for (pool in pools.values) {
            for (slab in pool.slabs) {
                for (slice in slab.activeSlices) {
                    for (handle in slice.bindings) {
                        handle.released = true
                        handle.onRebind = null
                    }
                    slice.bindings.clear()
                    slice.refCount = 0
                    slice.dirtyForFlush = false
                    slice.pendingPose = null
                }
                slab.activeSlices.clear()
                slab.dirtySlices.clear()
                slab.queuedForFlush = false
                if (destroyBuffers) {
                    destroyBuffer(slab.buffer)
                }
            }
            pool.slabs.clear()
            pool.slicesByKey.clear()
        }
        pools.clear()
        trimStagingBuffers()
    }

    private fun allocateRange(pool: SkeletonPool<B>, boneCount: Int): Pair<Slab<B>, Int> {
        // 1. First-fit from an existing slab's free list.
        for (i in pool.slabs.indices) {
            val slab = pool.slabs[i]
            val offset = takeFreeRange(slab, boneCount)
            if (offset >= 0) return slab to offset
        }
        // 2. Grow an existing slab (up to maxSlabBones) if doing so can accommodate boneCount.
        for (i in pool.slabs.indices) {
            val slab = pool.slabs[i]
            if (slab.capacity >= maxSlabBones) continue
            val trailingFree = trailingFreeBones(slab)
            val neededCapacity = slab.capacity + (boneCount - trailingFree)
            if (neededCapacity <= maxSlabBones) {
                val targetCapacity = nextCapacity(neededCapacity).coerceAtMost(maxSlabBones)
                growSlab(slab, targetCapacity)
                val offset = takeFreeRange(slab, boneCount)
                if (offset >= 0) return slab to offset
            }
        }
        // 3. Overflow to a new secondary slab.
        val newCap = nextCapacity(maxOf(initialSlabBones, boneCount)).coerceAtMost(maxSlabBones)
        val newSlab = Slab(buffer = createBuffer(newCap), capacity = newCap)
        pool.slabs.add(newSlab)
        val offset = takeFreeRange(newSlab, boneCount)
        check(offset >= 0) { "Fresh slab of capacity $newCap failed to allocate $boneCount bones" }
        return newSlab to offset
    }

    private fun growSlab(slab: Slab<B>, newCapacity: Int) {
        val oldCapacity = slab.capacity
        val oldBuffer = slab.buffer
        val newBuffer = createBuffer(newCapacity)

        // Expand CPU shadow palette, preserving existing matrices and initializing new slots to identity.
        val newShadow = createIdentityPalette(newCapacity)
        System.arraycopy(slab.shadowPalette, 0, newShadow, 0, slab.shadowPalette.size)
        slab.shadowPalette = newShadow
        slab.capacity = newCapacity
        slab.buffer = newBuffer
        freeRange(slab, oldCapacity, newCapacity - oldCapacity)

        // Seed newBuffer with existing active slice matrices so already-posed attachments never flash T-pose.
        val highWater = slab.activeHighWaterMark()
        if (highWater > 0) {
            val directBuf = stageRange(newShadow, 0, highWater)
            uploadMatrices(newBuffer, directBuf, highWater, 0)
        }

        // Strict rebind-before-destroy: rebind every live entity to newBuffer BEFORE destroying oldBuffer.
        for (i in slab.activeSlices.indices) {
            val slice = slab.activeSlices[i]
            for (j in slice.bindings.indices) {
                slice.bindings[j].onRebind?.invoke(newBuffer, slice.offset)
            }
        }
        destroyBuffer(oldBuffer)
    }

    private fun takeFreeRange(slab: Slab<B>, boneCount: Int): Int {
        val ranges = slab.freeRanges
        for (i in ranges.indices) {
            val r = ranges[i]
            if (r.count >= boneCount) {
                val offset = r.offset
                if (r.count == boneCount) {
                    val _ = ranges.removeAt(i)
                } else {
                    r.offset += boneCount
                    r.count -= boneCount
                }
                return offset
            }
        }
        return -1
    }

    private fun trailingFreeBones(slab: Slab<B>): Int {
        val ranges = slab.freeRanges
        if (ranges.isEmpty()) return 0
        val last = ranges[ranges.lastIndex]
        return if (last.end == slab.capacity) last.count else 0
    }

    private fun freeRange(slab: Slab<B>, offset: Int, count: Int) {
        if (count <= 0) return
        val ranges = slab.freeRanges
        var insertIdx = 0
        while (insertIdx < ranges.size && ranges[insertIdx].offset < offset) {
            insertIdx++
        }
        ranges.add(insertIdx, FreeRange(offset, count))
        // Coalesce with next range if contiguous.
        if (insertIdx + 1 < ranges.size && ranges[insertIdx].end == ranges[insertIdx + 1].offset) {
            ranges[insertIdx].count += ranges[insertIdx + 1].count
            val _ = ranges.removeAt(insertIdx + 1)
        }
        // Coalesce with previous range if contiguous.
        if (insertIdx > 0 && ranges[insertIdx - 1].end == ranges[insertIdx].offset) {
            ranges[insertIdx - 1].count += ranges[insertIdx].count
            val _ = ranges.removeAt(insertIdx)
        }
    }

    private fun stageRange(shadowPalette: FloatArray, boneOffset: Int, boneCount: Int): ByteBuffer {
        val neededFloats = boneCount * SharedBoneStagingBuffer.FLOATS_PER_BONE
        val neededBytes = boneCount * SharedBoneStagingBuffer.BYTES_PER_BONE
        var buf = stagingDirectBuffer
        var floats = stagingFloatView
        if (buf == null || buf.capacity() < neededBytes || floats == null) {
            buf = ByteBuffer.allocateDirect(neededBytes).order(ByteOrder.nativeOrder())
            stagingDirectBuffer = buf
            floats = buf.asFloatBuffer()
            stagingFloatView = floats
        }
        floats.clear()
        floats.put(shadowPalette, boneOffset * SharedBoneStagingBuffer.FLOATS_PER_BONE, neededFloats)
        buf.clear()
        buf.limit(neededBytes)
        return buf
    }

    private fun nextCapacity(minBones: Int): Int {
        var cap = initialSlabBones
        while (cap < minBones && cap < maxSlabBones) {
            cap = (cap shl 1).coerceAtMost(maxSlabBones)
        }
        return cap.coerceAtLeast(minBones)
    }

    companion object {
        const val DEFAULT_INITIAL_SLAB_BONES: Int = 256
        const val DEFAULT_MAX_SLAB_BONES: Int = 2048

        /**
         * Resolve the typed [PoolKey] for a GPU-skinned entity so system avatar bodies and rigged
         * attachments share an [PoolOwnerKind.AVATAR] pool keyed by `ownerAvatarLocalId`, while
         * in-world or attached Animesh parts use an isolated [PoolOwnerKind.ANIMESH] pool keyed by
         * `animeshRootLocalId`.
         */
        internal fun resolvePoolKey(
            isAvatar: Boolean,
            isRiggedAttachment: Boolean,
            isAnimesh: Boolean,
            objectLocalId: Long,
            ownerAvatarLocalId: Long?,
            animeshRootLocalId: Long?,
            hasSkin: Boolean,
        ): PoolKey? {
            if (!hasSkin) return null
            return when {
                isAnimesh -> PoolKey(
                    kind = PoolOwnerKind.ANIMESH,
                    ownerLocalId = animeshRootLocalId ?: objectLocalId,
                )

                isRiggedAttachment && ownerAvatarLocalId != null -> PoolKey(
                    kind = PoolOwnerKind.AVATAR,
                    ownerLocalId = ownerAvatarLocalId,
                )

                isAvatar -> PoolKey(
                    kind = PoolOwnerKind.AVATAR,
                    ownerLocalId = ownerAvatarLocalId ?: objectLocalId,
                )

                else -> null
            }
        }

        private fun createIdentityPalette(boneCount: Int): FloatArray {
            val arr = FloatArray(boneCount * SharedBoneStagingBuffer.FLOATS_PER_BONE)
            var i = 0
            while (i < arr.size) {
                arr[i] = 1f
                arr[i + 5] = 1f
                arr[i + 10] = 1f
                arr[i + 15] = 1f
                i += SharedBoneStagingBuffer.FLOATS_PER_BONE
            }
            return arr
        }
    }
}
