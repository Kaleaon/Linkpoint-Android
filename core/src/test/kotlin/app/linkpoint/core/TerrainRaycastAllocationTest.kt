package app.linkpoint.core

import app.linkpoint.core.scene.Ray3
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainPatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.management.ManagementFactory

class TerrainRaycastAllocationTest {
    private val ray = Ray3(origin = Vec3(8.25f, 8.75f, 50f), dir = Vec3(0f, 0f, -1f))

    @Test
    fun raycastSeesLatestPatchAfterEditsAndClearWithoutConsumingDirtyState() {
        val h = Heightmap()
        assertNull(h.raycast(ray))
        h.put(TerrainPatch(0, 0, FloatArray(256) { 20f }))
        assertEquals(20f, h.raycast(ray)!!.worldPoint.z, 1e-3f)
        assertTrue(h.isPatchDirty(0, 0))

        h.put(TerrainPatch(0, 0, FloatArray(256) { 30f }))
        assertEquals(30f, h.raycast(ray)!!.worldPoint.z, 1e-3f)
        assertTrue(h.isPatchDirty(0, 0))

        h.clear()
        assertNull(h.raycast(ray))
        h.put(TerrainPatch(0, 0, FloatArray(256) { 25f }))
        assertEquals(25f, h.raycast(ray)!!.worldPoint.z, 1e-3f)
    }

    @Test
    fun repeatedPointerRaycastsDoNotAllocateFullRegionSnapshots() {
        val bean = ManagementFactory.getThreadMXBean() as? com.sun.management.ThreadMXBean ?: return
        if (!bean.isThreadAllocatedMemorySupported) return
        if (!bean.isThreadAllocatedMemoryEnabled) {
            bean.isThreadAllocatedMemoryEnabled = true
        }

        val h = Heightmap()
        h.put(TerrainPatch(0, 0, FloatArray(256) { 20f }))
        var checksum = 0f
        repeat(128) {
            checksum += h.raycast(ray)!!.worldPoint.z
        }

        val tid = Thread.currentThread().threadId()
        val iterations = 128
        val before = bean.getThreadAllocatedBytes(tid)
        repeat(iterations) {
            checksum += h.raycast(ray)!!.worldPoint.z
        }
        val after = bean.getThreadAllocatedBytes(tid)
        assertEquals(20f * (128 + iterations), checksum, 0f)
        val bytesPerRay = (after - before) / iterations
        // Generous budget for finite vector/hit allocations and JIT noise, but no 256 KiB grid copy.
        assertTrue("Repeated terrain raycasts allocated ${bytesPerRay}B/ray", bytesPerRay < 32 * 1024L)
    }
}
