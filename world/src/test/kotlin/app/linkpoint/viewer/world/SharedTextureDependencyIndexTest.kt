package app.linkpoint.viewer.world

import app.linkpoint.core.TimedUnitTest
import app.linkpoint.viewer.world.gles.GlesPendingTextureIndex
import app.linkpoint.viewer.world.shared.RegionObjectKey
import app.linkpoint.viewer.world.shared.SharedTextureDependencyIndex
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale
import java.util.UUID

/**
 * Behavioral regression tests and before-and-after microbenchmark for [SharedTextureDependencyIndex],
 * [indexDrawnFaceTextureDependencies], and [drawnFacesNeedTextureRefresh].
 */
class SharedTextureDependencyIndexTest : TimedUnitTest() {

    private fun uuid(seq: Long): UUID = UUID(0x5445_5849_4E44_4558L, seq)

    @Test
    fun `GlesPendingTextureIndex remains source-compatible with SharedTextureDependencyIndex`() {
        val glesIndex = GlesPendingTextureIndex()
        val sharedRef: SharedTextureDependencyIndex = glesIndex
        val texId = uuid(1L)
        val key = RegionObjectKey(0L, 42L)

        glesIndex.record(texId, key)
        assertTrue(sharedRef.isNotEmpty)
        assertEquals(1, sharedRef.trackedTextureCount)
        assertEquals(1, sharedRef.trackedObjectCount)

        glesIndex.recordUploadedTexture(texId)
        val out = HashSet<RegionObjectKey>()
        assertTrue(sharedRef.collectRecordedUploads(out))
        assertEquals(setOf(key), out)

        out.clear()
        assertFalse("Recorded uploads must be consumed once", glesIndex.collectRecordedUploads(out))
        assertTrue(out.isEmpty())
    }

    @Test
    fun `root and neighbor objects with identical localId never collide and dispatch independently`() {
        val index = SharedTextureDependencyIndex()
        val scratch = HashSet<RegionObjectKey>()
        val sharedLocalId = 777L
        val neighborHandle = 0x0000_0100_0000_0200L
        val rootKey = RegionObjectKey(0L, sharedLocalId)
        val neighborKey = RegionObjectKey(neighborHandle, sharedLocalId)

        val rootOnlyTex = uuid(10L)
        val neighborOnlyTex = uuid(11L)
        val sharedTex = uuid(12L)
        val unrelatedTex = uuid(99L)

        indexDrawnFaceTextureDependencies(
            index = index,
            key = rootKey,
            applied = arrayOf(rootOnlyTex, sharedTex),
        )
        indexDrawnFaceTextureDependencies(
            index = index,
            key = neighborKey,
            applied = arrayOf(neighborOnlyTex, sharedTex),
        )

        // Root-only upload refreshes only root, zero neighbor refreshes.
        val rootDispatched = ArrayList<Long>()
        val neighborDispatched = ArrayList<RegionObjectKey>()
        val rootHits = index.forEachAffectedRootObject(setOf(rootOnlyTex), scratch) { rootDispatched += it }
        val neighborHits = index.forEachAffectedNeighborObject(setOf(rootOnlyTex), scratch) { neighborDispatched += it }
        assertEquals(1, rootHits)
        assertEquals(listOf(sharedLocalId), rootDispatched)
        assertEquals(0, neighborHits)
        assertTrue(neighborDispatched.isEmpty())

        // Neighbor-only upload refreshes only neighbor, zero root refreshes.
        rootDispatched.clear()
        neighborDispatched.clear()
        assertEquals(0, index.forEachAffectedRootObject(setOf(neighborOnlyTex), scratch) { rootDispatched += it })
        assertEquals(1, index.forEachAffectedNeighborObject(setOf(neighborOnlyTex), scratch) { neighborDispatched += it })
        assertTrue(rootDispatched.isEmpty())
        assertEquals(listOf(neighborKey), neighborDispatched)

        // Shared texture upload dispatches root and neighbor through their respective passes.
        rootDispatched.clear()
        neighborDispatched.clear()
        assertEquals(1, index.forEachAffectedRootObject(setOf(sharedTex), scratch) { rootDispatched += it })
        assertEquals(1, index.forEachAffectedNeighborObject(setOf(sharedTex), scratch) { neighborDispatched += it })
        assertEquals(listOf(sharedLocalId), rootDispatched)
        assertEquals(listOf(neighborKey), neighborDispatched)

        // Unrelated upload executes zero refreshes across both root and neighbor.
        rootDispatched.clear()
        neighborDispatched.clear()
        assertEquals(0, index.forEachAffectedRootObject(setOf(unrelatedTex), scratch) { rootDispatched += it })
        assertEquals(0, index.forEachAffectedNeighborObject(setOf(unrelatedTex), scratch) { neighborDispatched += it })
        assertTrue(rootDispatched.isEmpty())
        assertTrue(neighborDispatched.isEmpty())

        // Evicting root leaves neighbor intact.
        index.clearObject(rootKey)
        assertFalse(index.containsObject(rootKey))
        assertTrue(index.containsObject(neighborKey))
        assertEquals(0, index.forEachAffectedRootObject(setOf(sharedTex), scratch) { rootDispatched += it })
        assertEquals(1, index.forEachAffectedNeighborObject(setOf(sharedTex), scratch) { neighborDispatched += it })
    }

