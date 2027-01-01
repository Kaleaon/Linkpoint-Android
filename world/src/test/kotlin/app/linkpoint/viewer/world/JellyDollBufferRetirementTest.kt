package app.linkpoint.viewer.world

import app.linkpoint.viewer.world.gles.DeferredSharedBufferRetirement
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedGeometryKey
import app.linkpoint.viewer.world.shared.SharedHudPassCoordinator
import app.linkpoint.viewer.world.shared.SharedMorphTargetBufferCache
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MorphTargetBuffer
import com.google.android.filament.Scene
import com.google.android.filament.VertexBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.util.Collections
import java.util.IdentityHashMap

class JellyDollBufferRetirementTest {
    private class FakeSilhouetteBuffer(
        val id: String,
        var hasWireframeIndices: Boolean,
    ) {
        var destroyCount: Int = 0
            private set
        var wireframeEvictCount: Int = 0
            private set

        fun destroy() {
            destroyCount++
        }

        fun destroyWireframeBuffers() {
            hasWireframeIndices = false
            wireframeEvictCount++
        }
    }

    private fun identitySetOf(vararg items: FakeSilhouetteBuffer): MutableSet<FakeSilhouetteBuffer> {
        val set: MutableSet<FakeSilhouetteBuffer> = Collections.newSetFromMap(IdentityHashMap())
        for (item in items) {
            val _ = set.add(item)
        }
        return set
    }

