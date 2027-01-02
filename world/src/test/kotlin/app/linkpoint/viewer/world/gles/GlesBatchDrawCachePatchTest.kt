package app.linkpoint.viewer.world.gles

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.viewer.world.shared.RegionObjectKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin JVM unit tests for batched GLES draw-cache patching ([RetainedGlesDrawCache.replaceObjectsBatch]),
 * batched scratch splicing ([spliceObjectsBatchInScratch]), and [RegionObjectKeyLookup].
 */
class GlesBatchDrawCachePatchTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private companion object {
        const val ROOT_HANDLE = 0L
        const val NEIGHBOR_EAST_HANDLE = 0x0000_0100_0000_0100L
        const val NEIGHBOR_NORTH_HANDLE = 0x0000_0100_0000_0200L
        const val WHITE_TEX = 1
    }

    private fun drawItem(
        localId: Long,
        regionHandle: Long = ROOT_HANDLE,
        mesh: String = "mesh_${regionHandle}_$localId",
        textureGlId: Int = WHITE_TEX,
        normalTexGlId: Int = 0,
        isTransparent: Boolean = false,
        transmissionFactor: Float = 0f,
        distSq: Float = 16f,
        castShadows: Boolean = regionHandle == ROOT_HANDLE,
        diffuseTextureId: UUID? = null,
        colorR: Float = 1f,
    ): GlesDrawItem<String> = GlesDrawItem(
        localId = localId,
        mesh = mesh,
        modelMatrix = FloatArray(16).apply {
            this[0] = 1f
            this[5] = 1f
            this[10] = 1f
            this[15] = 1f
            this[12] = 10f
            this[13] = 10f
            this[14] = 25f
        },
        textureGlId = textureGlId,
        normalTexGlId = normalTexGlId,
        hasNormalMap = normalTexGlId != 0,
        colorR = colorR,
        colorG = 1f,
        colorB = 1f,
        colorA = if (isTransparent) 0.5f else 1f,
        isTransparent = isTransparent,
        distSq = distSq,
        isPbr = transmissionFactor > 0f || normalTexGlId != 0,
        transmissionFactor = transmissionFactor,
        diffuseTextureId = diffuseTextureId,
        castShadows = castShadows,
        regionHandle = regionHandle,
    )

    @Test
    fun replaceObjectsBatchHandlesRootAndNeighborCollisionsBucketTransitionsAndExactBatches() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val root1 = drawItem(localId = 1L, regionHandle = ROOT_HANDLE, mesh = "crate", textureGlId = 100, distSq = 10f)
        val root2 = drawItem(localId = 2L, regionHandle = ROOT_HANDLE, mesh = "crate", textureGlId = 100, distSq = 12f)
        val root3 = drawItem(localId = 3L, regionHandle = ROOT_HANDLE, mesh = "window", textureGlId = 101, distSq = 25f)
        val root4 = drawItem(localId = 4L, regionHandle = ROOT_HANDLE, mesh = "glass", textureGlId = 102, isTransparent = true, distSq = 16f)
        val root5 = drawItem(localId = 5L, regionHandle = ROOT_HANDLE, mesh = "hidden", textureGlId = 103, distSq = 30f)
        val east1 = drawItem(localId = 1L, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_wall", textureGlId = 104, distSq = 40f)
        val east2 = drawItem(localId = 2L, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_glass", textureGlId = 105, transmissionFactor = 0.7f, distSq = 35f)
        val north1 = drawItem(localId = 1L, regionHandle = NEIGHBOR_NORTH_HANDLE, mesh = "north_wall", textureGlId = 106, distSq = 50f)

        val buckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(root1, root2, root3, root4, root5, east1, east2, north1)
        }
        assertEquals(1L, cache.rebuildCount)
        assertEquals(0L, cache.objectPatchCount)

        // Batch patch:
        // - root2: texture upgraded 100 -> 200 (stays opaque, splits instancing batch with root1)
        // - root3: moves opaque -> transparent (distSq = 25f, ahead of root4 at 16f)
        // - root4: moves transparent -> opaque
        // - root5: removed (empty replacement)
        // - east1: moves opaque -> transmissive (must NOT clobber root1 or north1)
        // - east2: texture upgraded 105 -> 205 (stays transmissive)
        val patchedRoot2 = root2.copy(textureGlId = 200, normalTexGlId = 201, hasNormalMap = true, isPbr = true)
        val patchedRoot3 = root3.copy(textureGlId = 202, isTransparent = true, colorA = 0.4f)
        val patchedRoot4 = root4.copy(textureGlId = 203, isTransparent = false, colorA = 1f)
        val patchedEast1 = east1.copy(textureGlId = 204, transmissionFactor = 0.85f, isPbr = true)
        val patchedEast2 = east2.copy(textureGlId = 205)

        val replacedKeys = setOf(
            RegionObjectKey(ROOT_HANDLE, 2L),
            RegionObjectKey(ROOT_HANDLE, 3L),
            RegionObjectKey(ROOT_HANDLE, 4L),
            RegionObjectKey(ROOT_HANDLE, 5L),
            RegionObjectKey(NEIGHBOR_EAST_HANDLE, 1L),
            RegionObjectKey(NEIGHBOR_EAST_HANDLE, 2L),
        )
        val replacementItems = listOf(
            patchedRoot2,
            patchedRoot3,
            patchedRoot4,
            patchedEast1,
            patchedEast2,
        )

        assertTrue(cache.replaceObjectsBatch(replacedKeys, replacementItems))
        assertEquals(6L, cache.objectPatchCount)
        assertEquals(1L, cache.rebuildCount)
        assertFalse(cache.isDirty)

        // Exact equivalence with a full planDrawLists pass.
        val expected = GlesDrawListPlanner.planDrawLists(
            listOf(root1, patchedRoot2, patchedRoot3, patchedRoot4, patchedEast1, patchedEast2, north1),
        )
        assertEquals(expected.opaque, buckets.opaque)
        assertEquals(expected.transmissive, buckets.transmissive)
        assertEquals(expected.transparent, buckets.transparent)
        assertEquals(expected.opaqueBatches, buckets.opaqueBatches)

        // Root1 and north1 were untouched despite east1 sharing localId=1L.
        assertEquals(root1, buckets.opaque.single { it.regionHandle == ROOT_HANDLE && it.localId == 1L })
        assertEquals(north1, buckets.opaque.single { it.regionHandle == NEIGHBOR_NORTH_HANDLE && it.localId == 1L })

        // Verify exact texture refcounts: removed handles unreferenced, shared/new handles referenced.
        assertTrue(cache.isTextureReferenced(100)) // still held by root1
        assertFalse(cache.isTextureReferenced(101))
        assertFalse(cache.isTextureReferenced(102))
        assertFalse(cache.isTextureReferenced(103))
        assertFalse(cache.isTextureReferenced(104))
        assertFalse(cache.isTextureReferenced(105))
        assertTrue(cache.isTextureReferenced(106)) // still held by north1
        assertTrue(cache.isTextureReferenced(200))
        assertTrue(cache.isTextureReferenced(201))
        assertTrue(cache.isTextureReferenced(202))
        assertTrue(cache.isTextureReferenced(203))
        assertTrue(cache.isTextureReferenced(204))
        assertTrue(cache.isTextureReferenced(205))

        // Evicting an unreferenced old texture is a clean no-op.
        cache.onBeforeDestroyTexture(oldGlId = 103, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertFalse(cache.isDirty)

        // Evicting a newly referenced texture marks dirty and clears it cleanly.
        cache.onBeforeDestroyTexture(oldGlId = 201, replacementGlId = null, whiteTextureId = WHITE_TEX)
        assertTrue(cache.isDirty)
        val afterEvictRoot2 = buckets.opaque.single { it.regionHandle == ROOT_HANDLE && it.localId == 2L }
        assertEquals(0, afterEvictRoot2.normalTexGlId)
        assertFalse(afterEvictRoot2.hasNormalMap)
    }

    @Test
    fun replaceObjectsBatchPreservesSingleKeyFastPathAndDirtyGuards() {
        val cache = RetainedGlesDrawCache<String>(cameraCellMeters = 1.0f)
        val item1 = drawItem(localId = 1L, mesh = "crate", textureGlId = WHITE_TEX)
        val item2 = drawItem(localId = 2L, mesh = "crate", textureGlId = WHITE_TEX)

        // Empty cache returns false.
        assertFalse(cache.replaceObjectsBatch(setOf(RegionObjectKey(ROOT_HANDLE, 1L)), listOf(item1)))

        val buckets = cache.getOrRebuild(1L, true, 0f, 0f, 0f, hasPendingTextures = false) {
            listOf(item1, item2)
        }

        // Empty batch on clean cache is a no-op returning true.
        assertTrue(cache.replaceObjectsBatch(emptySet(), emptyList()))
        assertEquals(0L, cache.objectPatchCount)

        // Single-key batch delegates to replaceObjectItems fast path.
        val patched2 = item2.copy(colorR = 0.25f)
        assertTrue(cache.replaceObjectsBatch(setOf(RegionObjectKey(ROOT_HANDLE, 2L)), listOf(patched2)))
        assertEquals(1L, cache.objectPatchCount)
        assertEquals(0.25f, buckets.opaque.single { it.localId == 2L }.colorR, 0f)
        assertEquals(1, buckets.opaqueBatches.size)
        assertTrue(buckets.opaqueBatches[0].isInstanced)

        // Dirty cache returns false without mutating buckets.
        cache.invalidate()
        assertFalse(cache.replaceObjectsBatch(setOf(RegionObjectKey(ROOT_HANDLE, 1L)), emptyList()))
        assertEquals(2, buckets.opaque.size)
    }

    @Test
    fun spliceObjectsBatchInScratchCompactsMultipleRegionsInOnePass() {
        val root1 = drawItem(localId = 1L, regionHandle = ROOT_HANDLE, mesh = "root_1", textureGlId = 10)
        val root2a = drawItem(localId = 2L, regionHandle = ROOT_HANDLE, mesh = "root_2a", textureGlId = WHITE_TEX)
        val root2b = drawItem(localId = 2L, regionHandle = ROOT_HANDLE, mesh = "root_2b", textureGlId = WHITE_TEX)
        val east1 = drawItem(localId = 1L, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_1", textureGlId = WHITE_TEX)
        val east2 = drawItem(localId = 2L, regionHandle = NEIGHBOR_EAST_HANDLE, mesh = "east_2", textureGlId = 20)
        val north1 = drawItem(localId = 1L, regionHandle = NEIGHBOR_NORTH_HANDLE, mesh = "north_1", textureGlId = 30)

        val scratch = mutableListOf(root1, root2a, root2b, east1, east2, north1)
        val patchedRoot2 = root2a.copy(mesh = "root_2_new", textureGlId = 200)
        val patchedEast1 = east1.copy(mesh = "east_1_new", textureGlId = 201)

        spliceObjectsBatchInScratch(
            scratchItems = scratch,
            replacedKeys = setOf(
                RegionObjectKey(ROOT_HANDLE, 2L),
                RegionObjectKey(NEIGHBOR_EAST_HANDLE, 1L),
                RegionObjectKey(NEIGHBOR_EAST_HANDLE, 2L), // removed
            ),
            newItems = listOf(patchedRoot2, patchedEast1),
        )

        assertEquals(listOf(root1, north1, patchedRoot2, patchedEast1), scratch)

        // Single-key delegation works identically.
        val patchedNorth1 = north1.copy(textureGlId = 301)
        spliceObjectsBatchInScratch(
            scratchItems = scratch,
            replacedKeys = setOf(RegionObjectKey(NEIGHBOR_NORTH_HANDLE, 1L)),
            newItems = listOf(patchedNorth1),
        )
        assertEquals(listOf(root1, patchedRoot2, patchedEast1, patchedNorth1), scratch)
    }

    @Test
    fun regionObjectKeyLookupHandlesResizingAndGenerationResets() {
        val lookup = RegionObjectKeyLookup(initialCapacity = 16)
        val firstBatch = (1L..40L).map { RegionObjectKey(if (it % 2L == 0L) ROOT_HANDLE else NEIGHBOR_EAST_HANDLE, it) }.toSet()
        lookup.populate(firstBatch)
        for (key in firstBatch) {
            assertTrue("Expected $key to be present", lookup.contains(key.regionHandle, key.localId))
        }
        assertFalse(lookup.contains(NEIGHBOR_NORTH_HANDLE, 1L))
        assertFalse(lookup.contains(ROOT_HANDLE, 1L))

        val secondBatch = setOf(RegionObjectKey(NEIGHBOR_NORTH_HANDLE, 99L))
        lookup.populate(secondBatch)
        assertTrue(lookup.contains(NEIGHBOR_NORTH_HANDLE, 99L))
        for (key in firstBatch) {
            assertFalse("Stale $key must not match after repopulate", lookup.contains(key.regionHandle, key.localId))
        }
    }
}
