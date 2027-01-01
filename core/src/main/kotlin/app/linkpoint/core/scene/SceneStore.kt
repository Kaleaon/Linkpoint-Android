package app.linkpoint.core.scene

import app.linkpoint.core.net.Received
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * The objects of the current region as the simulator described them. Pure state: it neither
 * draws nor talks to the network. [version] changes whenever the set or any object changes;
 * [structuralVersion] changes only on topology, appearance, media, override, or texture-bearing
 * updates (not texture-free motion updates); [lightVersion] changes only when light-emitting
 * objects, their light/projector properties, or their resolved world transforms change.
 */
class SceneStore(
    internal val clockNanos: () -> Long = System::nanoTime,
    private val selfIdProvider: () -> java.util.UUID? = { null },
) {
    enum class MotionConsumer {
        FILAMENT,
        GLES,
    }

    data class MotionDirtyBatch(
        val localIds: LongArray,
        val overflowed: Boolean,
    ) {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is MotionDirtyBatch) return false
            return overflowed == other.overflowed && localIds.contentEquals(other.localIds)
        }

        override fun hashCode(): Int = 31 * localIds.contentHashCode() + overflowed.hashCode()

        companion object {
            val EMPTY = MotionDirtyBatch(LongArray(0), overflowed = false)
            val OVERFLOW = MotionDirtyBatch(LongArray(0), overflowed = true)
        }
    }

    internal data class AttachItemKey(
        val parentLocalId: Long,
        val attachItemId: java.util.UUID,
    )

    internal val objects = ConcurrentHashMap<Long, SimObject>()
    internal val fullIdToLocalId = ConcurrentHashMap<java.util.UUID, Long>()
    internal val attachItemToLocalId = ConcurrentHashMap<AttachItemKey, Long>()
    internal val avatarIds = ConcurrentHashMap.newKeySet<Long>()

    @PublishedApi internal val lightIds = ConcurrentHashMap.newKeySet<Long>()

    @PublishedApi internal val reflectionProbeIds = ConcurrentHashMap.newKeySet<Long>()
    internal val particleIds = ConcurrentHashMap.newKeySet<Long>()
    internal val animeshIds = ConcurrentHashMap.newKeySet<Long>()
    internal val soundIds = ConcurrentHashMap.newKeySet<Long>()
    internal val hoverTextIds = ConcurrentHashMap.newKeySet<Long>()
    internal val childrenByParent = ConcurrentHashMap<Long, MutableSet<Long>>()
    internal val worldSpatialIndex = SpatialOctree()
    internal val dirtyMediaLocalIds = ConcurrentHashMap.newKeySet<Long>()
    internal val dirtyWaterLocalIds = ConcurrentHashMap.newKeySet<Long>()
    internal val killedFullIds = ConcurrentHashMap<java.util.UUID, Boolean>()
    internal val attachmentLifecycleEvents = ConcurrentLinkedQueue<AttachmentLifecycleEvent>()
    internal val motionStates = ConcurrentHashMap<Long, MotionState>()
    internal val activeMovingIds = ConcurrentHashMap.newKeySet<Long>()
    internal val motionQueues = Array(MotionConsumer.entries.size) { BoundedMotionQueue(MAX_DIRTY_MOTION_IDS) }
    internal val objectUpdateBlips = ObjectUpdateBlipBuffer()

    /**
     * Volatile gate synced from `RenderDebugFilter.showObjectUpdates` by active renderers.
     * When `false` (default), packet ingest skips all blip allocation and buffering.
     */
    @Volatile var captureObjectUpdateBlips: Boolean = false

    fun collectActiveObjectUpdateBlips(
        nowNanos: Long = clockNanos(),
        out: MutableList<ObjectUpdateBlip>,
    ): Int = objectUpdateBlips.collectActive(nowNanos, out)

    fun clearObjectUpdateBlips() {
        objectUpdateBlips.clear()
    }

    internal fun recordObjectUpdateBlip(
        x: Float,
        y: Float,
        z: Float,
        kind: ObjectUpdateBlipKind,
        nowNanos: Long = clockNanos(),
    ) {
        if (!captureObjectUpdateBlips) return
        objectUpdateBlips.record(x, y, z, kind, nowNanos)
    }

    internal fun recordObjectUpdateBlipForObject(
        obj: SimObject,
        kind: ObjectUpdateBlipKind,
        nowNanos: Long = clockNanos(),
    ) {
        if (!captureObjectUpdateBlips) return
        val pos = FloatArray(3)
        if (worldPosition(obj, pos, 0)) {
            objectUpdateBlips.record(pos[0], pos[1], pos[2], kind, nowNanos)
        } else {
            objectUpdateBlips.record(obj.position.x, obj.position.y, obj.position.z, kind, nowNanos)
        }
    }

    private val _revision = MutableStateFlow(0L)

    /** Flow mirror of [version]: bumps on any object change, incl. motion [structuralRevision] excludes. */
    val revision: StateFlow<Long> = _revision.asStateFlow()

    @Volatile var version: Long = 0
        internal set(value) {
            field = value
            _revision.value = value
        }

    @Volatile var structuralVersion: Long = 0
        private set

    @Volatile var lightVersion: Long = 0
        internal set

    private val _animationEpoch = AtomicLong(0L)

    /** Animation epoch bumped on scene clears/handoffs so retained players rebase AnimSequenceID. */
    val animationEpoch: Long get() = _animationEpoch.get()

    /** Advance [animationEpoch] so retained [AnimationPlayer] instances rebase sequence IDs. */
    fun advanceAnimationEpoch() {
        val _ = _animationEpoch.incrementAndGet()
    }

    private val _structuralRevision = MutableStateFlow(0L)

    /**
     * Monotonic revision counter incremented non-blockingly whenever scene topology,
     * attachments, textures, media, or PBR material overrides change.
     */
    val structuralRevision: StateFlow<Long> = _structuralRevision.asStateFlow()

    internal fun bumpStructuralVersion() {
        structuralVersion++
        _structuralRevision.update { it + 1L }
    }

    private val _selfAttachmentRevision = MutableStateFlow(0L)

    /**
     * Monotonic revision counter incremented non-blockingly only when the local avatar object
     * or an object parented to the local avatar changes topology, attachment point, flags,
     * geometry, media, or PBR material overrides.
     */
    val selfAttachmentRevision: StateFlow<Long> = _selfAttachmentRevision.asStateFlow()

    internal fun bumpSelfAttachmentRevision() {
        _selfAttachmentRevision.update { it + 1L }
    }

    private val _mediaRevision = MutableStateFlow(0L)

    /**
     * Monotonic revision counter incremented non-blockingly only when object media entries
     * change via [applyObjectMedia], an object is removed, or the region is cleared.
     */
    val mediaRevision: StateFlow<Long> = _mediaRevision.asStateFlow()

    internal fun bumpMediaRevision() {
        _mediaRevision.update { it + 1L }
    }

    /** Observe the latest [SimObject] for [fullId] on media updates, removal, or region clear. */
    fun observeObjectMedia(fullId: java.util.UUID): Flow<SimObject?> = mediaRevision.map { findByFullId(fullId) }.distinctUntilChanged()

    internal fun currentSelfAvatarId(): java.util.UUID? = selfIdProvider()

    internal fun currentSelfLocalId(selfId: java.util.UUID? = currentSelfAvatarId()): Long? = selfId?.let { fullIdToLocalId[it] }

    internal fun isSelfAvatarOrDescendant(
        obj: SimObject?,
        selfId: java.util.UUID?,
        selfLocalId: Long?,
    ): Boolean {
        if (obj == null || selfId == null) return false
        if (obj.fullId == selfId) return true
        if (selfLocalId == null) return false
        if (obj.localId == selfLocalId || obj.parentId == selfLocalId) return true
        var parentId = obj.parentId
        var depth = 0
        while (parentId != 0L && depth++ < 8) {
            if (parentId == selfLocalId) return true
            parentId = objects[parentId]?.parentId ?: return false
        }
        return false
    }

    val size: Int get() = objects.size
    fun get(localId: Long): SimObject? = objects[localId]

    /**
     * Allocation-free lookup using a pre-boxed [Long] key from a `List<Long>` / `Set<Long>`,
     * avoiding `Long.valueOf` boxing on hot render-loop lookups for `localId`s outside the JVM
     * `-128..127` integer cache.
     */
    @Suppress("UNCHECKED_CAST")
    fun getByBoxedKey(boxedLocalId: Any): SimObject? = (objects as Map<Any, SimObject>)[boxedLocalId]

    fun snapshot(): List<SimObject> = objects.values.toList()

    /** Iterate live scene objects without allocating a snapshot list copy. */
    fun forEachObject(action: (SimObject) -> Unit) {
        for (obj in objects.values) action(obj)
    }

    /**
     * Iterate live scene objects without allocating a snapshot list copy, stopping early as soon
     * as [predicate] returns `false`.
     */
    fun forEachObjectWhile(predicate: (SimObject) -> Boolean) {
        for (obj in objects.values) {
            if (!predicate(obj)) return
        }
    }

    /** Objects that currently have a sound, without copying the whole scene ($O(\text{sounds})$). */
    fun withSound(): List<SimObject> {
        if (soundIds.isEmpty()) return emptyList()
        val out = ArrayList<SimObject>(soundIds.size)
        for (id in soundIds) {
            val obj = objects[id] ?: continue
            if (obj.sound != null) out += obj
        }
        return out
    }

    /** The object with this full id (e.g. our own avatar), in O(1) without scanning the whole scene. */
    fun findByFullId(id: java.util.UUID): SimObject? {
        val localId = fullIdToLocalId[id] ?: return null
        return objects[localId]?.takeIf { it.fullId == id }
    }

    /**
     * The attached object carrying this inventory [itemId] (`NameValue` `AttachItemID`).
     * When [ownerLocalId] is provided, the lookup is O(1) and scoped to that avatar so
     * attachments worn by other avatars with the same inventory UUID never collide.
     */
    fun findByAttachItemId(
        itemId: java.util.UUID,
        ownerLocalId: Long? = null,
    ): SimObject? {
        if (ownerLocalId != null) {
            val localId = attachItemToLocalId[AttachItemKey(ownerLocalId, itemId)] ?: return null
            return objects[localId]?.takeIf { it.attachItemId == itemId && it.parentId == ownerLocalId }
        }
        for ((key, localId) in attachItemToLocalId) {
            if (key.attachItemId != itemId) continue
            val obj = objects[localId]
            if (obj != null && obj.attachItemId == itemId && obj.parentId == key.parentLocalId) {
                return obj
            }
        }
        return null
    }

    /** Live avatars in the current region ($O(\text{avatars})$). */
    fun avatars(): List<SimObject> = collectBucket(avatarIds)

    /** True when the current region has at least one punctual light emitter. */
    val hasLights: Boolean get() = lightIds.isNotEmpty()

    /** Live punctual light emitters in the current region ($O(\text{lights})$). */
    fun lightObjects(): List<SimObject> = collectBucket(lightIds)

    /** Iterates live punctual light emitters without allocating a snapshot list. */
    inline fun forEachLightObject(action: (SimObject) -> Unit) {
        for (id in lightIds) {
            val obj = get(id) ?: continue
            if (obj.light != null) action(obj)
        }
    }

    /** True when the current region has at least one decoded reflection probe. */
    val hasReflectionProbes: Boolean get() = reflectionProbeIds.isNotEmpty()

    /** Live reflection probe volumes in the current region ($O(\text{probes})$). */
    fun reflectionProbeObjects(): List<SimObject> = collectBucket(reflectionProbeIds)

    /** Optional test-only callback invoked at the start of each [forEachReflectionProbe] scan. */
    @PublishedApi
    internal var onReflectionProbeScan: (() -> Unit)? = null

    /** Iterates live reflection probe objects without allocating a snapshot list. */
    inline fun forEachReflectionProbe(action: (SimObject) -> Unit) {
        onReflectionProbeScan?.invoke()
        for (id in reflectionProbeIds) {
            val obj = get(id) ?: continue
            if (obj.reflectionProbe != null) action(obj)
        }
    }

    /** Live particle emitters in the current region ($O(\text{emitters})$). */
    fun particleObjects(): List<SimObject> = collectBucket(particleIds)

    /** Live rezzed and non-HUD attached Animesh linkset roots ($O(\text{animesh})$). */
    fun animeshObjects(): List<SimObject> = collectBucket(animeshIds)

    /** True when [localId] is an active rezzed or non-HUD attached Animesh linkset root containing at least one mesh prim. */
    fun isIndexedAnimeshRoot(localId: Long): Boolean = animeshIds.contains(localId)

    /** Live non-avatar objects with visible hover text ($O(\text{hoverText})$). */
    fun hoverTextObjects(): List<SimObject> = collectBucket(hoverTextIds)

    /** Direct HUD attachment roots worn by [ownerLocalId] ($O(\text{worn HUDs})$). */
    fun wornHudCandidates(ownerLocalId: Long): List<SimObject> {
        val childIds = childrenByParent[ownerLocalId] ?: return emptyList()
        val out = ArrayList<SimObject>(4)
        for (cid in childIds) {
            val child = objects[cid] ?: continue
            if (AttachmentPoint.isHud(child.attachmentPoint)) out += child
        }
        return out
    }

    /** Direct non-HUD body attachment roots worn by [ownerLocalId]. */
    internal fun wornBodyAttachmentRoots(ownerLocalId: Long): List<SimObject> {
        val childIds = childrenByParent[ownerLocalId] ?: return emptyList()
        val out = ArrayList<SimObject>(8)
        for (cid in childIds) {
            val child = objects[cid] ?: continue
            if (child.attachmentPoint != 0 && !AttachmentPoint.isHud(child.attachmentPoint)) out += child
        }
        return out
    }

    /**
     * Returns worn HUD attachment roots whose root or linked child prims currently appear in
     * [AvatarAppearanceState.animationSources] for [avatarFullId]. Non-HUD body attachments and
     * in-world furniture objects are excluded so furniture sit poses are never flagged as HUD AO
     * conflicts.
     */
    fun activeHudAnimationSources(avatarFullId: java.util.UUID?): List<SimObject> {
        if (avatarFullId == null) return emptyList()
        val sources = avatarAppearance(avatarFullId)?.animationSources
        if (sources.isNullOrEmpty()) return emptyList()
        val avatarObj = findByFullId(avatarFullId) ?: return emptyList()
        val hudRoots = wornHudCandidates(avatarObj.localId)
        if (hudRoots.isEmpty()) return emptyList()
        val hudRootsByFullId = HashMap<java.util.UUID, SimObject>(hudRoots.size * 2)
        for (root in hudRoots) {
            root.fullId?.let { hudRootsByFullId[it] = root }
        }
        val matched = LinkedHashMap<Long, SimObject>()
        for (sourceId in sources) {
            val direct = hudRootsByFullId[sourceId]
            if (direct != null) {
                matched[direct.localId] = direct
                continue
            }
            val obj = findByFullId(sourceId) ?: continue
            val root = attachmentRoot(obj) ?: continue
            if (root.parentId == avatarObj.localId && AttachmentPoint.isHud(root.attachmentPoint)) {
                matched[root.localId] = root
            }
        }
        return matched.values.toList()
    }

    /**
     * Classifies active external Animation Overrider sources for [avatarFullId] by inspecting
     * active non-built-in, non-locally-started animations in [AvatarAppearanceState.animations]
     * for decoded [CORE_POSTURE_JOINTS] tracks, and then classifying the conflict kind from the
     * independent [AvatarAppearanceState.animationSources] list (`HUD`, `BODY_ATTACHMENT`, or
     * `SERVER_OVERRIDE` for self-only/empty sources).
     */
    fun activeExternalAoSources(
        avatarFullId: java.util.UUID?,
        peekAnimation: (java.util.UUID) -> KeyframeAnim? = { null },
        locallyStartedAnimations: Set<java.util.UUID> = emptySet(),
    ): ExternalAoDetectionResult = detectExternalAoSources(
        avatarFullId = avatarFullId,
        peekAnimation = peekAnimation,
        locallyStartedAnimations = locallyStartedAnimations,
    )

    fun activeExternalAoSources(
        avatarFullId: java.util.UUID?,
        peekAnimation: (java.util.UUID) -> KeyframeAnim?,
        locallyStartedAnimations: Set<java.util.UUID>,
        activeWorldSourceIds: Set<java.util.UUID>,
    ): ExternalAoDetectionResult = detectExternalAoSources(
        avatarFullId = avatarFullId,
        peekAnimation = peekAnimation,
        locallyStartedAnimations = locallyStartedAnimations,
        activeWorldSourceIds = activeWorldSourceIds,
    )

    /**
     * An in-world (non-attachment, non-self) animation source currently driving an avatar via
     * [AvatarAppearanceState.animationSources]. [simObject] is null when the simulator reported
     * [sourceId] before the corresponding object update arrived in [SceneStore].
     */
    data class WorldAnimationSource(
        val sourceId: java.util.UUID,
        val simObject: SimObject? = null,
    )

    /**
     * Returns non-attachment, in-world animation sources currently present in
     * [AvatarAppearanceState.animationSources] for [avatarFullId]. Excludes `NULL_UUID`,
     * [avatarFullId] itself, worn HUD attachments, and worn body attachments (including linked
     * child prims of attachments) so worn Bento or HUD animations do not suppress unscripted sits.
     * Any non-null UUID not yet cached in [SceneStore] and distinct from [avatarFullId] is
     * included with a null [WorldAnimationSource.simObject] so scripted poseballs are not
     * overridden before object details arrive.
     */
    fun activeWorldAnimationSources(avatarFullId: java.util.UUID?): List<WorldAnimationSource> {
        if (avatarFullId == null) return emptyList()
        val sources = avatarAppearance(avatarFullId)?.animationSources
        if (sources.isNullOrEmpty()) return emptyList()
        val matched = LinkedHashMap<java.util.UUID, WorldAnimationSource>()
        for (sourceId in sources) {
            if (sourceId == app.linkpoint.core.net.Messages.NULL_UUID) continue
            if (sourceId == avatarFullId) continue
            if (matched.containsKey(sourceId)) continue
            val obj = findByFullId(sourceId)
            if (obj == null) {
                matched[sourceId] = WorldAnimationSource(sourceId = sourceId, simObject = null)
                continue
            }
            if (obj.isAvatar) continue
            if (obj.attachmentPoint != 0 || attachmentRoot(obj) != null) continue
            matched[sourceId] = WorldAnimationSource(sourceId = sourceId, simObject = obj)
        }
        return matched.values.toList()
    }

    /**
     * Returns `true` when [avatarFullId] is currently animated by at least one foreign in-world
     * source (neither the avatar itself, `NULL_UUID`, nor any worn HUD or body attachment).
     */
    fun hasForeignSeatAnimationSource(avatarFullId: java.util.UUID?): Boolean = activeWorldAnimationSources(avatarFullId).isNotEmpty()

    /** Non-HUD body attachments (roots and linked child prims) worn by [avatarLocalId] ($O(\text{attachments})$). */
    fun bodyAttachmentsOf(avatarLocalId: Long): List<SimObject> {
        val roots = childrenByParent[avatarLocalId] ?: return emptyList()
        val out = ArrayList<SimObject>(16)
        for (rid in roots) {
            val root = objects[rid] ?: continue
            if (root.attachmentPoint == 0 || AttachmentPoint.isHud(root.attachmentPoint)) continue
            collectLinksetSubtree(root, out)
        }
        return out
    }

    /**
     * Collect ray-picking candidates along [ray] over `[minDistance, maxDistance]`:
     * octree-indexed world objects whose bounding spheres intersect the ray, plus non-ignored
     * avatars and their non-HUD body attachments.
     */
    fun queryPickCandidates(
        ray: Ray3,
        minDistance: Float,
        maxDistance: Float,
        ignoreLocalId: Long? = null,
        includeExtraCandidate: ((SimObject) -> Boolean)? = null,
    ): List<SimObject> {
        val hitIds = ArrayList<Long>(64)
        worldSpatialIndex.queryRay(
            originX = ray.origin.x,
            originY = ray.origin.y,
            originZ = ray.origin.z,
            dirX = ray.dir.x,
            dirY = ray.dir.y,
            dirZ = ray.dir.z,
            minDist = minDistance,
            maxDist = maxDistance,
            outIds = hitIds,
        )
        val out = ArrayList<SimObject>(hitIds.size + avatarIds.size * 2)
        val seenIds = if (animeshIds.isNotEmpty() || includeExtraCandidate != null) {
            HashSet<Long>(hitIds.size + animeshIds.size * 2)
        } else {
            null
        }
        for (i in 0 until hitIds.size) {
            val id = hitIds[i]
            if (id == ignoreLocalId) continue
            objects[id]?.let {
                val _ = seenIds?.add(id)
                out += it
            }
        }
        if (animeshIds.isNotEmpty() && seenIds != null) {
            for (animeshRootId in animeshIds) {
                val root = objects[animeshRootId] ?: continue
                if (attachmentRoot(root) != null) continue
                if (root.localId != ignoreLocalId && seenIds.add(root.localId)) {
                    out += root
                }
                val directChildren = childrenByParent[root.localId] ?: continue
                for (cid in directChildren) {
                    if (cid == ignoreLocalId) continue
                    val child = objects[cid] ?: continue
                    if (child.sculpt?.kind == SculptKind.MESH && seenIds.add(cid)) {
                        out += child
                    }
                    val grandChildren = childrenByParent[cid]
                    if (grandChildren != null && grandChildren.isNotEmpty()) {
                        var frontier = ArrayList<Long>(grandChildren)
                        var depth = 1
                        while (frontier.isNotEmpty() && depth++ < 8) {
                            var next: ArrayList<Long>? = null
                            for (j in 0 until frontier.size) {
                                val gcid = frontier[j]
                                if (gcid != ignoreLocalId) {
                                    val gchild = objects[gcid]
                                    if (gchild != null && gchild.sculpt?.kind == SculptKind.MESH && seenIds.add(gcid)) {
                                        out += gchild
                                    }
                                }
                                childrenByParent[gcid]?.let { kids ->
                                    if (kids.isNotEmpty()) {
                                        val dst = next ?: ArrayList<Long>().also { next = it }
                                        dst.addAll(kids)
                                    }
                                }
                            }
                            frontier = next ?: break
                        }
                    }
                }
            }
        }
        if (includeExtraCandidate != null && seenIds != null) {
            for (obj in objects.values) {
                if (obj.isAvatar || obj.localId == ignoreLocalId) continue
                if (obj.localId in seenIds) continue
                if (includeExtraCandidate(obj) && seenIds.add(obj.localId)) {
                    out += obj
                }
            }
        }
        for (avatar in avatars()) {
            if (avatar.localId == ignoreLocalId) continue
            out += avatar
            out.addAll(bodyAttachmentsOf(avatar.localId))
        }
        return out
    }

    /** Query non-avatar, non-attachment world objects inside frustum and [maxDistanceMeters] via [SpatialOctree]. */
    fun queryVisibleWorldObjects(
        camX: Float,
        camY: Float,
        camZ: Float,
        maxDistanceMeters: Float,
        culler: FrustumCuller?,
        outObjects: MutableList<SimObject>,
        excludeCuller: FrustumCuller? = null,
        onCulled: (Int) -> Unit = {},
    ) {
        val visibleIds = ArrayList<Long>(512)
        worldSpatialIndex.query(
            camX = camX,
            camY = camY,
            camZ = camZ,
            maxDistanceMeters = maxDistanceMeters,
            culler = culler,
            outIds = visibleIds,
            onCulled = onCulled,
            excludeCuller = excludeCuller,
        )
        for (i in 0 until visibleIds.size) {
            objects[visibleIds[i]]?.let { outObjects += it }
        }
    }

    fun spatialIndexSize(): Int = worldSpatialIndex.size

    /** Drain objects whose `mediaVersion` changed since the last drain. */
    fun drainDirtyMediaObjects(): List<SimObject> = drainDirtyObjects(dirtyMediaLocalIds)

    /** Re-queue an object for media evaluation (e.g. when a per-sync fetch cap is reached). */
    fun requeueDirtyMedia(localId: Long) {
        if (objects.containsKey(localId)) dirtyMediaLocalIds.add(localId)
    }

    /** Mark all currently loaded objects with a `mediaVersion` as dirty (e.g. when `ObjectMedia` cap arrives). */
    fun markAllMediaDirty() {
        for (obj in objects.values) {
            if (obj.mediaVersion != null) dirtyMediaLocalIds.add(obj.localId)
        }
    }

    /** Drain objects whose water-prim marker state (`text`, `parentId`, `attachmentPoint`) changed. */
    fun drainDirtyWaterObjects(): List<SimObject> = drainDirtyObjects(dirtyWaterLocalIds)

    /** Re-queue an object for water-prim marker evaluation (e.g. when a per-sync fetch cap is reached). */
    fun requeueDirtyWater(localId: Long) {
        if (objects.containsKey(localId)) dirtyWaterLocalIds.add(localId)
    }

    /**
     * Full UUIDs removed via `KillObject` (or replaced by a different fullId), partitioned by
     * whether each object was an attached object or descendant of an attached root at removal time.
     */
    data class KilledObjectsBatch(
        val allFullIds: Set<java.util.UUID>,
        val attachedFullIds: Set<java.util.UUID>,
        val nonAttachedFullIds: Set<java.util.UUID>,
    ) {
        val isEmpty: Boolean get() = allFullIds.isEmpty()

        companion object {
            val EMPTY = KilledObjectsBatch(emptySet(), emptySet(), emptySet())
        }
    }

    /** Drain full UUIDs removed via `KillObject` (or replaced by a different fullId), classified by attachment state. */
    fun drainKilledObjects(): KilledObjectsBatch {
        if (killedFullIds.isEmpty()) return KilledObjectsBatch.EMPTY
        val all = HashSet<java.util.UUID>()
        val attached = HashSet<java.util.UUID>()
        val nonAttached = HashSet<java.util.UUID>()
        val it = killedFullIds.entries.iterator()
        while (it.hasNext()) {
            val entry = it.next()
            val fullId = entry.key
            val isAttached = entry.value
            it.remove()
            all.add(fullId)
            if (isAttached) {
                attached.add(fullId)
            } else {
                nonAttached.add(fullId)
            }
        }
        if (all.isEmpty()) return KilledObjectsBatch.EMPTY
        return KilledObjectsBatch(
            allFullIds = all,
            attachedFullIds = attached,
            nonAttachedFullIds = nonAttached,
        )
    }

    /** Drain full UUIDs removed via `KillObject` (or replaced by a different fullId) since the last drain. */
    fun drainKilledFullIds(): Set<java.util.UUID> = drainKilledObjects().allFullIds

    /**
     * Drain simulator-driven attachment lifecycle events (attached roots gaining/updating `attachItemId`
     * and killed attachments carrying `attachItemId` and `fullId`) belonging to [ownerLocalId].
     *
     * When [ownerLocalId] is null (own avatar not yet received), events remain buffered (bounded)
     * until the own avatar arrives; once [ownerLocalId] is known, events for other avatars are discarded.
     */
    fun drainAttachmentLifecycleEvents(ownerLocalId: Long?): List<AttachmentLifecycleEvent> {
        if (ownerLocalId == null || attachmentLifecycleEvents.isEmpty()) return emptyList()
        val out = ArrayList<AttachmentLifecycleEvent>()
        while (true) {
            val ev = attachmentLifecycleEvents.poll() ?: break
            if (ev.parentId == ownerLocalId) {
                out += ev
            }
        }
        return out
    }

    /** Drain bounded moved `localId`s for [consumer] since the last drain. */
    fun drainMotionDirty(consumer: MotionConsumer): MotionDirtyBatch = motionQueues[consumer.ordinal].drain()

    /** Discard any queued moved `localId`s for [consumer] (e.g. after a full structural sync). */
    fun clearMotionDirty(consumer: MotionConsumer) {
        motionQueues[consumer.ordinal].clear()
    }

    private fun drainDirtyObjects(ids: MutableSet<Long>): List<SimObject> {
        if (ids.isEmpty()) return emptyList()
        val out = ArrayList<SimObject>()
        val it = ids.iterator()
        while (it.hasNext()) {
            val id = it.next()
            it.remove()
            objects[id]?.let { out += it }
        }
        return out
    }

    /** Update an object's [SimObject.ownerId] once learned via `ObjectPropertiesFamily`. */
    fun applyObjectOwner(fullId: java.util.UUID, ownerId: java.util.UUID) {
        val existing = findByFullId(fullId) ?: return
        if (existing.ownerId == ownerId) return
        objects.computeIfPresent(existing.localId) { _, obj -> obj.copy(ownerId = ownerId) }
        bumpStructuralVersion()
        version++
    }

    /** Apply an optimistic local edit (shape, texture entry, flags, transform) to [localId] and bump [version]. */
    fun updateObjectLocal(localId: Long, transform: (SimObject) -> SimObject) {
        var prev: SimObject? = null
        val next = objects.computeIfPresent(localId) { _, obj ->
            prev = obj
            transform(obj)
        }
        if (next != null) {
            val selfId = currentSelfAvatarId()
            val prevSelfLocalId = currentSelfLocalId(selfId)
            val affectsSelfBefore = isSelfAvatarOrDescendant(prev, selfId, prevSelfLocalId)
            onObjectReplaced(prev, next)
            val affectsSelfAfter = isSelfAvatarOrDescendant(next, selfId, currentSelfLocalId(selfId))
            recordMediaAndWaterDirty(prev, next)
            if (isLightRelevantReplacement(prev, next)) lightVersion++
            bumpStructuralVersion()
            if (affectsSelfBefore || affectsSelfAfter) bumpSelfAttachmentRevision()
            version++
        }
    }

    /**
     * Remove [localId] and any descendants directly from the local scene (used by offline build
     * studio and local scene editing) and bump [version] / [structuralVersion].
     */
    fun removeObjectLocal(localId: Long): Boolean {
        val existing = objects[localId] ?: return false
        val selfId = currentSelfAvatarId()
        val affectsSelf = isSelfAvatarOrDescendant(existing, selfId, currentSelfLocalId(selfId))
        val rootWorldTransform = worldTransform(existing)
        val wasAttached = isAttached(existing)
        val removed = objects.remove(localId) ?: return false
        val _ = motionStates.remove(localId)
        val _ = activeMovingIds.remove(localId)
        val _ = overrides.remove(localId)
        val _ = localLegacyMaterials.remove(localId)
        val cleanup = removeObjectAndDescendantsHelper(
            removed = removed,
            rootWorldTransform = rootWorldTransform,
            nowNanos = clockNanos(),
            wasAttached = wasAttached,
        )
        if (cleanup.appearanceChanged) _appearanceRevision.update { it + 1L }
        if (cleanup.lightChanged) lightVersion++
        bumpMediaRevision()
        bumpStructuralVersion()
        if (affectsSelf) bumpSelfAttachmentRevision()
        version++
        return true
    }

    fun clear() {
        val hadSelf = currentSelfLocalId() != null
        objects.clear()
        fullIdToLocalId.clear()
        attachItemToLocalId.clear()
        avatarIds.clear()
        lightIds.clear()
        reflectionProbeIds.clear()
        particleIds.clear()
        animeshIds.clear()
        soundIds.clear()
        hoverTextIds.clear()
        childrenByParent.clear()
        worldSpatialIndex.clear()
        dirtyMediaLocalIds.clear()
        dirtyWaterLocalIds.clear()
        killedFullIds.clear()
        attachmentLifecycleEvents.clear()
        motionStates.clear()
        activeMovingIds.clear()
        for (q in motionQueues) q.clear()
        objectUpdateBlips.clear()
        overrides.clear()
        localLegacyMaterials.clear()
        pendingMedia.clear()
        avatarStates.clear()
        serverAvatarAnimations.clear()
        avatarAnimationCorrelations.clear()
        localPreviewAnimations.clear()
        recentAvatarAnimations.clear()
        objectAnimations.clear()
        advanceAnimationEpoch()
        _appearanceRevision.update { it + 1L }
        bumpMediaRevision()
        lightVersion++
        bumpStructuralVersion()
        if (hadSelf) bumpSelfAttachmentRevision()
        version++
    }

    internal fun resolveTextureAnimStartNanos(
        prev: SimObject?,
        incoming: SimObject,
        nowNanos: Long,
    ): Long {
        val anim = incoming.textureAnim
        if (anim == null || !anim.isEnabled) return 0L
        if (incoming.textureAnimStartNanos != 0L) return incoming.textureAnimStartNanos
        if (prev != null && prev.textureAnim == anim && prev.textureAnimStartNanos != 0L) {
            return prev.textureAnimStartNanos
        }
        return nowNanos
    }

    /** Insert or replace [obj] directly (used by offline dressing room hydration and tests). */
    fun putObject(obj: SimObject) {
        val now = clockNanos()
        val existing = objects[obj.localId]
        val motionTs = if (obj.motionTimestampNanos == 0L) now else obj.motionTimestampNanos
        val animStartTs = resolveTextureAnimStartNanos(existing, obj, now)
        val stamped = if (motionTs != obj.motionTimestampNanos || animStartTs != obj.textureAnimStartNanos) {
            obj.copy(motionTimestampNanos = motionTs, textureAnimStartNanos = animStartTs)
        } else {
            obj
        }
        val selfId = currentSelfAvatarId()
        val prevSelfLocalId = currentSelfLocalId(selfId)
        val prev = objects.put(stamped.localId, stamped)
        val affectsSelfBefore = isSelfAvatarOrDescendant(prev, selfId, prevSelfLocalId)
        recordMotionStateHelper(prev, stamped, stamped.motionTimestampNanos)
        onObjectReplaced(prev, stamped)
        val affectsSelfAfter = isSelfAvatarOrDescendant(stamped, selfId, currentSelfLocalId(selfId))
        recordMediaAndWaterDirty(prev, stamped)
        if (isLightRelevantReplacement(prev, stamped)) lightVersion++
        bumpStructuralVersion()
        if (affectsSelfBefore || affectsSelfAfter) bumpSelfAttachmentRevision()
        version++
    }

    /** Test helper: insert or replace [obj] directly and update spatial/type indices. */
    fun putForTest(obj: SimObject) = putObject(obj)

    /**
     * Copy all non-self, non-HUD world objects and remote avatars from this store into [target]
     * (used when demoting a departed root region into a neighbor slot on region crossing).
     */
    fun copyNonSelfWorldObjectsTo(target: SceneStore, excludeSelfId: java.util.UUID?) {
        if (this === target) return
        val selfLocal = excludeSelfId?.let { fullIdToLocalId[it] }
        target.clear()
        for (obj in objects.values) {
            if (excludeSelfId != null && isSelfAvatarOrDescendant(obj, excludeSelfId, selfLocal)) continue
            if (AttachmentPoint.isHud(obj.attachmentPoint)) continue
            target.putObject(obj)
        }
    }

    /**
     * Replace this store's objects with the pre-loaded non-self world objects from [source]
     * (used when promoting a pre-populated neighbor region into the active root slot on region
     * crossing). The destination simulator assigns fresh localIds for the self avatar and
     * attachments upon CompleteAgentMovement, so old-region self objects are not carried over.
     */
    fun replaceWorldObjectsFrom(source: SceneStore) {
        if (this === source) return
        val selfId = currentSelfAvatarId()
        val incoming = source.snapshot()
        clear()
        for (obj in incoming) {
            if (selfId != null && obj.fullId == selfId) continue
            putObject(obj)
        }
    }

    /**
     * Per-avatar appearance and animation state, keyed by avatar full UUID.
     * Kept separate from [objects] because `AvatarAppearance` / `AvatarAnimation`
     * can arrive before or after the avatar's `ObjectUpdate`.
     */
    internal val avatarStates = ConcurrentHashMap<java.util.UUID, AvatarAppearanceState>()

    // Never reuse a generation after an avatar leaves/re-enters the scene or the map is cleared.
    internal val authoritativeBakeSequence = AtomicLong()
    internal val _appearanceRevision = MutableStateFlow(0L)

    /**
     * Monotonic revision counter incremented non-blockingly whenever any avatar's appearance,
     * hover height, or animation state changes in [avatarStates].
     */
    val appearanceRevision: StateFlow<Long> = _appearanceRevision.asStateFlow()

    /** Alias of [appearanceRevision] for callers observing avatar appearance/hover updates. */
    val avatarAppearanceVersion: StateFlow<Long> = appearanceRevision

    /** Observe the latest [AvatarAppearanceState] for [avatarId], emitting on arrival, rebake, or removal. */
    fun observeAvatarAppearance(avatarId: java.util.UUID): Flow<AvatarAppearanceState?> = appearanceRevision.map { avatarStates[avatarId] }.distinctUntilChanged()

    /** The latest appearance and animation state for [avatarId], or null when none has arrived. */
    fun avatarAppearance(avatarId: java.util.UUID?): AvatarAppearanceState? = if (avatarId == null) null else avatarStates[avatarId]

    /**
     * Bump [appearanceRevision], [structuralVersion], and [version] without mutating
     * server-authoritative [avatarStates] (used for client-only local BoM channel preview
     * bind/unbind/hot-reload so both GLES and Filament refresh on the next frame).
     */
    fun notifyAppearanceRevision() {
        _appearanceRevision.update { it + 1L }
        bumpStructuralVersion()
        version++
    }

    /**
     * Apply one `AvatarAppearance` (Low 158) update and bump [version].
     * When [enforceMonotonicCofVersion] is true (used for the local avatar), out-of-order packets
     * with a strictly lower [cofVersion] than the already-applied state are dropped without
     * rolling back rendered textures or bumping [version]. Returns true when applied.
     */
    fun applyAvatarAppearance(
        avatarId: java.util.UUID,
        textureEntryBytes: ByteArray,
        visualParams: ByteArray,
        appearanceVersion: Int,
        cofVersion: Int,
        hoverHeight: Vec3? = null,
        authoritative: Boolean = true,
        enforceMonotonicCofVersion: Boolean = false,
        attachments: List<Pair<java.util.UUID, Int>>? = null,
        persistedVisualParams: ByteArray? = null,
    ): Boolean = applyAvatarAppearanceHelper(
        avatarId = avatarId,
        textureEntryBytes = textureEntryBytes,
        visualParams = visualParams,
        appearanceVersion = appearanceVersion,
        cofVersion = cofVersion,
        hoverHeight = hoverHeight,
        authoritative = authoritative,
        enforceMonotonicCofVersion = enforceMonotonicCofVersion,
        attachments = attachments,
        persistedVisualParams = persistedVisualParams,
    )

    /**
     * Commit a newly persisted visual-parameter baseline for [avatarId] after a wearable save or
     * copy without marking textures or server appearance as authoritative, while preserving any
     * separate [previewVisualParams] for remaining unsaved dirty slots in the local 3D preview.
     */
    fun commitPersistedVisualParams(
        avatarId: java.util.UUID,
        persistedVisualParams: ByteArray,
        previewVisualParams: ByteArray = persistedVisualParams,
        expectedAppearanceVersion: Int = Int.MIN_VALUE,
        expectedCofVersion: Int = Int.MIN_VALUE,
        expectedAuthoritativeBakeGeneration: Long? = null,
    ): Boolean = commitPersistedVisualParamsHelper(
        avatarId = avatarId,
        persistedVisualParams = persistedVisualParams,
        previewVisualParams = previewVisualParams,
        expectedAppearanceVersion = expectedAppearanceVersion,
        expectedCofVersion = expectedCofVersion,
        expectedAuthoritativeBakeGeneration = expectedAuthoritativeBakeGeneration,
    )

    /** Serialize a non-suspending publication with authoritative updates for this avatar only. */
    internal fun withAuthoritativeBakeGeneration(avatarId: java.util.UUID, generation: Long, publish: () -> Unit): Boolean = withAuthoritativeBakeGenerationHelper(avatarId, generation, publish)

    /**
     * Atomically verify [generation], run [publish] to transmit `AgentSetAppearance` and obtain
     * the already-built baked [TextureEntry] and its serialized bytes, and update local avatar
     * textures without re-parsing the `TextureEntry` or overwriting visual-parameter metadata.
     */
    internal fun publishLegacyBakedTextureEntry(
        avatarId: java.util.UUID,
        generation: Long,
        publish: () -> LegacyBakedTexturePublication?,
    ): Boolean = publishLegacyBakedTextureEntryHelper(avatarId, generation, publish)

    /**
     * Atomically verify [generation], run [publish] to transmit `AgentSetAppearance` and obtain
     * the baked `TextureEntry` bytes, and update local avatar textures without overwriting
     * visual-parameter or authoritative metadata.
     */
    internal fun publishLegacyBakedTextures(avatarId: java.util.UUID, generation: Long, publish: () -> ByteArray): Boolean = publishLegacyBakedTexturesHelper(avatarId, generation, publish)

    /**
     * Immediately apply a client-side hover-height Z offset (in meters, clamped to [-2.00, +2.00])
     * to [avatarId] and bump [version] so both Filament and OpenGL ES reflect the adjustment on
     * the very next frame (Aurora-Viewer quick hover-height flow).
     */
    fun setAvatarHoverHeight(avatarId: java.util.UUID, hoverZMeters: Float) = setAvatarHoverHeightHelper(avatarId, hoverZMeters)

    /**
     * Bounded recent animation history entry for an avatar, matching Firestorm's
     * `RecentAnimationList` (`animationexplorer.h` / `animationexplorer.cpp`).
     *
     * [sourceObjectId] is populated only when attribution to a single animating object is
     * unambiguous; when multiple objects animate simultaneously, [sourceObjectId] is `null` and
     * [candidateSourceObjectIds] preserves the active candidate object UUIDs from
     * `AnimationSourceList`.
     */
    data class RecentAnimationEntry(
        val animationId: java.util.UUID,
        val sequenceId: Int,
        val sourceObjectId: java.util.UUID?,
        val startedAtMs: Long,
        val active: Boolean,
        val candidateSourceObjectIds: List<java.util.UUID> = sourceObjectId?.let(::listOf).orEmpty(),
    )

    internal val serverAvatarAnimations = ConcurrentHashMap<java.util.UUID, ServerAvatarAnimState>()
    internal val avatarAnimationCorrelations = ConcurrentHashMap<java.util.UUID, AvatarAnimationCorrelationState>()
    internal val localPreviewAnimations = ConcurrentHashMap<java.util.UUID, LocalPreviewAnimState>()
    internal val recentAvatarAnimations = ConcurrentHashMap<java.util.UUID, List<RecentAnimationEntry>>()
    internal val localPreviewSeqCounter = AtomicInteger(LOCAL_PREVIEW_SEQ_BASE)

    /** Apply one `AvatarAnimation` (High 20) update and bump [version] when the active animations, sequences, or sources change. */
    fun applyAvatarAnimation(
        avatarId: java.util.UUID,
        animations: List<java.util.UUID>,
        animationSources: List<java.util.UUID> = emptyList(),
        animationSequences: List<Pair<java.util.UUID, Int>> = emptyList(),
        timestampMs: Long = System.currentTimeMillis(),
        recordHistory: Boolean = true,
    ) = applyAvatarAnimationHelper(
        avatarId = avatarId,
        animations = animations,
        animationSources = animationSources,
        animationSequences = animationSequences,
        timestampMs = timestampMs,
        recordHistory = recordHistory,
    )

    /**
     * Bounded recent animation history for [avatarId] (newest-first, up to [MAX_RECENT_ANIMATION_HISTORY] entries).
     */
    fun recentAvatarAnimations(avatarId: java.util.UUID): List<RecentAnimationEntry> = recentAvatarAnimations[avatarId].orEmpty()

    /**
     * Clear recent animation history for [avatarId], or for all avatars when [avatarId] is null.
     */
    fun clearRecentAvatarAnimations(avatarId: java.util.UUID? = null) = clearRecentAvatarAnimationsHelper(avatarId)

    /**
     * Prune inactive (stopped) animation history entries while retaining currently playing
     * (`active == true`) entries so the Animation Explorer Active tab stays intact after
     * aggressive memory trims.
     */
    fun trimRecentAvatarAnimations() = trimRecentAvatarAnimationsHelper()

    /**
     * Optimistically mark [animationId] as stopped in both active state and recent history for [avatarId]
     * so single-item Stop / Stop & Revoke immediately updates the Animation Explorer UI before the
     * simulator's follow-up `AvatarAnimation` packet arrives.
     */
    fun markAvatarAnimationStopped(avatarId: java.util.UUID, animationId: java.util.UUID) = markAvatarAnimationStoppedHelper(avatarId, animationId)

    /**
     * Overlay a local-only animation preview on [avatarId] without emitting any simulator packet.
     * The overlay stays active across incoming server `AvatarAnimation` packets until cleared via
     * [clearLocalPreviewAnimation] or [clear].
     */
    fun setLocalPreviewAnimation(
        avatarId: java.util.UUID,
        animId: java.util.UUID,
        paused: Boolean = false,
        scrubTimeSec: Float? = null,
        playbackRate: Float = 1.0f,
        loopOverride: Boolean? = null,
    ) = setLocalPreviewAnimationHelper(
        avatarId = avatarId,
        animId = animId,
        paused = paused,
        scrubTimeSec = scrubTimeSec,
        playbackRate = playbackRate,
        loopOverride = loopOverride,
    )

    /**
     * Update local-only playback transport controls (pause, scrub timestamp, playback speed, loop
     * override) for the active preview animation on [avatarId] without re-triggering its sequence ID
     * or emitting any simulator packet. Returns `true` when the state changed.
     */
    fun updateLocalPreviewAnimationTransport(
        avatarId: java.util.UUID,
        paused: Boolean,
        scrubTimeSec: Float?,
        playbackRate: Float = 1.0f,
        loopOverride: Boolean? = null,
    ): Boolean = updateLocalPreviewAnimationTransportHelper(
        avatarId = avatarId,
        paused = paused,
        scrubTimeSec = scrubTimeSec,
        playbackRate = playbackRate,
        loopOverride = loopOverride,
    )

    /** Clear any active local-only animation preview overlay for [avatarId], restoring server animations. */
    fun clearLocalPreviewAnimation(avatarId: java.util.UUID) = clearLocalPreviewAnimationHelper(avatarId)

    /** Active local-only preview animation UUID for [avatarId], or `null` if none is active. */
    fun localPreviewAnimation(avatarId: java.util.UUID): java.util.UUID? = localPreviewAnimations[avatarId]?.animId

    /** Active local-only preview animation state including transport overrides for [avatarId], or `null`. */
    fun localPreviewAnimationState(avatarId: java.util.UUID): LocalPreviewAnimState? = localPreviewAnimations[avatarId]

    /** Per-object animation state received via `ObjectAnimation` (High 30), keyed by object full UUID. */
    data class ObjectAnimationState(
        val objectId: java.util.UUID,
        val animations: List<java.util.UUID> = emptyList(),
        val animationSequences: List<Pair<java.util.UUID, Int>> = emptyList(),
        val revision: Long = 0L,
    )

    internal val objectAnimations = ConcurrentHashMap<java.util.UUID, ObjectAnimationState>()

    /** The latest `ObjectAnimation` state for [objectId], or null when none has arrived. */
    fun objectAnimation(objectId: java.util.UUID?): ObjectAnimationState? = if (objectId == null) null else objectAnimations[objectId]

    /** Apply one `ObjectAnimation` (High 30) update and bump [version] when the active animations or sequences change. */
    fun applyObjectAnimation(
        objectId: java.util.UUID,
        animations: List<java.util.UUID>,
        animationSequences: List<Pair<java.util.UUID, Int>> = emptyList(),
    ) = applyObjectAnimationHelper(objectId, animations, animationSequences)

    /**
     * Per-face media (ObjectMedia cap response) for objects not yet known —
     * applied when the Full update arrives, like the material overrides.
     * Keyed by full id; the pending entry is applied only when its version
     * string matches the version the Full update carries, and dropped
     * otherwise (a newer fetch will come for a newer version).
     */
    internal val pendingMedia = ConcurrentHashMap<java.util.UUID, PendingMedia>()

    data class PendingMedia(val entries: List<MediaEntry?>, val version: String)

    /**
     * Apply one ObjectMedia cap response (design §6, Phase 5): the object's
     * per-face media texture ids are rebuilt from [entries] — faces with media
     * keep their viewer-local id, faces gaining media get a fresh one, faces
     * with no media get the null id — and the object's media version is set to
     * [version]. Bumps [version] so the renderer re-syncs the affected faces.
     * When the object is not yet known the response is cached in [pendingMedia]
     * and applied when its Full update arrives.
     */
    fun applyObjectMedia(fullId: java.util.UUID, entries: List<MediaEntry?>, version: String) {
        val obj = findByFullId(fullId)
        if (obj == null) {
            pendingMedia[fullId] = PendingMedia(entries, version)
            return
        }
        applyMediaTo(obj, entries, version)
    }

    internal fun applyMediaTo(obj: SimObject, entries: List<MediaEntry?>, versionString: String) {
        val updated = objects.computeIfPresent(obj.localId) { _, o ->
            o.copy(
                mediaTextureIds = ObjectMedia.mediaTextureIdsFor(entries, o.mediaTextureIds),
                mediaEntries = entries,
                mediaVersion = versionString,
            )
        }
        bumpMediaRevision()
        bumpStructuralVersion()
        val selfId = currentSelfAvatarId()
        if (isSelfAvatarOrDescendant(updated ?: obj, selfId, currentSelfLocalId(selfId))) {
            bumpSelfAttachmentRevision()
        }
        version++
    }

    /**
     * Per-face PBR material overrides, keyed by object local id (design §6, step 3a).
     * Cached even when the object itself is not yet known — the official viewer's
     * LLGLTFOverrideCacheEntry behaviour (applyOverrideMessage caches the entry
     * before the object is found).
     */
    internal val overrides = ConcurrentHashMap<Long, Map<Int, MaterialOverride>>()
    private val localLegacyMaterials = ConcurrentHashMap<Long, Map<Int, LegacyMaterial>>()

    /** The per-face overrides for one object, or null when none have arrived. */
    fun overridesFor(localId: Long): Map<Int, MaterialOverride>? = overrides[localId]

    /** Per-face local legacy Blinn-Phong materials set in offline sandbox sessions, or null if none. */
    fun localLegacyMaterialsFor(localId: Long): Map<Int, LegacyMaterial>? = localLegacyMaterials[localId]

    /**
     * Locally set or clear a single face's [LegacyMaterial] (used by offline Build Studio sessions)
     * without sending simulator traffic. Bumps [version] and [structuralVersion] so renderers re-sync.
     */
    fun setLocalLegacyMaterial(localId: Long, faceIndex: Int, material: LegacyMaterial?) {
        val existing = localLegacyMaterials[localId]
        val next = HashMap<Int, LegacyMaterial>(existing?.size ?: 1)
        if (existing != null) next.putAll(existing)
        if (material == null) {
            val _ = next.remove(faceIndex)
        } else {
            next[faceIndex] = material
        }
        if (next.isEmpty()) {
            val _ = localLegacyMaterials.remove(localId)
        } else {
            localLegacyMaterials[localId] = next
        }
        bumpStructuralVersion()
        version++
    }

    /**
     * Apply one 0x4175 override payload (LLGLTFMaterialList::applyOverrideMessage):
     * the object's face map is replaced wholesale — faces listed get their override,
     * faces not listed have any existing override nulled. Bumps [version] so the
     * renderer re-syncs and rebuilds the affected instances.
     */
    fun applyOverride(payload: OverridePayload) {
        val localId = payload.localId.toLong()
        overrides[localId] = payload.faces.toMap()
        if (captureObjectUpdateBlips) {
            objects[localId]?.let { obj ->
                recordObjectUpdateBlipForObject(obj, ObjectUpdateBlipKind.MATERIAL_OVERRIDE)
            }
        }
        bumpStructuralVersion()
        val selfId = currentSelfAvatarId()
        if (isSelfAvatarOrDescendant(objects[localId], selfId, currentSelfLocalId(selfId))) {
            bumpSelfAttachmentRevision()
        }
        version++
    }

    /**
     * Locally set or clear a single face's [MaterialOverride] for client-only local PBR preview
     * or restoration without sending simulator traffic. Bumps [version] so renderers re-sync.
     */
    fun setLocalFaceOverride(localId: Long, faceIndex: Int, override: MaterialOverride?) {
        val existing = overrides[localId]
        val next = HashMap<Int, MaterialOverride>(existing?.size ?: 1)
        if (existing != null) next.putAll(existing)
        if (override == null) {
            val _ = next.remove(faceIndex)
        } else {
            next[faceIndex] = override
        }
        if (next.isEmpty()) {
            val _ = overrides.remove(localId)
        } else {
            overrides[localId] = next
        }
        bumpStructuralVersion()
        val selfId = currentSelfAvatarId()
        if (isSelfAvatarOrDescendant(objects[localId], selfId, currentSelfLocalId(selfId))) {
            bumpSelfAttachmentRevision()
        }
        version++
    }

    /**
     * Apply a raw simulator message. Returns local ids the viewer should request in full.
     * When [maxObjects] is finite (used for bounded neighboring regions), new object insertions
     * and unknown-object fetch requests stop once the store reaches [maxObjects].
     */
    fun process(rx: Received, maxObjects: Int = Int.MAX_VALUE): List<Long> = processPacketHelper(rx, maxObjects)

    /**
     * Evict excess objects down to [maxObjects] (removing non-avatar prims first) and return
     * the number of objects removed. Used when tightening active neighbor budgets on tier downgrade.
     */
    fun trimToMaxObjects(maxObjects: Int): Int = trimToMaxObjectsHelper(maxObjects)

    /**
     * Region-space position and rotation of [o] at [nowNanos], using bounded dead-reckoning
     * (`p + v*dt + 0.5*a*dt^2`, angular velocity integration, clamped to [MAX_EXTRAPOLATION_SECONDS])
     * and exponential correction-error decay, composed up the linkset parent chain.
     * Returns null if a parent is unknown.
     */
    fun interpolatedWorldTransform(o: SimObject, nowNanos: Long = clockNanos()): Pair<Vec3, Quat>? = interpolatedWorldTransformHelper(o, nowNanos)

    /** Number of objects currently tracked in the active-mover set (moving or settling error). */
    fun activeMovingCount(): Int = activeMovingIds.size

    /**
     * Active moving object local IDs (plus their linkset descendants up to depth 8) that need
     * per-frame transform updates at [nowNanos]. Prunes settled zero-kinematic entries so static
     * objects stay out of the active set.
     */
    fun activeMovingLocalIds(nowNanos: Long = clockNanos()): LongArray = activeMovingLocalIdsHelper(nowNanos)

    /** Current timestamp from this store's monotonic clock (nanoseconds). */
    fun currentTimeNanos(): Long = clockNanos()

    /** True when [o] has non-zero local angular velocity eligible for client-side rotation. */
    fun hasActiveAngularVelocity(o: SimObject): Boolean = hasActiveAngularVelocityHelper(o)

    /**
     * True when [o] or any ancestor up to and including [root] has active local angular velocity.
     */
    fun hasActiveRelativeKinematics(o: SimObject, root: SimObject): Boolean = hasActiveRelativeKinematicsHelper(o, root)

    /**
     * True when [o] or any ancestor in its parent chain (up to 8 hops) has active local kinematics
     * (linear velocity/acceleration or angular velocity) or an unsettled motion-correction error.
     */
    fun hasActiveWorldKinematics(o: SimObject): Boolean = hasActiveWorldKinematicsHelper(o)

    /** Region-space position and rotation of an object, composing a linkset's parents. Null if a parent is unknown. */
    fun worldTransform(o: SimObject): Pair<Vec3, Quat>? = worldTransformHelper(o)

    /**
     * Computes the region-space position of [o], composing a linkset's parents without allocating
     * a [Pair], [Vec3], or [Quat], writing `(x, y, z)` into [out] starting at [offset].
     * Returns `true` when the parent chain resolves, or `false` if a parent is unknown or cyclic.
     */
    fun worldPosition(o: SimObject, out: FloatArray, offset: Int = 0): Boolean = worldPositionHelper(o, out, offset)

    /**
     * Computes the region-space position and rotation of [o], composing a linkset's parents without
     * allocating a [Pair], [Vec3], or [Quat], writing `(px, py, pz, rx, ry, rz, rw)` into [out]
     * starting at [offset]. Returns `true` when the parent chain resolves, or `false` if a parent
     * is unknown or cyclic.
     */
    fun worldTransformInto(o: SimObject, out: FloatArray, offset: Int = 0): Boolean = worldTransformIntoHelper(o, out, offset)

    /**
     * Resolves the non-avatar linkset root for [o]: for worn attachments returns the attachment
     * root (never the avatar), for world objects returns [root] when non-avatar, and returns
     * null for avatars themselves or when the parent chain is broken.
     */
    fun linksetRoot(o: SimObject): SimObject? = linksetRootHelper(o)

    /**
     * Deterministic linkset membership for [o]: resolves the non-avatar linkset root via
     * [linksetRoot] (`attachmentRoot(o) ?: root(o)`) and returns the root first followed by
     * all non-avatar descendants sorted by [SimObject.localId] ascending.
     */
    fun linksetMembers(o: SimObject): List<SimObject> = linksetMembersHelper(o)

    /** Every object in [root]'s linkset: the root itself plus all descendants, root first ($O(\text{members})$). */
    fun members(root: SimObject): List<SimObject> = membersHelper(root)

    /**
     * [o]'s position and rotation in [root]'s local frame, composing the parent
     * chain from [o] up to and including [root]'s own transform — the HUD-space
     * placement [HudLayout] works in (Lumiya's DrawableHUD accumulates the same
     * chain from an identity stack). Null when the chain is broken or [o] is
     * not under [root].
     */
    fun relativeTransform(o: SimObject, root: SimObject): Pair<Vec3, Quat>? = relativeTransformHelper(o, root)

    /**
     * Interpolated equivalent of [relativeTransform] at [nowNanos], composing interpolated local
     * rotations (including continuous non-physical `angularVelocity`) from [o] up to and including
     * [root]. Returns null when the parent chain is broken or [o] is not under [root] within 8 hops.
     */
    fun interpolatedRelativeTransform(
        o: SimObject,
        root: SimObject,
        nowNanos: Long = clockNanos(),
    ): Pair<Vec3, Quat>? = interpolatedRelativeTransformHelper(o, root, nowNanos)

    /**
     * Allocation-free equivalent of [interpolatedRelativeTransform], writing
     * `(px, py, pz, rx, ry, rz, rw)` into [out] starting at [offset].
     * Returns `true` when [o] reaches [root] within 8 hops, or `false` without mutating [out]
     * if the parent chain is broken or cyclic.
     */
    fun interpolatedRelativeTransformInto(
        o: SimObject,
        root: SimObject,
        out: FloatArray,
        offset: Int = 0,
        nowNanos: Long = clockNanos(),
    ): Boolean = interpolatedRelativeTransformIntoHelper(o, root, out, offset, nowNanos)

    /** The root of the linkset an object belongs to (itself if unlinked), or null if the chain is broken. */
    fun root(o: SimObject): SimObject? {
        var cur = o
        var depth = 0
        while (cur.parentId != 0L) {
            cur = objects[cur.parentId] ?: return null
            if (++depth > 8) return null
        }
        return cur
    }

    /**
     * If [o] is attached to an avatar (either the attachment root itself or a child prim of
     * an attachment linkset), returns the attachment root (the direct child of the avatar that
     * carries [SimObject.attachmentPoint]). Returns null for avatars themselves and world objects.
     */
    fun attachmentRoot(o: SimObject): SimObject? {
        if (o.parentId == 0L) return null
        var cur = o
        var depth = 0
        while (cur.parentId != 0L) {
            val parent = objects[cur.parentId] ?: return null
            if (parent.isAvatar) return cur
            cur = parent
            if (++depth > 8) return null
        }
        return null
    }

    /**
     * If [o] is attached to an avatar (either the attachment root itself or a child prim of
     * an attachment linkset), returns the wearing avatar [SimObject]. Returns null for avatars
     * themselves, world objects, or attachments whose wearing avatar is not in [SceneStore].
     */
    fun wearingAvatar(o: SimObject): SimObject? {
        val attachRoot = attachmentRoot(o) ?: return null
        return objects[attachRoot.parentId]?.takeIf { it.isAvatar }
    }

    /**
     * Returns true if [o] is worn as an attachment — either carrying a non-zero
     * [SimObject.attachmentPoint] directly or descending from an avatar or an ancestor
     * with a non-zero attachment point (handling attachments that arrive before the wearing
     * avatar object is present in [SceneStore]).
     */
    fun isAttached(o: SimObject): Boolean {
        if (o.isAvatar) return false
        if (o.attachmentPoint != 0) return true
        if (o.parentId == 0L) return false
        var cur = o
        var depth = 0
        while (cur.parentId != 0L) {
            val parent = objects[cur.parentId] ?: return false
            if (parent.isAvatar || parent.attachmentPoint != 0) return true
            cur = parent
            if (++depth > 8) return false
        }
        return false
    }

    /**
     * Returns true if [o] is eligible to be a sit target (neither an avatar nor a worn attachment).
     */
    fun canSitOn(o: SimObject): Boolean = !o.isAvatar && !isAttached(o)

    /**
     * If [o] belongs to a rezzed or non-HUD attached Animesh linkset whose root (or an
     * ancestor prim, or [o] itself) carries [SimObject.isAnimesh], returns the highest
     * non-avatar Animesh prim in its hierarchy. Returns null for avatars, HUD attachments,
     * and non-Animesh objects.
     */
    fun animeshRoot(o: SimObject): SimObject? {
        if (o.isAvatar) return null
        val attachRoot = attachmentRoot(o)
        if (attachRoot != null && AttachmentPoint.isHud(attachRoot.attachmentPoint)) return null
        var cur: SimObject? = o
        var highestAnimesh: SimObject? = null
        var hops = 0
        while (cur != null && hops++ < 8) {
            if (cur.isAvatar) break
            if (cur.isAnimesh) highestAnimesh = cur
            if (cur.parentId == 0L) break
            cur = objects[cur.parentId]
        }
        return highestAnimesh
    }

    private fun collectBucket(ids: Set<Long>): List<SimObject> {
        if (ids.isEmpty()) return emptyList()
        val out = ArrayList<SimObject>(ids.size)
        for (id in ids) {
            objects[id]?.let { out += it }
        }
        return out
    }

    internal fun collectLinksetSubtree(root: SimObject, out: MutableList<SimObject>) {
        val visited = HashSet<Long>()
        if (!visited.add(root.localId)) return
        out += root
        val directChildren = childrenByParent[root.localId]
        if (directChildren == null || directChildren.isEmpty()) return
        var frontier = ArrayList<Long>(directChildren.size)
        for (cid in directChildren) {
            val child = objects[cid] ?: continue
            out += child
            frontier += child.localId
        }
        var depth = 1
        while (frontier.isNotEmpty() && depth++ <= 8) {
            var next: ArrayList<Long>? = null
            for (i in 0 until frontier.size) {
                val children = childrenByParent[frontier[i]] ?: continue
                for (cid in children) {
                    if (!visited.add(cid)) continue
                    val child = objects[cid] ?: continue
                    out += child
                    val n = next ?: ArrayList<Long>().also { next = it }
                    n += child.localId
                }
            }
            frontier = next ?: break
        }
    }

    internal fun trackedParentCountForTest(): Int = childrenByParent.size

    internal fun pendingMediaCountForTest(): Int = pendingMedia.size

    internal fun removeChildLink(parentId: Long, childId: Long) {
        childrenByParent.computeIfPresent(parentId) { _, children ->
            children.remove(childId)
            if (children.isEmpty()) null else children
        }
    }

    internal fun onObjectReplaced(prev: SimObject?, next: SimObject) {
        if (prev != null) {
            prev.fullId?.let { oldUuid ->
                if (next.fullId != oldUuid) fullIdToLocalId.remove(oldUuid, prev.localId)
            }
            prev.attachItemId?.let { oldAttachId ->
                if (next.attachItemId != oldAttachId || next.parentId != prev.parentId) {
                    attachItemToLocalId.remove(AttachItemKey(prev.parentId, oldAttachId), prev.localId)
                }
            }
            if (prev.parentId != 0L && prev.parentId != next.parentId) {
                removeChildLink(prev.parentId, prev.localId)
            }
        }
        next.fullId?.let { fullIdToLocalId[it] = next.localId }
        next.attachItemId?.let { attachItemToLocalId[AttachItemKey(next.parentId, it)] = next.localId }
        if (next.parentId != 0L) {
            childrenByParent.computeIfAbsent(next.parentId) { ConcurrentHashMap.newKeySet() }.add(next.localId)
        }
        if (next.isAvatar) avatarIds += next.localId else avatarIds.remove(next.localId)
        if (next.light != null) lightIds += next.localId else lightIds.remove(next.localId)
        if (next.reflectionProbe != null) reflectionProbeIds += next.localId else reflectionProbeIds.remove(next.localId)
        if (next.particles != null) particleIds += next.localId else particleIds.remove(next.localId)
        if (next.sound != null) soundIds += next.localId else soundIds.remove(next.localId)
        if (!next.isAvatar && next.hasVisibleHoverText) hoverTextIds += next.localId else hoverTextIds.remove(next.localId)
        reindexSingleAndDescendants(next)
    }

    internal fun isLightRelevantReplacement(prev: SimObject?, next: SimObject): Boolean {
        if (prev?.light != next.light) return true
        if (next.light != null) {
            if (prev == null ||
                prev.lightImage != next.lightImage ||
                prev.position != next.position ||
                prev.rotation != next.rotation ||
                prev.parentId != next.parentId ||
                prev.scale != next.scale
            ) {
                return true
            }
        }
        val transformOrParentChanged = prev == null ||
            prev.position != next.position ||
            prev.rotation != next.rotation ||
            prev.parentId != next.parentId
        return transformOrParentChanged && hasLightDescendant(next.localId)
    }

    internal fun hasLightDescendant(rootId: Long): Boolean {
        if (lightIds.isEmpty()) return false
        val direct = childrenByParent[rootId] ?: return false
        if (direct.isEmpty()) return false
        var frontier: ArrayList<Long>? = null
        for (cid in direct) {
            if (cid in lightIds) return true
            val grand = childrenByParent[cid]
            if (grand != null && grand.isNotEmpty()) {
                val list = frontier ?: ArrayList<Long>().also { frontier = it }
                list.addAll(grand)
            }
        }
        var current = frontier ?: return false
        var depth = 1
        while (current.isNotEmpty() && depth++ < 8) {
            var next: ArrayList<Long>? = null
            for (i in 0 until current.size) {
                val cid = current[i]
                if (cid in lightIds) return true
                val grand = childrenByParent[cid]
                if (grand != null && grand.isNotEmpty()) {
                    val list = next ?: ArrayList<Long>().also { next = it }
                    list.addAll(grand)
                }
            }
            current = next ?: break
        }
        return false
    }

    internal fun reindexSingleAndDescendants(
        rootObj: SimObject,
        movedIdsOut: MutableList<Long>? = null,
    ) {
        if (movedIdsOut != null) movedIdsOut += rootObj.localId
        updateSingleSpatialAndAnimesh(rootObj, refreshAnimeshRoot = true)
        val childIds = childrenByParent[rootObj.localId] ?: return
        var frontier = childIds.toList()
        var depth = 0
        while (frontier.isNotEmpty() && depth++ < 8) {
            val next = ArrayList<Long>()
            for (cid in frontier) {
                val child = objects[cid] ?: continue
                if (movedIdsOut != null) movedIdsOut += cid
                updateSingleSpatialAndAnimesh(child, refreshAnimeshRoot = false)
                childrenByParent[cid]?.let { next.addAll(it) }
            }
            frontier = next
        }
    }

    internal fun recordMediaAndWaterDirty(prev: SimObject?, next: SimObject) = recordMediaAndWaterDirtyHelper(prev, next)

    /**
     * Compute the spatial bounding radius for [obj], expanding non-HUD Animesh roots and mesh
     * children to at least [ANIMESH_MIN_SPATIAL_RADIUS] and the maximum extent of the Animesh
     * root and its child prims.
     */
    fun spatialBoundingRadius(
        obj: SimObject,
        resolvedAnimeshRoot: SimObject? = animeshRoot(obj),
    ): Float = computeSpatialBoundingRadius(
        obj = obj,
        resolvedAnimeshRoot = resolvedAnimeshRoot,
        minAnimeshRadius = ANIMESH_MIN_SPATIAL_RADIUS,
    )

    private fun isAttachedOrHasAttachedAncestor(obj: SimObject): Boolean = isAttachedOrHasAttachedAncestorHelper(obj)

    private fun upsertOrRemoveSpatialEntry(obj: SimObject, resolvedAnimeshRoot: SimObject? = animeshRoot(obj)) {
        if (obj.isAvatar || isAttachedOrHasAttachedAncestor(obj)) {
            worldSpatialIndex.remove(obj.localId)
            return
        }
        val anchorObj = if (
            resolvedAnimeshRoot != null &&
            resolvedAnimeshRoot.localId != obj.localId &&
            obj.sculpt?.kind == SculptKind.MESH
        ) {
            resolvedAnimeshRoot
        } else {
            obj
        }
        val wt = worldTransform(anchorObj)
        if (wt != null) {
            val radius = spatialBoundingRadius(obj, resolvedAnimeshRoot)
            worldSpatialIndex.upsert(obj.localId, wt.first.x, wt.first.y, wt.first.z, radius)
        } else {
            worldSpatialIndex.remove(obj.localId)
        }
    }

    private fun refreshAnimeshLinksetSpatialEntries(root: SimObject) = refreshAnimeshLinksetSpatialEntriesHelper(root, worldSpatialIndex)

    internal fun updateSpatialSubtree(rootObj: SimObject, movedIdsOut: MutableList<Long>) {
        movedIdsOut += rootObj.localId
        upsertOrRemoveSpatialEntry(rootObj)
        val childIds = childrenByParent[rootObj.localId] ?: return
        var frontier = childIds.toList()
        var depth = 0
        while (frontier.isNotEmpty() && depth++ < 8) {
            val next = ArrayList<Long>()
            for (cid in frontier) {
                val child = objects[cid] ?: continue
                movedIdsOut += cid
                upsertOrRemoveSpatialEntry(child)
                childrenByParent[cid]?.let { next.addAll(it) }
            }
            frontier = next
        }
    }

    private fun hasMeshInLinkset(root: SimObject): Boolean = hasMeshInLinksetHelper(root)

    private fun updateSingleSpatialAndAnimesh(obj: SimObject, refreshAnimeshRoot: Boolean = true) {
        if (obj.isAvatar) {
            worldSpatialIndex.remove(obj.localId)
            animeshIds.remove(obj.localId)
            return
        }
        val attachRoot = attachmentRoot(obj)
        val root = animeshRoot(obj)
        if (root != null && root.localId == obj.localId && hasMeshInLinkset(obj)) {
            animeshIds += obj.localId
        } else {
            animeshIds.remove(obj.localId)
            if (root != null && root.localId != obj.localId) {
                if (hasMeshInLinkset(root)) {
                    animeshIds += root.localId
                } else {
                    animeshIds.remove(root.localId)
                }
            }
        }
        if (attachRoot != null) {
            worldSpatialIndex.remove(obj.localId)
            return
        }
        upsertOrRemoveSpatialEntry(obj, root)
        if (refreshAnimeshRoot && root != null && root.localId != obj.localId) {
            refreshAnimeshLinksetSpatialEntries(root)
        }
    }

    /** Simulator-driven attachment lifecycle event emitted by [SceneStore.process]. */
    sealed interface AttachmentLifecycleEvent {
        val localId: Long
        val fullId: java.util.UUID?
        val parentId: Long
        val attachmentPoint: Int
        val attachItemId: java.util.UUID?
        val isTemporary: Boolean

        data class Attached(
            override val localId: Long,
            override val fullId: java.util.UUID?,
            override val parentId: Long,
            override val attachmentPoint: Int,
            override val attachItemId: java.util.UUID?,
            override val isTemporary: Boolean = false,
        ) : AttachmentLifecycleEvent

        data class Detached(
            override val localId: Long,
            override val fullId: java.util.UUID?,
            override val parentId: Long,
            override val attachmentPoint: Int,
            override val attachItemId: java.util.UUID?,
            override val isTemporary: Boolean = false,
            val descendantFullIds: Set<java.util.UUID> = emptySet(),
        ) : AttachmentLifecycleEvent
    }

    companion object {
        const val LOCAL_PREVIEW_SEQ_BASE = 1_000_000_000
        const val MAX_RECENT_ANIMATION_HISTORY = 100
        const val MAX_DIRTY_MOTION_IDS = 2_048
        const val MAX_EXTRAPOLATION_SECONDS = 0.5f

        /** Bit `0x00000001` in ObjectUpdate `UpdateFlags` (`FLAGS_USE_PHYSICS`). */
        const val FLAGS_USE_PHYSICS: Long = 0x00000001L
        const val ERROR_DECAY_TAU_SECONDS = 0.10f
        const val ERROR_SETTLE_SECONDS = 0.8f
        const val MAX_SMOOTH_ERROR_METERS = 5.0f
        private const val ANIMESH_MIN_SPATIAL_RADIUS = 2.8f
    }
}
