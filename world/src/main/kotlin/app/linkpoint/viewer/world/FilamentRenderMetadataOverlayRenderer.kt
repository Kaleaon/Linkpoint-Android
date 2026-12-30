package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.ViewerSession
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.diagnostics.RenderMetadataOverlay
import app.linkpoint.core.scene.AvatarPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.RenderMetadataColorRgba
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayBudget
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayCollector
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayFramePlan
import app.linkpoint.viewer.world.shared.RenderMetadataOverlayPlanCache
import app.linkpoint.viewer.world.shared.RenderMetadataRaycastSample
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.RenderableManager
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Backend operations for a single persistent per-overlay Filament geometry slot. Extracted so
 * [FilamentRenderMetadataOverlaySlotPool] can be verified directly in pure-JVM unit tests without
 * native Filament JNI handles.
 */
internal interface FilamentOverlaySlotOps<S : Any> {
    fun createSlot(
        vertexCapacity: Int,
        usesUintIndices: Boolean,
        color: RenderMetadataColorRgba,
    ): S

    fun uploadVerticesAndSetCount(
        slot: S,
        vertexData: ByteBuffer,
        activeVertexCount: Int,
    )

    fun setActiveVertexCount(
        slot: S,
        activeVertexCount: Int,
    )

    fun destroySlot(slot: S)
}

/**
 * Manages persistent per-overlay dynamic geometry slots backed by 3-slot [DirectVertexBufferRing]s.
 *
 * - Steady-state updates within slot capacity reuse the existing entity, vertex buffer, index
 *   buffer, material instance, and direct buffer ring with zero allocations or destructions.
 * - Capacity grows geometrically only when vertex count exceeds allocated capacity, capping at
 *   65,535 vertices while in `USHORT` range and rebuilding cleanly into `UINT` indices when
 *   crossing the 65,535-vertex threshold.
 * - Disabled overlay slots are destroyed immediately; [clear] releases every GPU resource and
 *   [DirectVertexBufferRing] immediately and resets [estimatedGeometryBytes] to zero.
 */