    @Test
    fun `indexes all applied, desired, and pendingExtendedTextures slots for initial binds and mipmap upgrades`() {
        val index = SharedTextureDependencyIndex()
        val scratch = HashSet<RegionObjectKey>()
        val key = RegionObjectKey(0L, 1001L)

        val appliedBase = uuid(100L)
        val appliedNormal = uuid(101L)
        val appliedLumBump = uuid(102L)
        val appliedMr = uuid(103L)
        val appliedOcclusion = uuid(104L)
        val appliedEmissive = uuid(105L)
        val appliedSpecular = uuid(106L)
        val appliedSpecularColor = uuid(107L)
        val appliedClearcoat = uuid(108L)
        val appliedClearcoatRoughness = uuid(109L)
        val appliedClearcoatNormal = uuid(110L)
        val appliedSheen = uuid(111L)
        val appliedSheenRoughness = uuid(112L)
        val appliedAnisotropy = uuid(113L)
        val appliedIridescence = uuid(114L)
        val appliedIridescenceThickness = uuid(115L)
        val appliedDiffuseTransmission = uuid(116L)
        val appliedDiffuseTransmissionColor = uuid(117L)
        val appliedTransmission = uuid(118L)
        val appliedThickness = uuid(119L)
        val desiredBase = uuid(120L)
        val desiredNormal = uuid(121L)
        val desiredMr = uuid(122L)
        val desiredOcclusion = uuid(123L)
        val desiredEmissive = uuid(124L)
        val desiredSpecular = uuid(125L)
        val pendingExtA = uuid(126L)
        val pendingExtB = uuid(127L)
        val unrelated = uuid(999L)

        indexDrawnFaceTextureDependencies(
            index = index,
            key = key,
            applied = arrayOf(appliedBase),
            appliedNormal = arrayOf(appliedNormal),
            appliedLuminanceBump = arrayOf(appliedLumBump),
            appliedMr = arrayOf(appliedMr),
            appliedOcclusion = arrayOf(appliedOcclusion),
            appliedEmissive = arrayOf(appliedEmissive),
            appliedSpecular = arrayOf(appliedSpecular),
            appliedSpecularColor = arrayOf(appliedSpecularColor),
            appliedClearcoat = arrayOf(appliedClearcoat),
            appliedClearcoatRoughness = arrayOf(appliedClearcoatRoughness),
            appliedClearcoatNormal = arrayOf(appliedClearcoatNormal),
            appliedSheen = arrayOf(appliedSheen),
            appliedSheenRoughness = arrayOf(appliedSheenRoughness),
            appliedAnisotropy = arrayOf(appliedAnisotropy),
            appliedIridescence = arrayOf(appliedIridescence),
            appliedIridescenceThickness = arrayOf(appliedIridescenceThickness),
            appliedDiffuseTransmission = arrayOf(appliedDiffuseTransmission),
            appliedDiffuseTransmissionColor = arrayOf(appliedDiffuseTransmissionColor),
            appliedTransmission = arrayOf(appliedTransmission),
            appliedThickness = arrayOf(appliedThickness),
            desiredBase = arrayOf(desiredBase),
            desiredNormal = arrayOf(desiredNormal),
            desiredMr = arrayOf(desiredMr),
            desiredOcclusion = arrayOf(desiredOcclusion),
            desiredEmissive = arrayOf(desiredEmissive),
            desiredSpecular = arrayOf(desiredSpecular),
            pendingExtendedTextures = setOf(pendingExtA, pendingExtB),
        )

        val allTracked = listOf(
            appliedBase,
            appliedNormal,
            appliedLumBump,
            appliedMr,
            appliedOcclusion,
            appliedEmissive,
            appliedSpecular,
            appliedSpecularColor,
            appliedClearcoat,
            appliedClearcoatRoughness,
            appliedClearcoatNormal,
            appliedSheen,
            appliedSheenRoughness,
            appliedAnisotropy,
            appliedIridescence,
            appliedIridescenceThickness,
            appliedDiffuseTransmission,
            appliedDiffuseTransmissionColor,
            appliedTransmission,
            appliedThickness,
            desiredBase,
            desiredNormal,
            desiredMr,
            desiredOcclusion,
            desiredEmissive,
            desiredSpecular,
            pendingExtA,
            pendingExtB,
        )

        assertEquals(allTracked.size, index.trackedTextureCount)
        for (texId in allTracked) {
            val matched = ArrayList<Long>()
            val count = index.forEachAffectedRootObject(setOf(texId), scratch) { matched += it }
            assertEquals("Tracked texture $texId must match owning object", 1, count)
            assertEquals(listOf(1001L), matched)
        }
        assertEquals(0, index.forEachAffectedRootObject(setOf(unrelated), scratch) {})
    }

