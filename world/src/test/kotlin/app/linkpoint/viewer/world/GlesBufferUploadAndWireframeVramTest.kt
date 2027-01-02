package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.DefaultGlesGeometryGlOps
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesGeometryBuilder
import app.linkpoint.viewer.world.gles.GlesGeometryGlOps
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesOwnedGeometryTracker
import app.linkpoint.viewer.world.gles.GlesParcelOverlayRenderer
import app.linkpoint.viewer.world.gles.GlesSplitSpecularCache
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.computeGpuMemoryBreakdown
import app.linkpoint.viewer.world.gles.evictWireframeBuffersAndIndices
import app.linkpoint.viewer.world.gles.reconcileWireframeGpuMemoryAccounting
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.WireframeEdgeIndexBuilder
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import sun.misc.Unsafe
import java.nio.ByteBuffer
import java.nio.ByteOrder

class GlesBufferUploadAndWireframeVramTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private class FakeGlesGeometryGlOps(
        private var nextBufferHandle: Int = 100,
        private var nextVaoHandle: Int = 500,
    ) : GlesGeometryGlOps {
        val generatedBuffers = ArrayList<Int>()
        val deletedBuffers = ArrayList<Int>()
        val deletedVaos = ArrayList<Int>()
        val boundTargets = HashMap<Int, Int>()
        val uploadedElementBytes = ArrayList<ByteArray>()
        val queuedErrors = ArrayDeque<Int>()
        var failBufferDataOnCall: Int = -1
        var failBufferDataError: Int = GLES20.GL_OUT_OF_MEMORY
        var failBufferDataSecondaryError: Int = GLES20.GL_NO_ERROR
        var failBufferSubDataOnCall: Int = -1
        var failBufferSubDataError: Int = GLES20.GL_OUT_OF_MEMORY
        var bufferDataCallCount: Int = 0
            private set
        var bufferSubDataCallCount: Int = 0
            private set
        var getErrorCallCount: Int = 0
            private set

        override fun glGenBuffer(): Int {
            val id = nextBufferHandle++
            val _ = generatedBuffers.add(id)
            return id
        }

        override fun glDeleteBuffer(bufferId: Int) {
            val _ = deletedBuffers.add(bufferId)
        }

        override fun glBindBuffer(target: Int, buffer: Int) {
            boundTargets[target] = buffer
        }

        override fun glBufferData(target: Int, size: Int, data: ByteBuffer?, usage: Int) {
            bufferDataCallCount++
            if (target == GLES20.GL_ELEMENT_ARRAY_BUFFER && data != null) {
                val dup = data.duplicate().order(ByteOrder.nativeOrder())
                val bytes = ByteArray(dup.remaining())
                val _ = dup.get(bytes)
                val _ = uploadedElementBytes.add(bytes)
            }
            if (bufferDataCallCount == failBufferDataOnCall) {
                queuedErrors.addLast(failBufferDataError)
                if (failBufferDataSecondaryError != GLES20.GL_NO_ERROR) {
                    queuedErrors.addLast(failBufferDataSecondaryError)
                }
            }
        }

        override fun glBufferSubData(target: Int, offset: Int, size: Int, data: ByteBuffer) {
            bufferSubDataCallCount++
            if (bufferSubDataCallCount == failBufferSubDataOnCall) {
                queuedErrors.addLast(failBufferSubDataError)
            }
        }

        override fun glGenVertexArray(): Int = nextVaoHandle++

        override fun glDeleteVertexArray(vaoId: Int) {
            val _ = deletedVaos.add(vaoId)
        }

        override fun glBindVertexArray(vao: Int) = Unit

        override fun glEnableVertexAttribArray(index: Int) = Unit

        override fun glVertexAttribPointer(
            index: Int,
            size: Int,
            type: Int,
            normalized: Boolean,
            stride: Int,
            offset: Int,
        ) = Unit

        override fun glGetError(): Int {
            getErrorCallCount++
            return queuedErrors.removeFirstOrNull() ?: GLES20.GL_NO_ERROR
        }
    }

    @After
    fun restoreDefaultGlOps() {
        GlesGeometryBuilder.glOps = DefaultGlesGeometryGlOps
        GlesGeometryBuilder.releaseScratchBuffers()
    }

    private fun simpleStaticFace(offsetX: Float = 0f): MeshFace = MeshFace(
        faceIndex = 0,
        positions = floatArrayOf(
            offsetX + 0f, 0f, 0f,
            offsetX + 1f, 0f, 0f,
            offsetX + 0f, 1f, 0f,
            offsetX + 1f, 1f, 0f,
        ),
        normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        ),
        uvs = floatArrayOf(
            0f,
            0f,
            1f,
            0f,
            0f,
            1f,
            1f,
            1f,
        ),
        indices = intArrayOf(0, 1, 2, 2, 1, 3),
    )

    private fun simpleRiggedFace(offsetX: Float = 0f): MeshFace = MeshFace(
        faceIndex = 0,
        positions = floatArrayOf(
            offsetX + 0f, 0f, 0f,
            offsetX + 1f, 0f, 0f,
            offsetX + 0f, 1f, 0f,
        ),
        normals = floatArrayOf(
            0f, 0f, 1f,
            0f, 0f, 1f,
            0f, 0f, 1f,
        ),
        uvs = floatArrayOf(
            0f,
            0f,
            1f,
            0f,
            0f,
            1f,
        ),
        indices = intArrayOf(0, 1, 2),
        skinJoints = intArrayOf(
            0, 0, 0, 0,
            1, 0, 0, 0,
            0, 1, 0, 0,
        ),
        skinWeights = floatArrayOf(
            1f, 0f, 0f, 0f,
            1f, 0f, 0f, 0f,
            0.5f, 0.5f, 0f, 0f,
        ),
    )

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe")
        field.isAccessible = true
        return field.get(null) as Unsafe
    }

    private fun setField(target: Any, name: String, value: Any?) {
        var cls: Class<*>? = target.javaClass
        while (cls != null) {
            try {
                val field = cls.getDeclaredField(name)
                field.isAccessible = true
                field.set(target, value)
                return
            } catch (_: NoSuchFieldException) {
                cls = cls.superclass
            }
        }
        throw NoSuchFieldException("$name on ${target.javaClass.name}")
    }

    // ---- 1. Checked GLES buffer uploads ---------------------------------------------------------

    @Test
    fun createBufferDrainsStaleErrorsAndDeletesHandleOnGlOutOfMemory() {
        val fakeGl = FakeGlesGeometryGlOps(nextBufferHandle = 10)
        GlesGeometryBuilder.glOps = fakeGl
        val pool = NativeBufferPool()

        // Stale errors queued before upload must be drained so a clean upload succeeds.
        fakeGl.queuedErrors.addLast(GLES20.GL_INVALID_ENUM)
        fakeGl.queuedErrors.addLast(GLES20.GL_INVALID_VALUE)
        val okBuf = GlesGeometryBuilder.uploadStatic(
            face = simpleStaticFace(),
            isEs3 = false,
            scratchPool = pool,
        )
        assertNotNull("Stale GL errors must not fail a valid upload", okBuf)
        assertEquals(10, okBuf!!.vbo)
        assertEquals(11, okBuf.ibo)
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ARRAY_BUFFER])
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ELEMENT_ARRAY_BUFFER])
        assertTrue("Stale errors must be fully drained", fakeGl.queuedErrors.isEmpty())

        // GL_OUT_OF_MEMORY on VBO upload deletes the VBO handle, drains residual errors, and returns null.
        fakeGl.failBufferDataOnCall = fakeGl.bufferDataCallCount + 1
        fakeGl.failBufferDataError = GLES20.GL_OUT_OF_MEMORY
        fakeGl.failBufferDataSecondaryError = GLES20.GL_INVALID_OPERATION
        val failedVbo = GlesGeometryBuilder.uploadStatic(
            face = simpleStaticFace(),
            isEs3 = false,
            scratchPool = pool,
        )
        assertNull("VBO GL_OUT_OF_MEMORY must return null", failedVbo)
        assertEquals(listOf(12), fakeGl.deletedBuffers)
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ARRAY_BUFFER])
        assertTrue("Residual errors must be drained after failure", fakeGl.queuedErrors.isEmpty())

        // GL_OUT_OF_MEMORY on IBO upload deletes BOTH the failed IBO and the already-created VBO.
        fakeGl.failBufferDataOnCall = fakeGl.bufferDataCallCount + 2
        fakeGl.failBufferDataSecondaryError = GLES20.GL_NO_ERROR
        val failedIbo = GlesGeometryBuilder.uploadStatic(
            face = simpleStaticFace(),
            isEs3 = false,
            scratchPool = pool,
        )
        assertNull("IBO GL_OUT_OF_MEMORY must return null", failedIbo)
        assertEquals(listOf(12, 14, 13), fakeGl.deletedBuffers)
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ELEMENT_ARRAY_BUFFER])
    }

    @Test
    fun updateRiggedAndStaticVerticesCheckGlErrorsAndPreserveBoundsOnFailure() {
        val fakeGl = FakeGlesGeometryGlOps(nextBufferHandle = 50)
        GlesGeometryBuilder.glOps = fakeGl
        val pool = NativeBufferPool()

        val initialCenter = Vec3(1f, 2f, 3f)
        val initialHalf = Vec3(0.5f, 0.5f, 0.5f)
        val riggedBuf = GlesMeshBuffer(
            vbo = 50,
            ibo = 51,
            indexCount = 3,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 3,
            faceIndex = 0,
            isRigged = true,
            boundsCenter = initialCenter,
            boundsHalfExtents = initialHalf,
        )
        val staticBuf = GlesMeshBuffer(
            vbo = 52,
            ibo = 53,
            indexCount = 6,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 4,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = initialCenter,
            boundsHalfExtents = initialHalf,
        )

        // 1. updateRiggedVertices fails on glBufferSubData -> returns false, unbinds 0, preserves bounds.
        fakeGl.failBufferSubDataOnCall = fakeGl.bufferSubDataCallCount + 1
        assertFalse(
            GlesGeometryBuilder.updateRiggedVertices(
                buffer = riggedBuf,
                face = simpleRiggedFace(offsetX = 10f),
                maxBoneIndex = 2,
                scratchPool = pool,
            ),
        )
        assertEquals(initialCenter, riggedBuf.boundsCenter)
        assertEquals(initialHalf, riggedBuf.boundsHalfExtents)
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ARRAY_BUFFER])
        assertTrue(fakeGl.queuedErrors.isEmpty())

        // 2. updateRiggedVertices with stale queued error succeeds and updates bounds.
        fakeGl.failBufferSubDataOnCall = -1
        fakeGl.queuedErrors.addLast(GLES20.GL_INVALID_OPERATION)
        assertTrue(
            GlesGeometryBuilder.updateRiggedVertices(
                buffer = riggedBuf,
                face = simpleRiggedFace(offsetX = 10f),
                maxBoneIndex = 2,
                scratchPool = pool,
            ),
        )
        assertNotEquals(initialCenter, riggedBuf.boundsCenter)
        assertTrue(fakeGl.queuedErrors.isEmpty())

        // 3. updateStaticVertices(MeshFace) fails on orphan glBufferData -> returns false, preserves bounds.
        fakeGl.failBufferDataOnCall = fakeGl.bufferDataCallCount + 1
        assertFalse(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = staticBuf,
                face = simpleStaticFace(offsetX = 20f),
                scratchPool = pool,
            ),
        )
        assertEquals(initialCenter, staticBuf.boundsCenter)
        assertEquals(initialHalf, staticBuf.boundsHalfExtents)
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ARRAY_BUFFER])

        // 4. updateStaticVertices(MeshFace) succeeds after draining stale error and updates bounds.
        fakeGl.failBufferDataOnCall = -1
        fakeGl.queuedErrors.addLast(GLES20.GL_INVALID_VALUE)
        assertTrue(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = staticBuf,
                face = simpleStaticFace(offsetX = 20f),
                scratchPool = pool,
            ),
        )
        assertNotEquals(initialCenter, staticBuf.boundsCenter)

        // 5. Raw-array updateStaticVertices overload preserves bounds on failure, updates bounds on success,
        //    and reuses Vec3 instances when bounds are unchanged.
        val face = simpleStaticFace(offsetX = 30f)
        val outBounds = FloatArray(6)
        val centerBeforeRaw = staticBuf.boundsCenter
        val halfBeforeRaw = staticBuf.boundsHalfExtents
        fakeGl.failBufferSubDataOnCall = fakeGl.bufferSubDataCallCount + 1
        assertFalse(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = staticBuf,
                vertexCount = face.vertexCount,
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                outBoundsMinMax = outBounds,
                scratchPool = pool,
            ),
        )
        assertEquals(centerBeforeRaw, staticBuf.boundsCenter)
        assertEquals(halfBeforeRaw, staticBuf.boundsHalfExtents)
        assertEquals(0, fakeGl.boundTargets[GLES20.GL_ARRAY_BUFFER])

        fakeGl.failBufferSubDataOnCall = -1
        fakeGl.queuedErrors.addLast(GLES20.GL_INVALID_ENUM)
        assertTrue(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = staticBuf,
                vertexCount = face.vertexCount,
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                outBoundsMinMax = outBounds,
                scratchPool = pool,
            ),
        )
        val expectedRawCenter = Vec3(
            (outBounds[0] + outBounds[3]) * 0.5f,
            (outBounds[1] + outBounds[4]) * 0.5f,
            (outBounds[2] + outBounds[5]) * 0.5f,
        )
        val expectedRawHalf = Vec3(
            ((outBounds[3] - outBounds[0]) * 0.5f).coerceAtLeast(1e-4f),
            ((outBounds[4] - outBounds[1]) * 0.5f).coerceAtLeast(1e-4f),
            ((outBounds[5] - outBounds[2]) * 0.5f).coerceAtLeast(1e-4f),
        )
        assertEquals(expectedRawCenter, staticBuf.boundsCenter)
        assertEquals(expectedRawHalf, staticBuf.boundsHalfExtents)
        assertTrue(fakeGl.queuedErrors.isEmpty())

        // Re-uploading unchanged bounds keeps the same Vec3 references without reallocating.
        val updatedCenterRef = staticBuf.boundsCenter
        val updatedHalfRef = staticBuf.boundsHalfExtents
        assertTrue(
            GlesGeometryBuilder.updateStaticVertices(
                buffer = staticBuf,
                vertexCount = face.vertexCount,
                positions = face.positions,
                normals = face.normals,
                uvs = face.uvs,
                outBoundsMinMax = outBounds,
                scratchPool = pool,
            ),
        )
        assertSame(updatedCenterRef, staticBuf.boundsCenter)
        assertSame(updatedHalfRef, staticBuf.boundsHalfExtents)
    }

    // ---- 2. Scratch-staged wireframe index creation ---------------------------------------------

    @Test
    fun ensureWireframeBuffersStagesIndicesThroughScratchPoolForUshortAndUintAndHandlesUploadFailure() {
        val fakeGl = FakeGlesGeometryGlOps(nextBufferHandle = 200, nextVaoHandle = 600)
        GlesGeometryBuilder.glOps = fakeGl
        GlesGeometryBuilder.releaseScratchBuffers()

        val quadIndices = intArrayOf(0, 1, 2, 2, 1, 3) // 5 unique edges = 10 line indices
        val ushortBuf = GlesMeshBuffer(
            vbo = 1,
            ibo = 2,
            indexCount = quadIndices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 4,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(1f, 1f, 1f),
            vao = 3,
            wireframeTriangleIndices = quadIndices,
        )
        val uintBuf = GlesMeshBuffer(
            vbo = 4,
            ibo = 5,
            indexCount = quadIndices.size,
            indexType = GLES20.GL_UNSIGNED_INT,
            vertexCount = 4,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(1f, 1f, 1f),
            vao = 6,
            wireframeTriangleIndices = quadIndices,
        )

        val missesBefore = GlesGeometryBuilder.defaultScratchPool.missCount
        val hitsBefore = GlesGeometryBuilder.defaultScratchPool.hitCount

        // First call acquires from defaultScratchPool (miss) and releases the slab back into the pool.
        assertTrue(ushortBuf.ensureWireframeBuffers(isEs3 = true))
        assertEquals(200, ushortBuf.wireframeIbo)
        assertEquals(600, ushortBuf.wireframeVao)
        assertEquals(10, ushortBuf.wireframeIndexCount)
        assertEquals(20L, ushortBuf.wireframeGpuBytes())
        assertEquals(missesBefore + 1L, GlesGeometryBuilder.defaultScratchPool.missCount)
        assertTrue(GlesGeometryBuilder.scratchPoolPooledBytes >= 4096L)
        assertEquals(20, fakeGl.uploadedElementBytes[0].size)

        // Second call reuses the retained slab from defaultScratchPool (hit) for GL_UNSIGNED_INT.
        assertTrue(uintBuf.ensureWireframeBuffers(isEs3 = false))
        assertEquals(201, uintBuf.wireframeIbo)
        assertEquals(0, uintBuf.wireframeVao)
        assertEquals(10, uintBuf.wireframeIndexCount)
        assertEquals(40L, uintBuf.wireframeGpuBytes())
        assertEquals(hitsBefore + 1L, GlesGeometryBuilder.defaultScratchPool.hitCount)
        assertEquals(40, fakeGl.uploadedElementBytes[1].size)

        // Upload failure during wireframe IBO creation deletes the handle, leaves wireframe state clean,
        // does not bump wireframeGpuBytesRevision, and still returns the scratch buffer to the pool.
        val customPool = NativeBufferPool()
        val failingBuf = GlesMeshBuffer(
            vbo = 7,
            ibo = 8,
            indexCount = quadIndices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 4,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(1f, 1f, 1f),
            wireframeTriangleIndices = quadIndices,
        )
        val revBeforeFailure = GlesGeometryBuilder.wireframeGpuBytesRevision
        fakeGl.failBufferDataOnCall = fakeGl.bufferDataCallCount + 1
        assertFalse(failingBuf.ensureWireframeBuffers(isEs3 = false, scratchPool = customPool))
        assertEquals(0, failingBuf.wireframeIbo)
        assertEquals(0, failingBuf.wireframeIndexCount)
        assertEquals(0L, failingBuf.wireframeGpuBytes())
        assertEquals(revBeforeFailure, GlesGeometryBuilder.wireframeGpuBytesRevision)
        assertTrue("Failed wireframe IBO handle must be deleted", 202 in fakeGl.deletedBuffers)
        assertTrue("Scratch buffer must be returned even on GL upload failure", customPool.pooledBytes >= 4096L)
    }

    // ---- 3. Live wireframe VRAM accounting & eviction reconciliation ----------------------------

    @Test
    fun boundedGpuGeometryCacheReconcilesWireframeDeltasAndTriggersEvictToLimits() {
        val fakeGl = FakeGlesGeometryGlOps(nextBufferHandle = 300)
        GlesGeometryBuilder.glOps = fakeGl
        val box = WireframeEdgeIndexBuilder.buildUnitBoxFace()

        fun makeBuffer(vbo: Int, ibo: Int): GlesMeshBuffer = GlesMeshBuffer(
            vbo = vbo,
            ibo = ibo,
            indexCount = box.indices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = box.vertexCount,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            wireframeTriangleIndices = box.indices.copyOf(),
        )

        val bufA = makeBuffer(1, 2)
        val bufB = makeBuffer(3, 4)
        val baseBytes = bufA.estimatedGpuBytes() // 8 * 32 + 36 * 2 = 328 bytes
        val expectedWireBytes = WireframeEdgeIndexBuilder.buildLineIndices(box.indices, box.vertexCount).size * 2L
        assertTrue(expectedWireBytes > 0L)

        // Cap fits both base buffers (2 * baseBytes), but NOT both once bufB adds wireframe IBO bytes.
        val evictedKeys = ArrayList<String>()
        val cache = BoundedGpuGeometryCache<String, GlesMeshBuffer>(
            maxEntries = 8,
            maxEstimatedBytes = baseBytes * 2L,
            onEvictKey = { evictedKeys += it },
            estimateFaceBytes = GlesMeshBuffer::estimatedGpuBytes,
        )
        cache["a"] = listOf(bufA)
        cache["b"] = listOf(bufB)
        assertEquals(baseBytes * 2L, cache.totalEstimatedBytes)
        assertTrue(evictedKeys.isEmpty())

        // Lazily allocate wireframe IBO on bufB -> total grows past maxEstimatedBytes.
        assertTrue(bufB.ensureWireframeBuffers(isEs3 = false))
        assertEquals(baseBytes + expectedWireBytes, bufB.estimatedGpuBytes())

        // Live reconciliation updates entry/total bytes and runs evictToLimits, evicting eldest "a".
        val netDelta = cache.reconcileEstimatedBytes(evictOverflow = true)
        assertEquals(listOf("a"), evictedKeys)
        assertNull(cache["a"])
        assertNotNull(cache["b"])
        assertEquals(baseBytes + expectedWireBytes, cache.totalEstimatedBytes)
        assertEquals((baseBytes + expectedWireBytes) - (baseBytes * 2L), netDelta)
        assertEquals(1, cache.pendingRetirementCount)

        // Destroying bufB's wireframe buffer and reconciling drops totalEstimatedBytes back to baseBytes.
        bufB.destroyWireframeBuffers()
        val reclaimDelta = cache.reconcileEstimatedBytes(evictOverflow = false)
        assertEquals(-expectedWireBytes, reclaimDelta)
        assertEquals(baseBytes, cache.totalEstimatedBytes)
    }

    @Test
    fun glesOwnedGeometryTrackerReconcilesWireframeDeltasWithoutDriftOnRemoval() {
        val fakeGl = FakeGlesGeometryGlOps(nextBufferHandle = 400)
        GlesGeometryBuilder.glOps = fakeGl
        val box = WireframeEdgeIndexBuilder.buildUnitBoxFace()
        val expectedWireBytes = WireframeEdgeIndexBuilder.buildLineIndices(box.indices, box.vertexCount).size * 2L

        fun makeBuffer(vbo: Int, ibo: Int): GlesMeshBuffer = GlesMeshBuffer(
            vbo = vbo,
            ibo = ibo,
            indexCount = box.indices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = box.vertexCount,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            wireframeTriangleIndices = box.indices.copyOf(),
        )

        val sharedFace = makeBuffer(1, 2)
        val ownedFace = makeBuffer(3, 4)
        val baseBytes = ownedFace.estimatedGpuBytes()
        val splitAvatar = GlesDrawnObject(
            localId = 42L,
            signature = 1,
            faces = listOf(sharedFace, ownedFace),
            apps = listOf(null, null),
            ownsFaces = false,
            ownedFaces = booleanArrayOf(false, true),
        )

        val tracker = GlesOwnedGeometryTracker()
        tracker.onReplace(null, splitAvatar)
        assertEquals(baseBytes, tracker.totalBytes)

        // Wireframe on sharedFace must NOT affect owned geometry bytes; wireframe on ownedFace MUST.
        assertTrue(sharedFace.ensureWireframeBuffers(isEs3 = false))
        assertEquals(0L, tracker.reconcile(listOf(splitAvatar)))
        assertEquals(baseBytes, tracker.totalBytes)

        assertTrue(ownedFace.ensureWireframeBuffers(isEs3 = false))
        assertEquals(expectedWireBytes, tracker.reconcile(listOf(splitAvatar)))
        assertEquals(baseBytes + expectedWireBytes, tracker.totalBytes)

        // Destroying wireframe and reconciling returns tracker to baseBytes.
        ownedFace.destroyWireframeBuffers()
        assertEquals(-expectedWireBytes, tracker.reconcile(listOf(splitAvatar)))
        assertEquals(baseBytes, tracker.totalBytes)

        // Even if an owned object grows wireframe IBO and is removed BEFORE reconcile, tracker does not drift.
        val otherOwned = GlesDrawnObject(
            localId = 43L,
            signature = 2,
            faces = listOf(makeBuffer(5, 6)),
            apps = listOf(null),
            ownsFaces = true,
        )
        tracker.onReplace(null, otherOwned)
        assertEquals(baseBytes * 2L, tracker.totalBytes)
        assertTrue(otherOwned.faces[0].ensureWireframeBuffers(isEs3 = false))
        tracker.onRemove(otherOwned)
        assertEquals("Removing before reconcile must subtract exact previously tracked bytes", baseBytes, tracker.totalBytes)
        tracker.onRemove(splitAvatar)
        assertEquals(0L, tracker.totalBytes)
    }

    @Test
    fun glesWorldRendererComputeGpuMemoryBreakdownAndEvictWireframeReconcileLive() {
        val fakeGl = FakeGlesGeometryGlOps(nextBufferHandle = 700, nextVaoHandle = 800)
        GlesGeometryBuilder.glOps = fakeGl
        val box = WireframeEdgeIndexBuilder.buildUnitBoxFace()
        val expectedWireBytes = WireframeEdgeIndexBuilder.buildLineIndices(box.indices, box.vertexCount).size * 2L

        val sharedPrimBuf = GlesMeshBuffer(
            vbo = 10,
            ibo = 11,
            indexCount = box.indices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = box.vertexCount,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            vao = 12,
            wireframeTriangleIndices = box.indices.copyOf(),
        )
        val ownedFlexBuf = GlesMeshBuffer(
            vbo = 20,
            ibo = 21,
            indexCount = box.indices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = box.vertexCount,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            vao = 22,
            wireframeTriangleIndices = box.indices.copyOf(),
        )
        val baseSingleBytes = sharedPrimBuf.estimatedGpuBytes()

        val primCache = BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() }
        primCache["prim-key"] = listOf(sharedPrimBuf)

        val ownedTracker = GlesOwnedGeometryTracker()
        val ownedObj = GlesDrawnObject(
            localId = 100L,
            signature = 1,
            faces = listOf(ownedFlexBuf),
            apps = listOf(null),
            ownsFaces = true,
        )
        val sharedObj = GlesDrawnObject(
            localId = 101L,
            signature = 2,
            faces = listOf(sharedPrimBuf),
            apps = listOf(null),
            ownsFaces = false,
        )
        ownedTracker.onReplace(null, ownedObj)
        ownedTracker.onReplace(null, sharedObj)

        val drawn = HashMap<Long, GlesDrawnObject>().apply {
            put(ownedObj.localId, ownedObj)
            put(sharedObj.localId, sharedObj)
        }

        val renderer = unsafeInstance().allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
        setField(renderer, "destroyed", false)
        setField(renderer, "textures", null)
        setField(renderer, "legacyBumpCache", GlesLegacyBumpCache())
        setField(renderer, "splitSpecularGpuCache", GlesSplitSpecularCache())
        setField(renderer, "skyIblManager", null)
        setField(renderer, "envPasses", null)
        setField(renderer, "primCache", primCache)
        setField(renderer, "foliageCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "meshCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "riggedMeshCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "sculptCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(renderer, "ownedDrawnGeometryTracker", ownedTracker)
        setField(renderer, "waterPrimRenderer", GlesWaterPrimRenderer())
        setField(renderer, "parcelOverlayRenderer", GlesParcelOverlayRenderer())
        setField(renderer, "physicsOverlayRenderer", null)
        setField(renderer, "renderMetadataOverlayRenderer", null)
        setField(renderer, "hudPass", null)
        setField(renderer, "postBloomPass", null)
        setField(renderer, "waterReflectionPass", null)
        setField(renderer, "localProbeCapturePass", null)
        setField(renderer, "planarMirrorPass", null)
        setField(renderer, "drawn", drawn)
        setField(renderer, "neighborDrawn", HashMap<Any, GlesDrawnObject>())
        setField(renderer, "gpuMemoryBreakdown", GpuMemoryBreakdown())

        // Baseline: 2 base buffers (1 shared in primCache + 1 owned in drawn).
        val before = renderer.computeGpuMemoryBreakdown(GpuMemoryBreakdown())
        assertEquals(baseSingleBytes * 2L, before.geometryBytes)

        // Build wireframe buffers lazily on both shared and owned meshes.
        assertTrue(sharedPrimBuf.ensureWireframeBuffers(isEs3 = true))
        assertTrue(ownedFlexBuf.ensureWireframeBuffers(isEs3 = true))

        // computeGpuMemoryBreakdown() reconciles wireframe byte deltas live.
        val withWireframe = renderer.computeGpuMemoryBreakdown(GpuMemoryBreakdown())
        assertEquals(baseSingleBytes * 2L + expectedWireBytes * 2L, withWireframe.geometryBytes)
        assertEquals(baseSingleBytes + expectedWireBytes, primCache.totalEstimatedBytes)
        assertEquals(baseSingleBytes + expectedWireBytes, ownedTracker.totalBytes)

        // Calling evictWireframeBuffersAndIndices() destroys both wireframe IBOs/VAOs and reconciles VRAM back.
        renderer.evictWireframeBuffersAndIndices()
        assertEquals(0, sharedPrimBuf.wireframeIbo)
        assertEquals(0, sharedPrimBuf.wireframeVao)
        assertEquals(0, ownedFlexBuf.wireframeIbo)
        assertEquals(0, ownedFlexBuf.wireframeVao)
        assertTrue(700 in fakeGl.deletedBuffers && 701 in fakeGl.deletedBuffers)
        assertTrue(800 in fakeGl.deletedVaos && 801 in fakeGl.deletedVaos)
        assertEquals(baseSingleBytes, primCache.totalEstimatedBytes)
        assertEquals(baseSingleBytes, ownedTracker.totalBytes)

        val afterEvict = renderer.computeGpuMemoryBreakdown(GpuMemoryBreakdown())
        assertEquals(baseSingleBytes * 2L, afterEvict.geometryBytes)

        // Verify evictOverflow = true path enforces cache byte limits when wireframe pushes over cap.
        primCache.updateLimits(newMaxEntries = 8, newMaxEstimatedBytes = baseSingleBytes * 2L)
        val idleBuf = GlesMeshBuffer(
            vbo = 30,
            ibo = 31,
            indexCount = box.indices.size,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = box.vertexCount,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3(0.5f, 0.5f, 0.5f),
            wireframeTriangleIndices = box.indices.copyOf(),
        )
        sharedPrimBuf.wireframeTriangleIndices = box.indices.copyOf()
        primCache["idle-key"] = listOf(idleBuf)
        assertNotNull(primCache["prim-key"])
        assertTrue(sharedPrimBuf.ensureWireframeBuffers(isEs3 = false))
        renderer.reconcileWireframeGpuMemoryAccounting(evictOverflow = true)
        assertNull("Idle entry should be evicted when wireframe IBOs push cache over byte cap", primCache["idle-key"])
        assertEquals(0, primCache.pendingRetirementCount)
        assertTrue("Detached idle buffer should be swept and destroyed", 30 in fakeGl.deletedBuffers)
    }
}