internal class FilamentRenderMetadataOverlaySlotPool<S : Any>(
    private val ops: FilamentOverlaySlotOps<S>,
) {
    internal class OverlaySlot<S : Any>(
        val overlay: RenderMetadataOverlay,
        val handle: S,
        val vertexCapacity: Int,
        val usesUintIndices: Boolean,
        var activeVertexCount: Int,
        val dataRing: DirectVertexBufferRing,
        val gpuBytes: Long,
    )

    private val slots = arrayOfNulls<OverlaySlot<S>>(RenderMetadataOverlay.entries.size)

    @Volatile
    var estimatedGeometryBytes: Long = 0L
        private set

    val activeSlotCount: Int
        get() {
            var count = 0
            for (i in slots.indices) {
                if (slots[i] != null) count++
            }
            return count
        }

    val activeDrawCalls: Int
        get() {
            var count = 0
            for (i in slots.indices) {
                val slot = slots[i]
                if (slot != null && slot.activeVertexCount > 0) count++
            }
            return count
        }

    internal fun slotFor(overlay: RenderMetadataOverlay): OverlaySlot<S>? = slots[overlay.ordinal]

    fun applyPlan(activeGeoMask: Int, plan: RenderMetadataOverlayFramePlan) {
        // 1. Immediately release slots for overlays that have been toggled off.
        for (i in slots.indices) {
            val existing = slots[i] ?: continue
            if ((activeGeoMask and existing.overlay.bit) == 0) {
                destroySlotAt(i)
            }
        }

        // 2. Upload each active batch into its persistent slot, growing/rebuilding only on overflow.
        var updatedMask = 0
        for (i in 0 until plan.batches.size) {
            val batch = plan.batches[i]
            val vertCount = batch.vertexCount
            if (vertCount <= 0) continue
            val overlay = batch.overlay
            if ((activeGeoMask and overlay.bit) == 0) continue
            updatedMask = updatedMask or overlay.bit

            val idx = overlay.ordinal
            var slot = slots[idx]
            val needsRebuild = slot == null ||
                vertCount > slot.vertexCapacity ||
                (vertCount > USHORT_MAX_VERTICES && !slot.usesUintIndices)
            if (needsRebuild) {
                val newCapacity = nextVertexCapacity(slot?.vertexCapacity ?: 0, vertCount)
                val newUsesUint = newCapacity > USHORT_MAX_VERTICES
                if (slot != null) {
                    destroySlotAt(idx)
                }
                val handle = ops.createSlot(newCapacity, newUsesUint, batch.color)
                val ring = DirectVertexBufferRing(
                    byteCapacity = newCapacity * POSITION_STRIDE_BYTES,
                    slotCount = DirectVertexBufferRing.DEFAULT_SLOT_COUNT,
                )
                val gpuBytes = computeSlotGpuBytes(newCapacity, newUsesUint)
                slot = OverlaySlot(
                    overlay = overlay,
                    handle = handle,
                    vertexCapacity = newCapacity,
                    usesUintIndices = newUsesUint,
                    activeVertexCount = 0,
                    dataRing = ring,
                    gpuBytes = gpuBytes,
                )
                slots[idx] = slot
                estimatedGeometryBytes += gpuBytes
            }

            val buf = slot.dataRing.acquire()
            val floatView = buf.asFloatBuffer()
            val _ = floatView.put(batch.endpoints, 0, vertCount * 3)
            val byteCount = vertCount * POSITION_STRIDE_BYTES
            val _ = buf.position(0)
            val _ = buf.limit(byteCount)
            ops.uploadVerticesAndSetCount(slot.handle, buf, vertCount)
            slot.activeVertexCount = vertCount
        }

        // 3. Hide (zero vertex count) any still-enabled overlay that had 0 segments this tick.
        for (i in slots.indices) {
            val existing = slots[i] ?: continue
            if ((updatedMask and existing.overlay.bit) == 0 && existing.activeVertexCount != 0) {
                ops.setActiveVertexCount(existing.handle, 0)
                existing.activeVertexCount = 0
            }
        }
    }

    fun clear() {
        for (i in slots.indices) {
            if (slots[i] != null) {
                destroySlotAt(i)
            }
        }
        estimatedGeometryBytes = 0L
    }

    private fun destroySlotAt(index: Int) {
        val slot = slots[index] ?: return
        slots[index] = null
        slot.dataRing.release()
        ops.destroySlot(slot.handle)
        estimatedGeometryBytes = (estimatedGeometryBytes - slot.gpuBytes).coerceAtLeast(0L)
    }

    companion object {
        const val POSITION_STRIDE_BYTES: Int = 12 // 3f world position
        const val USHORT_MAX_VERTICES: Int = 65_535

        internal fun nextVertexCapacity(currentCapacity: Int, requiredVertices: Int): Int {
            if (requiredVertices <= currentCapacity) return currentCapacity
            if (currentCapacity <= 0) return requiredVertices
            val doubled = (currentCapacity.toLong() * 2L).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
            val grown = maxOf(requiredVertices, doubled)
            return if (requiredVertices <= USHORT_MAX_VERTICES && grown > USHORT_MAX_VERTICES) {
                USHORT_MAX_VERTICES
            } else {
                grown
            }
        }

        internal fun computeSlotGpuBytes(vertexCapacity: Int, usesUintIndices: Boolean): Long {
            val vbBytes = vertexCapacity.toLong() * POSITION_STRIDE_BYTES.toLong()
            val ibBytes = vertexCapacity.toLong() * (if (usesUintIndices) 4L else 2L)
            return vbBytes + ibBytes
        }
    }
}

/**
 * On-demand Filament 3D Render Metadata overlay renderer drawing depth-tested `LINES` batches for
 * Bounding Boxes, Surface Normals, Avatar Joints, Collision Skeleton, Lights, Reflection Probes,
 * and Raycast hits.
 *
 * - Performs zero scene queries and allocates zero GPU buffers while
 *   `RenderDebugFilter.hasActiveRenderMetadataGeometry` is `false`.
 * - Gates static refreshes via the shared [RenderMetadataOverlayPlanCache] and enforces tier- and
 *   pressure-aware caps via [RenderMetadataOverlayBudget].
 * - Keeps persistent per-overlay Filament entities, vertex/index buffers, material instances, and
 *   3-slot [DirectVertexBufferRing]s across animated ticks, updating vertices in place via
 *   `vb.setBufferAt` and `RenderableManager.setGeometryAt`.
 * - Destroys all Filament entities, vertex/index buffers, material instances, and direct buffer
 *   rings immediately when disabled, trimmed, or torn down.
 */
