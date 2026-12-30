package app.linkpoint.viewer.world

import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.ProceduralArrayGhostPreview
import app.linkpoint.viewer.world.gles.GlesArrayGhostOverlayRenderer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ArrayGhostOverlayRendererTest {
    private data class FakeOverlayMaterial(val label: String, var nativeHandle: Long)

    @Test
    fun filamentOverlayStartsEmptyAndAbandonResetsState() {
        val renderer = FilamentArrayGhostOverlayRenderer()
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertEquals(0, renderer.activeEntityCount)

        val initialHandles = HashSet<Long>()
        renderer.collectActiveMaterialHandles(
            out = initialHandles,
            instanceOf = { error("No entities should be queried when overlay is empty") },
            primitiveCountOf = { error("No primitives should be queried when overlay is empty") },
            materialHandleAt = { _, _ -> error("No materials should be queried when overlay is empty") },
        )
        assertTrue(initialHandles.isEmpty())

        renderer.abandonCpuOnly()
        assertEquals(0L, renderer.estimatedGeometryBytes)
        assertEquals(0, renderer.activeEntityCount)

        val handlesAfterAbandon = HashSet<Long>()
        renderer.collectActiveMaterialHandles(
            out = handlesAfterAbandon,
            instanceOf = { error("No entities should be queried after abandonCpuOnly") },
            primitiveCountOf = { error("No primitives should be queried after abandonCpuOnly") },
            materialHandleAt = { _, _ -> error("No materials should be queried after abandonCpuOnly") },
        )
        assertTrue(handlesAfterAbandon.isEmpty())
    }

    @Test
    fun arrayGhostOverlayFillAndWireHandlesSurviveRetirementUntilCleared() {
        val fillMat = FakeOverlayMaterial("array_ghost_fill", nativeHandle = 0xAA01L)
        val wireMat = FakeOverlayMaterial("array_ghost_wire", nativeHandle = 0xAA02L)
        val staleZeroMat = FakeOverlayMaterial("array_ghost_zero", nativeHandle = 0L)
        val unrelatedRetired = FakeOverlayMaterial("unrelated", nativeHandle = 0xAA99L)

        val retainedMaterials = mutableListOf(fillMat, wireMat, staleZeroMat)
        val activeEntities = mutableListOf(10, 20, 30)
        val instanceByEntity = mapOf(10 to 100, 20 to 0, 30 to 300)
        val handlesByInstance = mapOf(
            100 to longArrayOf(fillMat.nativeHandle, 0L),
            300 to longArrayOf(wireMat.nativeHandle),
        )

        val retired = mutableListOf(fillMat, wireMat, unrelatedRetired)
        val destroyed = mutableListOf<FakeOverlayMaterial>()

        fun collectOverlayHandles(): Set<Long> {
            val out = HashSet<Long>()
            collectRetainedAndRenderableMaterialHandles(
                retainedMaterials = retainedMaterials,
                entities = activeEntities,
                out = out,
                materialNativeObjectOf = { it.nativeHandle },
                instanceOf = { entity -> instanceByEntity[entity] ?: 0 },
                primitiveCountOf = { ri -> handlesByInstance[ri]?.size ?: 0 },
                materialHandleAt = { ri, idx -> handlesByInstance[ri]?.get(idx) ?: 0L },
            )
            return out
        }

        val liveHandles = collectOverlayHandles()
        assertEquals(setOf(0xAA01L, 0xAA02L), liveHandles)
        assertFalse("Zero native handle must not be collected", 0L in liveHandles)

        val reclaimedWhileActive = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = liveHandles,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(1, reclaimedWhileActive)
        assertEquals(listOf(unrelatedRetired), destroyed)
        assertTrue("Active array ghost fill material must survive sweep", fillMat in retired)
        assertTrue("Active array ghost wire material must survive sweep", wireMat in retired)

        // Clearing the overlay clears both activeEntities and activeMaterials.
        activeEntities.clear()
        retainedMaterials.clear()
        val handlesAfterClear = collectOverlayHandles()
        assertTrue(handlesAfterClear.isEmpty())

        val reclaimedAfterClear = MaterialRetirementLogic.reclaimUnused(
            retired = retired,
            activeNativeObjects = handlesAfterClear,
            nativeObjectOf = { it.nativeHandle },
            onDestroy = {
                destroyed += it
                true
            },
        )
        assertEquals(2, reclaimedAfterClear)
        assertTrue(retired.isEmpty())
        assertEquals(listOf(unrelatedRetired, fillMat, wireMat), destroyed)
    }

    @Test
    fun glesOverlayStartsEmptyAndIgnoresNullOrEmptyPreviewWithoutContext() {
        val renderer = GlesArrayGhostOverlayRenderer()
        assertEquals(0L, renderer.estimatedGeometryBytes)

        val identity = FloatArray(16)
        renderer.syncAndDraw(
            program = null,
            viewProj = identity,
            whiteTextureId = 0,
            preview = null,
            isEs3 = true,
            directToneMap = false,
        )
        renderer.syncAndDraw(
            program = null,
            viewProj = identity,
            whiteTextureId = 0,
            preview = ProceduralArrayGhostPreview(
                params = PrimParams(),
                instances = emptyList(),
            ),
            isEs3 = true,
            directToneMap = false,
        )
        assertEquals(0L, renderer.estimatedGeometryBytes)

        renderer.resetAfterContextLoss()
        renderer.clearGpuResources()
        renderer.destroy()
        assertEquals(0L, renderer.estimatedGeometryBytes)
    }
}
