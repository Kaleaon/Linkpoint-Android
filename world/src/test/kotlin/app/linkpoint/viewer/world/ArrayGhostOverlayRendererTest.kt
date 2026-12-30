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
        assertTrue(renderer.entities.isEmpty())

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
        assertTrue(renderer.entities.isEmpty())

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
    fun trimAndGpuCacheFlushClearGhostOverlayBeforeMaterialReclamationAndSkipOnFlushTimeout() {
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val coordinator = BuildStudioTrimCoordinator(controller)

        val fillMat = FakeOverlayMaterial("array_ghost_fill", nativeHandle = 0xBB01L)
        val wireMat = FakeOverlayMaterial("array_ghost_wire", nativeHandle = 0xBB02L)
        val activeGhostEntities = mutableListOf(41, 42)
        val activeGhostMaterials = mutableListOf(fillMat, wireMat)
        val retired = mutableListOf<FakeOverlayMaterial>()
        val destroyed = mutableListOf<FakeOverlayMaterial>()
        var flushSucceeds = false
        val events = mutableListOf<String>()

        val host = object : FilamentBuildStudioTrimHost<String> {
            override fun cancelTextureLoad() = Unit

            override fun flushAndWait(reason: String): Boolean {
                val _ = events.add("flush:$flushSucceeds")
                return flushSucceeds
            }

            override fun clearSceneGeometry() {
                val _ = events.add("clearSceneGeometry")
                activeGhostEntities.clear()
                activeGhostMaterials.clear()
            }

            override fun onBeforeDestroyTexture(texture: String) = Unit

            override fun destroyTexture(texture: String) = Unit

            override fun trimMaterials(aggressive: Boolean) {
                val _ = events.add("trimMaterials")
                val _ = retired.add(fillMat)
                val _ = retired.add(wireMat)
            }

            override fun reclaimRetiredMaterials() {
                val _ = events.add("reclaimRetired")
                val activeHandles = HashSet<Long>()
                collectRetainedAndRenderableMaterialHandles(
                    retainedMaterials = activeGhostMaterials,
                    entities = activeGhostEntities,
                    out = activeHandles,
                    materialNativeObjectOf = { it.nativeHandle },
                    instanceOf = { it },
                    primitiveCountOf = { 1 },
                    materialHandleAt = { ri, _ -> if (ri == 41) fillMat.nativeHandle else wireMat.nativeHandle },
                )
                val _ = MaterialRetirementLogic.reclaimUnused(
                    retired = retired,
                    activeNativeObjects = activeHandles,
                    nativeObjectOf = { it.nativeHandle },
                    onDestroy = {
                        val _ = destroyed.add(it)
                        true
                    },
                )
            }

            override fun clearStagingPool() = Unit

            override fun clearSessionCaches() = Unit

            override fun releaseScratchBuffers() = Unit

            override fun markSceneGeometryDirty() = Unit

            override fun requestPostDrainFrame(fromStoppedHandler: Boolean) = Unit
        }

        // On flush timeout, ghost entities and materials must NOT be cleared while GPU may still read them.
        val timedOutTrim = coordinator.executeNormalTrim(host = host)
        assertFalse(timedOutTrim.completed)
        assertEquals(listOf(41, 42), activeGhostEntities)
        assertEquals(listOf(fillMat, wireMat), activeGhostMaterials)
        assertTrue(destroyed.isEmpty())

        // Once flush succeeds, normal trim clears ghost geometry before trimMaterials and reclaims both materials.
        events.clear()
        flushSucceeds = true
        val trimResult = coordinator.executeNormalTrim(host = host)
        assertTrue(trimResult.completed)
        assertTrue(activeGhostEntities.isEmpty())
        assertTrue(retired.isEmpty())
        assertEquals(listOf(fillMat, wireMat), destroyed)
        assertEquals(
            listOf("flush:true", "clearSceneGeometry", "trimMaterials", "reclaimRetired"),
            events,
        )

        // GPU cache flush also clears re-populated ghost geometry before retiring and reclaiming materials.
        val _ = activeGhostEntities.addAll(listOf(41, 42))
        val _ = activeGhostMaterials.addAll(listOf(fillMat, wireMat))
        destroyed.clear()
        events.clear()
        val flushResult = coordinator.executeGpuCacheFlush(
            flushTextures = false,
            flushGeometry = true,
            host = host,
        )
        assertTrue(flushResult.completed)
        assertTrue(activeGhostEntities.isEmpty())
        assertTrue(retired.isEmpty())
        assertEquals(listOf(fillMat, wireMat), destroyed)
        assertEquals(
            listOf("clearSceneGeometry", "trimMaterials", "reclaimRetired"),
            events,
        )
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