    @Test
    fun `preview mipmap upgrade, extended PBR completion, classic avatar baked slots, and water hiding update index cleanly`() {
        val index = SharedTextureDependencyIndex()
        val scratch = HashSet<RegionObjectKey>()

        // 1. Classic avatar awaiting baked head texture in desiredBase.
        val avatarKey = RegionObjectKey(0L, 50L)
        val bakedHead = uuid(200L)
        indexDrawnFaceTextureDependencies(
            index = index,
            key = avatarKey,
            applied = arrayOf(null, null, null, null),
            desiredBase = arrayOf(bakedHead, null, null, null),
        )
        assertEquals(1, index.forEachAffectedRootObject(setOf(bakedHead), scratch) {})

        // Once bakedHead uploads, refreshAvatarTextures binds it to applied[0] and clears desiredBase[0].
        // A later full-res mipmap promotion of bakedHead still matches via applied[0].
        indexDrawnFaceTextureDependencies(
            index = index,
            key = avatarKey,
            applied = arrayOf(bakedHead, null, null, null),
            desiredBase = arrayOf(null, null, null, null),
        )
        assertEquals(1, index.forEachAffectedRootObject(setOf(bakedHead), scratch) {})

        // 2. Prim with pending extended PBR texture -> completes -> promoted to appliedClearcoat.
        val primKey = RegionObjectKey(0L, 51L)
        val previewBase = uuid(201L)
        val pendingClearcoat = uuid(202L)
        indexDrawnFaceTextureDependencies(
            index = index,
            key = primKey,
            applied = arrayOf(previewBase),
            pendingExtendedTextures = setOf(pendingClearcoat),
        )
        assertEquals(1, index.forEachAffectedRootObject(setOf(previewBase), scratch) {})
        assertEquals(1, index.forEachAffectedRootObject(setOf(pendingClearcoat), scratch) {})

        // 3. Hiding water prim clears all applied, desired, and pendingExtendedTextures.
        indexDrawnFaceTextureDependencies(
            index = index,
            key = primKey,
            applied = arrayOf(null),
            desiredBase = arrayOf(null),
            pendingExtendedTextures = null,
        )
        assertFalse("Hidden water prim must have zero entries in index", index.containsObject(primKey))
        assertEquals(0, index.forEachAffectedRootObject(setOf(previewBase, pendingClearcoat), scratch) {})
    }

    @Test
    fun `eviction, replacement, cache flush, and region change leave zero stale entries`() {
        val index = SharedTextureDependencyIndex()
        val scratch = HashSet<RegionObjectKey>()
        val root1 = RegionObjectKey(0L, 1L)
        val root2 = RegionObjectKey(0L, 2L)
        val neighbor1 = RegionObjectKey(500L, 1L)
        val t1 = uuid(301L)
        val t2 = uuid(302L)
        val t3 = uuid(303L)
        val tReplacement = uuid(304L)

        indexDrawnFaceTextureDependencies(index = index, key = root1, applied = arrayOf(t1))
        indexDrawnFaceTextureDependencies(index = index, key = root2, applied = arrayOf(t2))
        indexDrawnFaceTextureDependencies(index = index, key = neighbor1, applied = arrayOf(t3))
        assertEquals(3, index.trackedObjectCount)
        assertEquals(3, index.trackedTextureCount)

        // Replacement of root1 drops old t1 dependency.
        index.clearObject(root1)
        indexDrawnFaceTextureDependencies(index = index, key = root1, applied = arrayOf(tReplacement))
        assertEquals(0, index.forEachAffectedRootObject(setOf(t1), scratch) {})
        assertEquals(1, index.forEachAffectedRootObject(setOf(tReplacement), scratch) {})

        // Eviction of root2 and neighbor1 leaves only root1.
        index.clearObject(root2)
        index.clearObject(neighbor1)
        assertEquals(1, index.trackedObjectCount)
        assertEquals(1, index.trackedTextureCount)
        assertFalse(index.containsObject(root2))
        assertFalse(index.containsObject(neighbor1))

        // Region change / full teardown clears everything.
        index.clear()
        assertFalse(index.isNotEmpty)
        assertEquals(0, index.trackedObjectCount)
        assertEquals(0, index.trackedTextureCount)
    }