    @Test
    fun wireframeReplacementDefersDestructionWhileActiveAvatarsReferenceOldBuffers() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        var current: List<FakeSilhouetteBuffer>? = listOf(oldBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val newBuf = FakeSilhouetteBuffer("wireframe", hasWireframeIndices = true)

        // Two avatars initially share oldBuf; wireframe rebuild runs for Avatar A while Avatar B
        // remains deferred/occluded and still references oldBuf.
        val resolved = DeferredSharedBufferRetirement.resolveOrUpload(
            current = current,
            pendingRetirement = pending,
            canReuse = { existing -> existing.all { it.hasWireframeIndices } },
            setCurrent = { current = it },
            upload = { listOf(newBuf) },
        )

        assertEquals(listOf(newBuf), resolved)
        assertSame(newBuf, current?.single())
        assertEquals("Old buffer must not be destroyed immediately during rebuild", 0, oldBuf.destroyCount)
        assertTrue("Old buffer must be queued for deferred retirement", oldBuf in pending)

        // Avatar A now uses newBuf while Avatar B still holds oldBuf.
        val sweepWhileActive = DeferredSharedBufferRetirement.sweepPending(
            current = current,
            pendingRetirement = pending,
            activeFaces = identitySetOf(newBuf, oldBuf),
        ) { it.destroy() }
        assertEquals(0, sweepWhileActive)
        assertEquals(0, oldBuf.destroyCount)
        assertEquals(1, pending.size)

        // Once Avatar B rebuilds onto newBuf (or is evicted), sweep destroys oldBuf exactly once.
        val sweepAfterRebuild = DeferredSharedBufferRetirement.sweepPending(
            current = current,
            pendingRetirement = pending,
            activeFaces = identitySetOf(newBuf),
        ) { it.destroy() }
        assertEquals(1, sweepAfterRebuild)
        assertEquals(1, oldBuf.destroyCount)
        assertEquals(0, newBuf.destroyCount)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun emptyUploadClearsCurrentSlotWithoutDoubleDeletionAndAllowsCleanRetry() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        var current: List<FakeSilhouetteBuffer>? = listOf(oldBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        var uploadCalls = 0

        // Wireframe rebuild fails (uploadStaticFaces returns empty).
        val firstAttempt = DeferredSharedBufferRetirement.resolveOrUpload(
            current = current,
            pendingRetirement = pending,
            canReuse = { existing -> existing.all { it.hasWireframeIndices } },
            setCurrent = { current = it },
            upload = {
                uploadCalls++
                emptyList()
            },
        )

        assertTrue(firstAttempt.isEmpty())
        assertNull("Failed upload must clear current slot so stale buffers are not reused", current)
        assertEquals(0, oldBuf.destroyCount)
        assertEquals(1, pending.size)
        assertTrue(oldBuf in pending)

        // Next sync retries upload cleanly and succeeds without re-retiring or double-deleting oldBuf.
        val retryBuf = FakeSilhouetteBuffer("retry-wireframe", hasWireframeIndices = true)
        val secondAttempt = DeferredSharedBufferRetirement.resolveOrUpload(
            current = current,
            pendingRetirement = pending,
            canReuse = { existing -> existing.all { it.hasWireframeIndices } },
            setCurrent = { current = it },
            upload = {
                uploadCalls++
                listOf(retryBuf)
            },
        )

        assertEquals(2, uploadCalls)
        assertEquals(listOf(retryBuf), secondAttempt)
        assertSame(retryBuf, current?.single())
        assertEquals(0, oldBuf.destroyCount)

        // Sweeping twice after oldBuf becomes inactive destroys it exactly once.
        assertEquals(
            1,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = identitySetOf(retryBuf),
            ) { it.destroy() },
        )
        assertEquals(
            0,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = identitySetOf(retryBuf),
            ) { it.destroy() },
        )
        assertEquals(1, oldBuf.destroyCount)
        assertEquals(0, retryBuf.destroyCount)
    }

    @Test
    fun retireIfMatchingQueuesBuffersAndRespectsActiveSetDuringInvalidation() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        var current: List<FakeSilhouetteBuffer>? = listOf(oldBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()

        val retired = DeferredSharedBufferRetirement.retireIfMatching(
            current = current,
            pendingRetirement = pending,
            predicate = { bufs -> bufs.any { !it.hasWireframeIndices } },
            setCurrent = { current = it },
        )
        assertTrue(retired)
        assertNull(current)
        assertTrue(oldBuf in pending)

        // Active avatar protects oldBuf during immediate invalidation sweep.
        assertEquals(
            0,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = identitySetOf(oldBuf),
            ) { it.destroy() },
        )
        assertEquals(0, oldBuf.destroyCount)

        // Dropping the active avatar allows the next sweep to destroy oldBuf.
        assertEquals(
            1,
            DeferredSharedBufferRetirement.sweepPending(
                current = current,
                pendingRetirement = pending,
                activeFaces = emptySet(),
            ) { it.destroy() },
        )
        assertEquals(1, oldBuf.destroyCount)
        assertTrue(pending.isEmpty())
    }

    @Test
    fun collectAllIncludesCurrentAndPendingRetiredBuffersForWireframeEviction() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = true)
        val curBuf = FakeSilhouetteBuffer("cur", hasWireframeIndices = true)
        val current: List<FakeSilhouetteBuffer> = listOf(curBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val _ = pending.add(oldBuf)

        val collected: MutableSet<FakeSilhouetteBuffer> = Collections.newSetFromMap(IdentityHashMap())
        DeferredSharedBufferRetirement.collectAll(
            current = current,
            pendingRetirement = pending,
            out = collected,
        )
        for (buf in collected) {
            buf.destroyWireframeBuffers()
        }

        assertEquals(2, collected.size)
        assertEquals(1, oldBuf.wireframeEvictCount)
        assertEquals(1, curBuf.wireframeEvictCount)
        assertFalse(oldBuf.hasWireframeIndices)
        assertFalse(curBuf.hasWireframeIndices)
    }

    @Test
    fun contextLossClearsCurrentAndPendingWithoutCallingDestroy() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        val curBuf = FakeSilhouetteBuffer("cur", hasWireframeIndices = true)
        var current: List<FakeSilhouetteBuffer>? = listOf(curBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val _ = pending.add(oldBuf)

        DeferredSharedBufferRetirement.clearWithoutDestroy(
            pendingRetirement = pending,
            setCurrent = { current = it },
        )

        assertNull(current)
        assertTrue(pending.isEmpty())
        assertEquals(0, oldBuf.destroyCount)
        assertEquals(0, curBuf.destroyCount)
    }

    @Test
    fun teardownDestroyAllDestroysUniqueCurrentAndPendingBuffersExactlyOnce() {
        val oldBuf = FakeSilhouetteBuffer("old", hasWireframeIndices = false)
        val curBuf = FakeSilhouetteBuffer("cur", hasWireframeIndices = true)
        var current: List<FakeSilhouetteBuffer>? = listOf(curBuf)
        val pending = DeferredSharedBufferRetirement.newPendingSet<FakeSilhouetteBuffer>()
        val _ = pending.add(oldBuf)
        // Deliberately include curBuf in pending as well to verify identity deduplication.
        val _ = pending.add(curBuf)

        assertNotNull(current)
        DeferredSharedBufferRetirement.destroyAll(
            current = current,
            pendingRetirement = pending,
            setCurrent = { current = it },
        ) { it.destroy() }

        assertNull(current)
        assertTrue(pending.isEmpty())
        assertEquals(1, oldBuf.destroyCount)
        assertEquals(1, curBuf.destroyCount)
    }

    private data class FilamentTestHarness(
        val renderer: WorldRenderer,
        val engine: Engine,
        val scene: Scene,
        val dummyVb: VertexBuffer,
        val dummyIb: IndexBuffer,
        val destroyedFaces: MutableList<String>,
    ) {
        fun face(
            label: String,
            wireframeTriangleIndices: IntArray? = null,
        ): GpuFace = GpuFace(
            vb = dummyVb,
            ib = dummyIb,
            indexCount = 36,
            bounds = Box(0f, 0f, 0f, 0.5f, 0.5f, 0.5f),
            faceIndex = 0,
            vertexCount = 24,
            wireframeTriangleIndices = wireframeTriangleIndices,
            sharedBufferHandle = SharedGpuBufferHandle(initialRefCount = 1) {
                destroyedFaces += label
            },
        )

        fun drawnObject(faces: List<GpuFace>): Drawn = Drawn(
            entity = 0,
            signature = 1,
            faces = faces,
            apps = List(faces.size) { null },
            owner = scene,
            ownsFaces = false,
            geometryKind = "AvatarJellyDoll",
        )
    }

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null) as Unsafe
    }

    private fun setField(target: Any, fieldName: String, value: Any?) {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(fieldName)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        error("Field '$fieldName' not found on ${target.javaClass.name}")
    }

    private fun createFilamentHarness(): FilamentTestHarness {
        val unsafe = unsafeInstance()
        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val engine = unsafe.allocateInstance(Engine::class.java) as Engine
        val scene = unsafe.allocateInstance(Scene::class.java) as Scene
        val dummyVb = unsafe.allocateInstance(VertexBuffer::class.java) as VertexBuffer
        val dummyIb = unsafe.allocateInstance(IndexBuffer::class.java) as IndexBuffer
        val hudRenderer = unsafe.allocateInstance(HudRenderer::class.java) as HudRenderer
        setField(hudRenderer, "slots", LinkedHashMap<Long, Any>())
        setField(hudRenderer, "passCoordinator", unsafe.allocateInstance(SharedHudPassCoordinator::class.java))

        val diagnostics = WorldRendererDiagnosticsDelegate(renderer)
        setField(renderer, "engine", engine)
        setField(renderer, "scene", scene)
        setField(renderer, "staticInstancePool", StaticInstancePool(renderer))
        setField(renderer, "hudRenderer", hudRenderer)
        setField(renderer, "preparedStaticCandidateCache", PreparedStaticCandidateCache<Any>())
        setField(renderer, "drawn", HashMap<Long, Drawn>())
        setField(renderer, "neighborDrawn", HashMap<RegionObjectKey, Drawn>())
        setField(renderer, "avatarSilhouetteOverlays", HashMap<Long, Any>())
        setField(renderer, "primCache", BoundedGpuGeometryCache<SharedGeometryKey.Prim, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "foliageCache", BoundedGpuGeometryCache<SharedGeometryKey.Foliage, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "meshCache", BoundedGpuGeometryCache<MeshCacheKey, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "riggedMeshCache", BoundedGpuGeometryCache<RiggedMeshCacheKey, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "sculptCache", BoundedGpuGeometryCache<SharedGeometryKey.Sculpt, GpuFace>(32, 4L * 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "sharedAvatarMorphTargetBufferCache", SharedMorphTargetBufferCache<MorphTargetBuffer>())
        setField(renderer, "_diagnosticsDelegate", diagnostics)

        return FilamentTestHarness(
            renderer = renderer,
            engine = engine,
            scene = scene,
            dummyVb = dummyVb,
            dummyIb = dummyIb,
            destroyedFaces = ArrayList(),
        )
    }

    @Test
    fun filamentWireframeInvalidationRetainsActiveNeighborSilhouetteFacesUntilReclaimed() {
        val harness = createFilamentHarness()
        val oldFace = harness.face("old-silhouette", wireframeTriangleIndices = null)
        val newWireframeFace = harness.face("wireframe-silhouette", wireframeTriangleIndices = intArrayOf(0, 1, 2))
        val neighborKey = RegionObjectKey(regionHandle = 0x100L, localId = 42L)

        harness.renderer.jellyDollSilhouetteFaces = listOf(oldFace)
        harness.renderer.neighborDrawn[neighborKey] = harness.drawnObject(listOf(oldFace))

        // Wireframe invalidation retires oldFace into pendingRetiredJellyDollSilhouetteFaces
        // without destroying it while neighborDrawn still references it.
        harness.renderer.invalidateGeometryCachesMissingWireframeIndices()

        assertNull(harness.renderer.jellyDollSilhouetteFaces)
        assertTrue(oldFace in harness.renderer.pendingRetiredJellyDollSilhouetteFaces)
        assertTrue("Active neighborDrawn reference must keep oldFace alive", harness.destroyedFaces.isEmpty())

        // Installing a replacement wireframe face and reclaiming while neighborDrawn still holds
        // oldFace must continue to protect oldFace.
        harness.renderer.jellyDollSilhouetteFaces = listOf(newWireframeFace)
        harness.renderer.diagnosticsDelegate.reclaimRetiredGeometry()
        assertTrue(harness.destroyedFaces.isEmpty())
        assertTrue(oldFace in harness.renderer.pendingRetiredJellyDollSilhouetteFaces)

        // Once the neighbor avatar is torn down or rebuilt onto newWireframeFace, reclaim destroys oldFace once.
        harness.renderer.neighborDrawn[neighborKey] = harness.drawnObject(listOf(newWireframeFace))
        harness.renderer.diagnosticsDelegate.reclaimRetiredGeometry()
        assertEquals(listOf("old-silhouette"), harness.destroyedFaces)
        assertTrue(harness.renderer.pendingRetiredJellyDollSilhouetteFaces.isEmpty())

        // Subsequent reclaim is a no-op and never double-destroys.
        harness.renderer.diagnosticsDelegate.reclaimRetiredGeometry()
        assertEquals(listOf("old-silhouette"), harness.destroyedFaces)
    }

    @Test
    fun filamentWireframeInvalidationDestroysUnreferencedSilhouetteFacesImmediately() {
        val harness = createFilamentHarness()
        val oldFace = harness.face("unreferenced-silhouette", wireframeTriangleIndices = null)
        harness.renderer.jellyDollSilhouetteFaces = listOf(oldFace)

        harness.renderer.invalidateGeometryCachesMissingWireframeIndices()

        assertNull(harness.renderer.jellyDollSilhouetteFaces)
        assertTrue(harness.renderer.pendingRetiredJellyDollSilhouetteFaces.isEmpty())
        assertEquals(listOf("unreferenced-silhouette"), harness.destroyedFaces)
    }

    @Test
    fun filamentEvictWireframeIndexBuffersClearsNeighborCurrentAndPendingSilhouetteFaces() {
        val harness = createFilamentHarness()
        val pendingFace = harness.face("pending", wireframeTriangleIndices = intArrayOf(0, 1, 2))
        val currentFace = harness.face("current", wireframeTriangleIndices = intArrayOf(3, 4, 5))
        val neighborOnlyFace = harness.face("neighbor-only", wireframeTriangleIndices = intArrayOf(6, 7, 8))
        val neighborKey = RegionObjectKey(regionHandle = 0x200L, localId = 77L)

        harness.renderer.jellyDollSilhouetteFaces = listOf(currentFace)
        val _ = harness.renderer.pendingRetiredJellyDollSilhouetteFaces.add(pendingFace)
        harness.renderer.neighborDrawn[neighborKey] = harness.drawnObject(listOf(neighborOnlyFace))

        harness.renderer.evictWireframeIndexBuffers()

        assertNull(pendingFace.wireframeTriangleIndices)
        assertNull(currentFace.wireframeTriangleIndices)
        assertNull(neighborOnlyFace.wireframeTriangleIndices)
        assertTrue("Wireframe index eviction must not destroy base face buffers", harness.destroyedFaces.isEmpty())
    }

    @Test
    fun filamentTeardownDestroyAllDeduplicatesCurrentAndPendingSilhouetteFaces() {
        val harness = createFilamentHarness()
        val oldFace = harness.face("old", wireframeTriangleIndices = null)
        val currentFace = harness.face("current", wireframeTriangleIndices = intArrayOf(0, 1, 2))

        harness.renderer.jellyDollSilhouetteFaces = listOf(currentFace)
        val _ = harness.renderer.pendingRetiredJellyDollSilhouetteFaces.add(oldFace)
        val _ = harness.renderer.pendingRetiredJellyDollSilhouetteFaces.add(currentFace)

        DeferredSharedBufferRetirement.destroyAll(
            current = harness.renderer.jellyDollSilhouetteFaces,
            pendingRetirement = harness.renderer.pendingRetiredJellyDollSilhouetteFaces,
            setCurrent = { harness.renderer.jellyDollSilhouetteFaces = it },
        ) { it.destroy(harness.engine) }

        assertNull(harness.renderer.jellyDollSilhouetteFaces)
        assertTrue(harness.renderer.pendingRetiredJellyDollSilhouetteFaces.isEmpty())
        assertEquals(2, harness.destroyedFaces.size)
        assertEquals(setOf("old", "current"), harness.destroyedFaces.toSet())
    }
}