internal class FilamentRenderMetadataOverlayRenderer(
    private val session: ViewerSession,
) {
    private class FilamentSlotHandle(
        val entity: Int,
        val vb: VertexBuffer,
        val ib: IndexBuffer,
        val material: MaterialInstance,
    )

    private class EngineFilamentOverlaySlotOps(
        private val engine: Engine,
        private val scene: Scene,
        private val materials: Materials,
    ) : FilamentOverlaySlotOps<FilamentSlotHandle> {
        override fun createSlot(
            vertexCapacity: Int,
            usesUintIndices: Boolean,
            color: RenderMetadataColorRgba,
        ): FilamentSlotHandle {
            val vb = VertexBuffer.Builder()
                .bufferCount(1)
                .vertexCount(vertexCapacity)
                .attribute(
                    VertexBuffer.VertexAttribute.POSITION,
                    0,
                    VertexBuffer.AttributeType.FLOAT3,
                    0,
                    FilamentRenderMetadataOverlaySlotPool.POSITION_STRIDE_BYTES,
                )
                .build(engine)

            val ib: IndexBuffer
            if (!usesUintIndices) {
                val idxBuf = ByteBuffer.allocateDirect(vertexCapacity * 2)
                    .order(ByteOrder.nativeOrder())
                    .asShortBuffer()
                for (i in 0 until vertexCapacity) {
                    val _ = idxBuf.put(i.toShort())
                }
                val _ = idxBuf.position(0)
                ib = IndexBuffer.Builder()
                    .indexCount(vertexCapacity)
                    .bufferType(IndexBuffer.Builder.IndexType.USHORT)
                    .build(engine)
                ib.setBuffer(engine, idxBuf)
            } else {
                val idxBuf = ByteBuffer.allocateDirect(vertexCapacity * 4)
                    .order(ByteOrder.nativeOrder())
                    .asIntBuffer()
                for (i in 0 until vertexCapacity) {
                    val _ = idxBuf.put(i)
                }
                val _ = idxBuf.position(0)
                ib = IndexBuffer.Builder()
                    .indexCount(vertexCapacity)
                    .bufferType(IndexBuffer.Builder.IndexType.UINT)
                    .build(engine)
                ib.setBuffer(engine, idxBuf)
            }

            val mi = materials.flat.createInstance()
            mi.setParameter("uColor", color.r, color.g, color.b, color.a)

            val entity = EntityManager.get().create()
            RenderableManager.Builder(1)
                .boundingBox(Box(0f, 0f, 0f, 1024f, 1024f, 1024f))
                .geometry(0, RenderableManager.PrimitiveType.LINES, vb, ib, 0, 0)
                .material(0, mi)
                .priority(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)
                .culling(false)
                .castShadows(false)
                .receiveShadows(false)
                .layerMask(WaterRenderLayers.NON_CASTER_LAYER_SELECT, WaterRenderLayers.NON_CASTER_LAYER_VALUES)
                .build(engine, entity)
            scene.addEntity(entity)

            return FilamentSlotHandle(
                entity = entity,
                vb = vb,
                ib = ib,
                material = mi,
            )
        }

        override fun uploadVerticesAndSetCount(
            slot: FilamentSlotHandle,
            vertexData: ByteBuffer,
            activeVertexCount: Int,
        ) {
            val byteCount = activeVertexCount * FilamentRenderMetadataOverlaySlotPool.POSITION_STRIDE_BYTES
            slot.vb.setBufferAt(engine, 0, vertexData.duplicate().order(ByteOrder.nativeOrder()), 0, byteCount)
            val rm = engine.renderableManager
            rm.setGeometryAt(
                rm.getInstance(slot.entity),
                0,
                RenderableManager.PrimitiveType.LINES,
                slot.vb,
                slot.ib,
                0,
                activeVertexCount,
            )
        }

        override fun setActiveVertexCount(
            slot: FilamentSlotHandle,
            activeVertexCount: Int,
        ) {
            val rm = engine.renderableManager
            rm.setGeometryAt(
                rm.getInstance(slot.entity),
                0,
                RenderableManager.PrimitiveType.LINES,
                slot.vb,
                slot.ib,
                0,
                activeVertexCount,
            )
        }

        override fun destroySlot(slot: FilamentSlotHandle) {
            scene.remove(slot.entity)
            engine.destroyEntity(slot.entity)
            EntityManager.get().destroy(slot.entity)
            engine.destroyVertexBuffer(slot.vb)
            engine.destroyIndexBuffer(slot.ib)
            engine.destroyMaterialInstance(slot.material)
        }
    }

    internal val planCache = RenderMetadataOverlayPlanCache()
    private var slotPool: FilamentRenderMetadataOverlaySlotPool<FilamentSlotHandle>? = null
    private var uploadedSignature: Long = 0L
    private var uploadedMask: Int = 0

    @Volatile
    var estimatedGeometryBytes: Long = 0L
        private set

    internal val activeDrawCalls: Int
        get() = slotPool?.activeDrawCalls ?: 0

    fun sync(
        engine: Engine,
        scene: Scene,
        materials: Materials,
        filter: RenderDebugFilter,
        cameraPos: Vec3,
        cameraForward: Vec3,
        maxDrawDistanceMeters: Float,
        nowNanos: Long,
        avatarPoseProvider: (Long) -> AvatarPose?,
        meshFacesProvider: (SimObject) -> List<MeshFace>?,
        lastRaycast: RenderMetadataRaycastSample? = null,
        deviceTier: DeviceTier = DeviceTier.STANDARD,
        batterySaverEnabled: Boolean = false,
        thermalThrottling: Boolean = false,
        budgetTier: AdaptiveFrameGovernor.BudgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
    ) {
        val geoMask = filter.effectiveRenderMetadataMask and RenderMetadataOverlay.GEOMETRY_3D_MASK
        if (geoMask == 0) {
            if (slotPool != null || estimatedGeometryBytes > 0L || uploadedMask != 0 || planCache.cachedPlan != null) {
                clearGpuResources(engine, scene)
            }
            return
        }

        val effectiveRange = minOf(filter.renderMetadataRangeMeters, maxDrawDistanceMeters)
            .coerceIn(
                RenderDebugFilter.MIN_RENDER_METADATA_RANGE_METERS,
                RenderDebugFilter.MAX_RENDER_METADATA_RANGE_METERS,
            )
        val budget = RenderMetadataOverlayBudget.resolve(
            deviceTier = deviceTier,
            batterySaverEnabled = batterySaverEnabled,
            thermalThrottling = thermalThrottling,
            budgetTier = budgetTier,
        )

        val plan = planCache.resolve(
            nowNanos = nowNanos,
            sceneVersion = session.scene.version,
            effectiveMask = geoMask,
            cameraPos = cameraPos,
            effectiveRangeMeters = effectiveRange,
            budget = budget,
        ) {
            RenderMetadataOverlayCollector.collect(
                scene = session.scene,
                cameraPos = cameraPos,
                cameraForward = cameraForward,
                effectiveMask = geoMask,
                maxRangeMeters = effectiveRange,
                avatarPoseProvider = avatarPoseProvider,
                meshFacesProvider = meshFacesProvider,
                lastRaycast = lastRaycast,
                budget = budget,
            )
        }

        if (plan.signature == uploadedSignature && geoMask == uploadedMask) {
            return
        }
        uploadedSignature = plan.signature
        uploadedMask = geoMask

        if (plan.isEmpty && slotPool == null) {
            estimatedGeometryBytes = 0L
            return
        }

        val pool = slotPool ?: FilamentRenderMetadataOverlaySlotPool(
            EngineFilamentOverlaySlotOps(engine, scene, materials),
        ).also { slotPool = it }
        pool.applyPlan(geoMask, plan)
        estimatedGeometryBytes = pool.estimatedGeometryBytes
    }

    fun clearGpuResources(engine: Engine, scene: Scene) {
        // Keep engine/scene parameters for API symmetry with peer Filament overlay renderers;
        // slot destruction delegates through EngineFilamentOverlaySlotOps bound to engine/scene.
        val _ = engine
        val _ = scene
        slotPool?.clear()
        slotPool = null
        planCache.reset()
        uploadedSignature = 0L
        uploadedMask = 0
        estimatedGeometryBytes = 0L
    }

    fun destroy(engine: Engine, scene: Scene) {
        clearGpuResources(engine, scene)
    }
}
