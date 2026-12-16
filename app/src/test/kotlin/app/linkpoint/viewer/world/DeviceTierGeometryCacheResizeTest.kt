package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.viewer.MemoryBudgetProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DeviceTierGeometryCacheResizeTest {

    private companion object {
        const val MIB: Long = 1024L * 1024L
        const val GIB: Long = 1024L * 1024L * 1024L
    }

    private class FakeGpuGeometry(val estimatedBytes: Long) {
        var destroyed: Boolean = false
    }

    @Test
    fun `drainPendingDeviceTier flow shrinks all four GPU geometry caches while preserving active entries`() {
        val standardBudget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 6L * GIB,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(72L * MIB, standardBudget.totalGpuGeometryCacheBytes)

        val primCache = BoundedGpuGeometryCache<Int, FakeGpuGeometry>(
            maxEntries = standardBudget.gpuPrimCacheEntries,
            maxEstimatedBytes = standardBudget.gpuPrimCacheBytes,
            estimateFaceBytes = FakeGpuGeometry::estimatedBytes,
        )
        val meshCache = BoundedGpuGeometryCache<Int, FakeGpuGeometry>(
            maxEntries = standardBudget.gpuMeshCacheEntries,
            maxEstimatedBytes = standardBudget.gpuMeshCacheBytes,
            estimateFaceBytes = FakeGpuGeometry::estimatedBytes,
        )
        val riggedMeshCache = BoundedGpuGeometryCache<Int, FakeGpuGeometry>(
            maxEntries = standardBudget.gpuRiggedMeshCacheEntries,
            maxEstimatedBytes = standardBudget.gpuRiggedMeshCacheBytes,
            estimateFaceBytes = FakeGpuGeometry::estimatedBytes,
        )
        val sculptCache = BoundedGpuGeometryCache<Int, FakeGpuGeometry>(
            maxEntries = standardBudget.gpuSculptCacheEntries,
            maxEstimatedBytes = standardBudget.gpuSculptCacheBytes,
            estimateFaceBytes = FakeGpuGeometry::estimatedBytes,
        )

        val activePrim = FakeGpuGeometry(256L * 1024L)
        val activeMesh = FakeGpuGeometry(512L * 1024L)
        val activeRigged = FakeGpuGeometry(512L * 1024L)
        val activeSculpt = FakeGpuGeometry(256L * 1024L)
        val idlePrims = ArrayList<FakeGpuGeometry>()
        val idleMeshes = ArrayList<FakeGpuGeometry>()
        val idleRigged = ArrayList<FakeGpuGeometry>()
        val idleSculpts = ArrayList<FakeGpuGeometry>()

        // Populate all four caches near their STANDARD ceilings, with key 0 holding the active entries.
        primCache.put(0, listOf(activePrim))
        meshCache.put(0, listOf(activeMesh))
        riggedMeshCache.put(0, listOf(activeRigged))
        sculptCache.put(0, listOf(activeSculpt))
        for (i in 1..30) {
            val p = FakeGpuGeometry(256L * 1024L)
            val m = FakeGpuGeometry(1024L * 1024L)
            val r = FakeGpuGeometry(768L * 1024L)
            val s = FakeGpuGeometry(256L * 1024L)
            idlePrims += p
            idleMeshes += m
            idleRigged += r
            idleSculpts += s
            primCache.put(i, listOf(p))
            meshCache.put(i, listOf(m))
            riggedMeshCache.put(i, listOf(r))
            sculptCache.put(i, listOf(s))
        }

        // Simulate PendingDeviceTierSignal delivery on the render/GL thread.
        val pendingTier = PendingDeviceTierSignal()
        pendingTier.request(DeviceTier.CONSTRAINED)
        val nextTier = pendingTier.consume()
        assertNotNull(nextTier)
        assertEquals(DeviceTier.CONSTRAINED, nextTier)

        val activeSet = setOf(activePrim, activeMesh, activeRigged, activeSculpt)
        val constrainedBudget = recomputeMemoryBudgetForDeviceTier(standardBudget, nextTier!!)
        assertEquals(DeviceTier.CONSTRAINED, constrainedBudget.deviceTier)
        assertTrue(constrainedBudget.totalGpuGeometryCacheBytes < 72L * MIB)

        resizeAndSweepGpuGeometryCaches(
            budget = constrainedBudget,
            primCache = primCache,
            meshCache = meshCache,
            riggedMeshCache = riggedMeshCache,
            sculptCache = sculptCache,
            activeEntries = activeSet,
        ) { it.destroyed = true }

        // Entry and byte ceilings match the constrained budget across all four caches.
        assertEquals(constrainedBudget.gpuPrimCacheEntries, primCache.maxEntries)
        assertEquals(constrainedBudget.gpuPrimCacheBytes, primCache.maxEstimatedBytes)
        assertEquals(constrainedBudget.gpuMeshCacheEntries, meshCache.maxEntries)
        assertEquals(constrainedBudget.gpuMeshCacheBytes, meshCache.maxEstimatedBytes)
        assertEquals(constrainedBudget.gpuRiggedMeshCacheEntries, riggedMeshCache.maxEntries)
        assertEquals(constrainedBudget.gpuRiggedMeshCacheBytes, riggedMeshCache.maxEstimatedBytes)
        assertEquals(constrainedBudget.gpuSculptCacheEntries, sculptCache.maxEntries)
        assertEquals(constrainedBudget.gpuSculptCacheBytes, sculptCache.maxEstimatedBytes)

        assertTrue(primCache.totalEstimatedBytes <= constrainedBudget.gpuPrimCacheBytes)
        assertTrue(meshCache.totalEstimatedBytes <= constrainedBudget.gpuMeshCacheBytes)
        assertTrue(riggedMeshCache.totalEstimatedBytes <= constrainedBudget.gpuRiggedMeshCacheBytes)
        assertTrue(sculptCache.totalEstimatedBytes <= constrainedBudget.gpuSculptCacheBytes)

        // Idle entries beyond the constrained ceiling must be swept, while active entries stay alive.
        assertTrue("Idle prim entries must be destroyed on shrink", idlePrims.any { it.destroyed })
        assertTrue("Idle mesh entries must be destroyed on shrink", idleMeshes.any { it.destroyed })
        assertTrue("Idle rigged mesh entries must be destroyed on shrink", idleRigged.any { it.destroyed })
        assertTrue("Idle sculpt entries must be destroyed on shrink", idleSculpts.any { it.destroyed })

        assertFalse("Active prim geometry must remain alive", activePrim.destroyed)
        assertFalse("Active mesh geometry must remain alive", activeMesh.destroyed)
        assertFalse("Active rigged mesh geometry must remain alive", activeRigged.destroyed)
        assertFalse("Active sculpt geometry must remain alive", activeSculpt.destroyed)
    }

    @Test
    fun `recomputeMemoryBudgetForDeviceTier preserves vramBudgetMb while enforcing constrained ceilings`() {
        val persistedHighVramBudget = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * MIB,
            totalDeviceRamBytes = 8L * GIB,
            vramBudgetMb = 512,
            deviceTier = DeviceTier.STANDARD,
        )
        val downgraded = recomputeMemoryBudgetForDeviceTier(persistedHighVramBudget, DeviceTier.CONSTRAINED)

        assertEquals(512, downgraded.vramBudgetMb)
        assertEquals(DeviceTier.CONSTRAINED, downgraded.deviceTier)
        assertTrue(
            "Downgraded 8 GiB / 512 MiB VRAM budget must still drop GPU geometry cache below 72 MiB",
            downgraded.totalGpuGeometryCacheBytes < 72L * MIB,
        )

        val restored = recomputeMemoryBudgetForDeviceTier(downgraded, DeviceTier.STANDARD)
        assertEquals(512, restored.vramBudgetMb)
        assertEquals(DeviceTier.STANDARD, restored.deviceTier)
        assertEquals(72L * MIB, restored.totalGpuGeometryCacheBytes)
    }
}