    @Test
    fun `drawnFacesNeedTextureRefresh does not unconditionally return true for unloaded or preview faces on unrelated uploads`() {
        val previewBase = uuid(401L)
        val pendingBase = uuid(402L)
        val unrelated = uuid(499L)

        // Unloaded visible face (applied[0] == null && !appliedHidden[0]) with unrelated upload -> false.
        assertFalse(
            "Unloaded visible face must not refresh on unrelated upload",
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(null),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(pendingBase),
                desiredNormal = arrayOf(null),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(false),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(unrelated),
            ),
        )

        // Preview face (appliedPreview[0] == true) with unrelated upload -> false.
        assertFalse(
            "Preview base face must not refresh on unrelated upload",
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(previewBase),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(null),
                desiredNormal = arrayOf(null),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(true),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(unrelated),
            ),
        )

        // PBR preview face (appliedPbrPreview[0] == true) with unrelated upload -> false.
        assertFalse(
            "Preview PBR face must not refresh on unrelated upload",
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(previewBase),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(null),
                desiredNormal = arrayOf(null),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(false),
                appliedPbrPreview = booleanArrayOf(true),
                uploaded = setOf(unrelated),
            ),
        )

        // Matching upload still returns true for both pendingBase and previewBase.
        assertTrue(
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(null),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(pendingBase),
                desiredNormal = arrayOf(null),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(false),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(pendingBase),
            ),
        )
        assertTrue(
            drawnFacesNeedTextureRefresh(
                faceCount = 1,
                applied = arrayOf(previewBase),
                appliedNormal = arrayOf(null),
                appliedMr = arrayOf(null),
                appliedEmissive = arrayOf(null),
                desiredBase = arrayOf(null),
                desiredNormal = arrayOf(null),
                desiredMr = arrayOf(null),
                desiredEmissive = arrayOf(null),
                appliedHidden = booleanArrayOf(false),
                appliedPreview = booleanArrayOf(true),
                appliedPbrPreview = booleanArrayOf(false),
                uploaded = setOf(previewBase),
            ),
        )
    }

    // ---- Before-and-after microbenchmark: linear scan vs SharedTextureDependencyIndex ----------

    private class FakeDrawnObject(
        val localId: Long,
        val applied: Array<UUID?>,
        val appliedNormal: Array<UUID?>,
        val appliedMr: Array<UUID?>,
        val appliedEmissive: Array<UUID?>,
        val desiredBase: Array<UUID?>,
        val desiredNormal: Array<UUID?>,
        val desiredMr: Array<UUID?>,
        val desiredEmissive: Array<UUID?>,
        val appliedHidden: BooleanArray,
        val appliedPreview: BooleanArray,
        val appliedPbrPreview: BooleanArray,
    )

    @Test
    fun `benchmark indexed upload lookup is O(affected) and constant across scene sizes versus linear scan`() {
        val sceneSizes = intArrayOf(100, 500, 2_000)
        val framesPerSize = 200
        val unrelatedUpload = setOf(uuid(999_999L))
        val indexedCountsBySize = IntArray(sceneSizes.size)
        val baselineCountsBySize = IntArray(sceneSizes.size)

        for ((sizeIdx, objectCount) in sceneSizes.withIndex()) {
            val drawn = HashMap<Long, FakeDrawnObject>(objectCount * 2)
            val index = SharedTextureDependencyIndex()
            val scratch = HashSet<RegionObjectKey>()
            val targetTex = uuid(500_000L + sizeIdx.toLong())

            for (i in 0 until objectCount) {
                val localId = 10_000L + i.toLong()
                // Exactly 2 objects reference targetTex; all others use distinct textures.
                val baseTex = if (i < 2) targetTex else uuid(600_000L + i.toLong())
                val normalTex = uuid(700_000L + i.toLong())
                val obj = FakeDrawnObject(
                    localId = localId,
                    applied = arrayOf(baseTex, null, null, null),
                    appliedNormal = arrayOf(normalTex, null, null, null),
                    appliedMr = arrayOfNulls(4),
                    appliedEmissive = arrayOfNulls(4),
                    desiredBase = arrayOfNulls(4),
                    desiredNormal = arrayOfNulls(4),
                    desiredMr = arrayOfNulls(4),
                    desiredEmissive = arrayOfNulls(4),
                    appliedHidden = BooleanArray(4),
                    appliedPreview = BooleanArray(4),
                    appliedPbrPreview = BooleanArray(4),
                )
                drawn[localId] = obj
                indexDrawnFaceTextureDependencies(
                    index = index,
                    key = RegionObjectKey(0L, localId),
                    applied = obj.applied,
                    appliedNormal = obj.appliedNormal,
                    appliedMr = obj.appliedMr,
                    appliedEmissive = obj.appliedEmissive,
                    desiredBase = obj.desiredBase,
                    desiredNormal = obj.desiredNormal,
                    desiredMr = obj.desiredMr,
                    desiredEmissive = obj.desiredEmissive,
                )
            }

            val uploaded = setOf(targetTex)

            // Baseline: linear scan over all N drawn objects calling drawnFacesNeedTextureRefresh.
            var baselineInspected = 0
            var baselineMatched = 0
            val baselineStartNs = System.nanoTime()
            repeat(framesPerSize) {
                for (obj in drawn.values) {
                    baselineInspected++
                    if (drawnFacesNeedTextureRefresh(
                            faceCount = 4,
                            applied = obj.applied,
                            appliedNormal = obj.appliedNormal,
                            appliedMr = obj.appliedMr,
                            appliedEmissive = obj.appliedEmissive,
                            desiredBase = obj.desiredBase,
                            desiredNormal = obj.desiredNormal,
                            desiredMr = obj.desiredMr,
                            desiredEmissive = obj.desiredEmissive,
                            appliedHidden = obj.appliedHidden,
                            appliedPreview = obj.appliedPreview,
                            appliedPbrPreview = obj.appliedPbrPreview,
                            uploaded = uploaded,
                        )
                    ) {
                        baselineMatched++
                    }
                }
            }
            val baselineElapsedNs = System.nanoTime() - baselineStartNs

            // Indexed: O(|uploaded| + K) lookup reusing scratch HashSet<RegionObjectKey>.
            var indexedDispatched = 0
            val indexedStartNs = System.nanoTime()
            repeat(framesPerSize) {
                indexedDispatched += index.forEachAffectedRootObject(uploaded, scratch) { localId ->
                    val _ = drawn[localId]
                }
            }
            val indexedElapsedNs = System.nanoTime() - indexedStartNs

            // Unrelated upload must dispatch 0 objects.
            val unrelatedDispatched = index.forEachAffectedRootObject(unrelatedUpload, scratch) {}
            assertEquals("Unrelated upload must execute zero refreshes", 0, unrelatedDispatched)

            assertEquals("Both implementations must match identical K=2 objects per frame", framesPerSize * 2, baselineMatched)
            assertEquals("Indexed lookup must dispatch identical K=2 objects per frame", framesPerSize * 2, indexedDispatched)
            assertEquals("Baseline scans all N objects every frame", framesPerSize * objectCount, baselineInspected)

            baselineCountsBySize[sizeIdx] = baselineInspected / framesPerSize
            indexedCountsBySize[sizeIdx] = indexedDispatched / framesPerSize

            println(
                String.format(
                    Locale.US,
                    "BENCHMARK upload_refresh(N=%d, K=2, frames=%d): baseline=%.3f ms (%d objs/frame) vs indexed=%.3f ms (%d objs/frame)",
                    objectCount,
                    framesPerSize,
                    baselineElapsedNs / 1_000_000.0,
                    baselineCountsBySize[sizeIdx],
                    indexedElapsedNs / 1_000_000.0,
                    indexedCountsBySize[sizeIdx],
                ),
            )
        }

        // Verify baseline scales linearly with N while indexed stays constant at K=2.
        assertEquals(100, baselineCountsBySize[0])
        assertEquals(500, baselineCountsBySize[1])
        assertEquals(2_000, baselineCountsBySize[2])
        assertEquals(2, indexedCountsBySize[0])
        assertEquals(2, indexedCountsBySize[1])
        assertEquals(2, indexedCountsBySize[2])
    }
}
