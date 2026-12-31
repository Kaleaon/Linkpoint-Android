package app.linkpoint.viewer.world.shared

import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.MeshSkinner
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesPlanarReflectionCullingState
import app.linkpoint.viewer.world.gles.GlesTransparentSortScratch
import app.linkpoint.viewer.world.gles.filterDrawItemsForMainPass
import app.linkpoint.viewer.world.gles.filterOpaqueDrawItemsForReflectionPass
import app.linkpoint.viewer.world.gles.filterTransparentDrawItemsForReflectionPass
import app.linkpoint.viewer.world.gles.handleGlesPlanarMirrorDisabled
import app.linkpoint.viewer.world.gles.handleGlesWaterPlanarReflectionDisabled
import app.linkpoint.viewer.world.gles.runGlesMemoryTrim
import app.linkpoint.viewer.world.gles.runGlesRegionChangeCacheEviction
import app.linkpoint.viewer.world.gles.sortTransparentDrawItemsBackToFront
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Behavioral JVM unit tests for [RendererScratchLifecycleCoordinator],
 * [GlesPlanarReflectionCullingState.reset], [GlesTransparentSortScratch.clear],
 * [filterDrawItemsForMainPass] / [filterOpaqueDrawItemsForReflectionPass] early-return clearing,
 * [handleGlesWaterPlanarReflectionDisabled] / [handleGlesPlanarMirrorDisabled], and
 * [runGlesMemoryTrim] / [runGlesRegionChangeCacheEviction] scratch-lifecycle integration.
 */
class RendererScratchLifecycleCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val identity = floatArrayOf(
        1f, 0f, 0f, 0f,
        0f, 1f, 0f, 0f,
        0f, 0f, 1f, 0f,
        0f, 0f, 0f, 1f,
    )

    private fun <T> dummyDrawItem(
        id: Long,
        mesh: T,
        zPos: Float = 0f,
        reflectionOnly: Boolean = false,
    ): GlesDrawItem<T> {
        val mat = identity.copyOf()
        mat[14] = zPos
        return GlesDrawItem(
            localId = id,
            mesh = mesh,
            modelMatrix = mat,
            textureGlId = 0,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            alphaCutoff = 0f,
            fullbright = false,
            isTransparent = false,
            isRigged = false,
            boneMatrices = null,
            boneCount = 0,
            distSq = 0f,
            reflectionOnly = reflectionOnly,
        )
    }

    private fun dummyGlesMeshDrawItem(id: Long): GlesDrawItem<GlesMeshBuffer> = dummyDrawItem(
        id = id,
        mesh = GlesMeshBuffer(
            vbo = 0,
            ibo = 0,
            indexCount = 0,
            indexType = 0,
            vertexCount = 0,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3.ZERO,
            boundsHalfExtents = Vec3.ZERO,
        ),
    )

    @Test
    fun coordinatorDispatchesTrimRegionChangeAndDestroyToAllSubsystems() {
        val events = mutableListOf<String>()
        val coordinator = RendererScratchLifecycleCoordinator()

        coordinator.register(
            object : RendererScratchLifecycleCoordinator.Subsystem {
                override fun onMemoryTrim(tier: MemoryTrimTier) {
                    events += "sub1:trim:$tier"
                }

                override fun onRegionChange() {
                    events += "sub1:region"
                }

                override fun onDestroy() {
                    events += "sub1:destroy"
                }
            },
        )
        coordinator.register(
            onMemoryTrim = { tier -> events += "sub2:trim:$tier" },
            onRegionChange = { events += "sub2:region" },
            onDestroy = { events += "sub2:destroy" },
        )

        assertEquals(2, coordinator.registeredCount)

        coordinator.onMemoryTrim(MemoryTrimTier.MODERATE)
        coordinator.onMemoryTrim(MemoryTrimTier.NORMAL)
        coordinator.onMemoryTrim(MemoryTrimTier.AGGRESSIVE)
        coordinator.onRegionChange()
        coordinator.onDestroy()

        assertEquals(
            listOf(
                "sub1:trim:MODERATE",
                "sub2:trim:MODERATE",
                "sub1:trim:NORMAL",
                "sub2:trim:NORMAL",
                "sub1:trim:AGGRESSIVE",
                "sub2:trim:AGGRESSIVE",
                "sub1:region",
                "sub2:region",
                "sub1:destroy",
                "sub2:destroy",
            ),
            events,
        )
    }

    @Test
    fun coordinatorReleasesCpuSkinScratchReflectionCullingAndBgPrepWorkerAcrossLifecycle() {
        val cpuSkinScratch = MeshSkinner.CpuSkinScratch()
        val reflectionCulling = GlesPlanarReflectionCullingState()
        val bgPrepWorker = BackgroundFramePrepWorker("test-scratch-lifecycle-worker")
        val scene = SceneStore().apply {
            putForTest(
                SimObject(
                    localId = 100L,
                    fullId = UUID(2L, 100L),
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 136f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(2f, 2f, 2f),
                ),
            )
        }
        val camPos = Vec3(128f, 120f, 25f)
        val culler = FrustumCuller.fromCamera(
            CameraPose(camPos, Vec3(camPos.x, camPos.y + 20f, camPos.z), fovYDegrees = 60f),
            aspect = 1.5f,
            near = 0.1f,
            far = 128f,
        )
        val filter = RenderDebugFilter()
        val sceneVersion = scene.structuralVersion

        fun seedPreparedScene() {
            bgPrepWorker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                blacklistVersion = 1L,
                meshDecodeVersion = 1L,
            )
            assertTrue(bgPrepWorker.awaitIdleForTest(5_000L))
            assertTrue(
                bgPrepWorker.hasFreshOrInFlight(
                    sceneVersion = sceneVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )
        }

        val coordinator = RendererScratchLifecycleCoordinator().apply {
            register(
                onMemoryTrim = { tier -> if (tier.isAggressive) cpuSkinScratch.clear() },
                onRegionChange = { cpuSkinScratch.clear() },
                onDestroy = { cpuSkinScratch.clear() },
            )
            register(
                onMemoryTrim = { reflectionCulling.reset() },
                onRegionChange = { reflectionCulling.reset() },
                onDestroy = { reflectionCulling.reset() },
            )
            register(
                onMemoryTrim = { bgPrepWorker.invalidate() },
                onRegionChange = { bgPrepWorker.invalidate() },
                onDestroy = { bgPrepWorker.shutdown() },
            )
        }

        try {
            // Seed high-water-mark scratch allocations and a prepared scene snapshot.
            cpuSkinScratch.ensureVertexCapacity(512)
            cpuSkinScratch.ensureJointCapacity(32)
            reflectionCulling.mainOpaqueScratch += dummyGlesMeshDrawItem(1L)
            reflectionCulling.reflOpaqueScratch += dummyGlesMeshDrawItem(2L)
            seedPreparedScene()

            // Moderate trim invalidates bgPrepWorker and resets reflectionCulling, keeping cpuSkinScratch.
            coordinator.onMemoryTrim(MemoryTrimTier.MODERATE)
            assertEquals(512 * 3, cpuSkinScratch.positions.size)
            assertTrue(reflectionCulling.mainOpaqueScratch.isEmpty())
            assertTrue(reflectionCulling.reflOpaqueScratch.isEmpty())
            assertFalse(
                bgPrepWorker.hasFreshOrInFlight(
                    sceneVersion = sceneVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            // Aggressive trim releases cpuSkinScratch too.
            reflectionCulling.mainTransparentScratch += dummyGlesMeshDrawItem(3L)
            seedPreparedScene()
            coordinator.onMemoryTrim(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0, cpuSkinScratch.positions.size)
            assertEquals(0, cpuSkinScratch.normals.size)
            assertEquals(0, cpuSkinScratch.normalMatrices.size)
            assertTrue(reflectionCulling.mainTransparentScratch.isEmpty())
            assertFalse(
                bgPrepWorker.hasFreshOrInFlight(
                    sceneVersion = sceneVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            // Region change releases all three subsystems.
            cpuSkinScratch.ensureVertexCapacity(128)
            cpuSkinScratch.ensureJointCapacity(16)
            reflectionCulling.localProbeOpaqueScratch += dummyGlesMeshDrawItem(4L)
            seedPreparedScene()
            coordinator.onRegionChange()
            assertEquals(0, cpuSkinScratch.positions.size)
            assertTrue(reflectionCulling.localProbeOpaqueScratch.isEmpty())
            assertFalse(
                bgPrepWorker.hasFreshOrInFlight(
                    sceneVersion = sceneVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            // Destroy clears scratch and shuts down bgPrepWorker.
            cpuSkinScratch.ensureVertexCapacity(64)
            reflectionCulling.planarMirrorOpaqueScratch += dummyGlesMeshDrawItem(5L)
            seedPreparedScene()
            coordinator.onDestroy()
            assertEquals(0, cpuSkinScratch.positions.size)
            assertTrue(reflectionCulling.planarMirrorOpaqueScratch.isEmpty())
            assertFalse(
                bgPrepWorker.hasFreshOrInFlight(
                    sceneVersion = sceneVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )
        } finally {
            bgPrepWorker.shutdown()
        }
    }

    @Test
    fun reflectionCullingResetEmptiesAllTenScratchListsAndTransparentSortScratch() {
        val state = GlesPlanarReflectionCullingState()
        val item = dummyGlesMeshDrawItem(42L)
        state.mainOpaqueScratch += item
        state.mainTransparentScratch += item
        state.reflOpaqueScratch += item
        state.reflTransmissiveScratch += item
        state.reflTransparentScratch += item
        state.planarMirrorOpaqueScratch += item
        state.planarMirrorTransmissiveScratch += item
        state.planarMirrorTransparentScratch += item
        state.localProbeOpaqueScratch += item
        state.localProbeTransmissiveScratch += item
        state.transparentSortScratch.ensureCapacity(512)
        assertTrue(state.transparentSortScratch.distSq.size >= 512)

        state.reset()

        assertTrue(state.mainOpaqueScratch.isEmpty())
        assertTrue(state.mainTransparentScratch.isEmpty())
        assertTrue(state.reflOpaqueScratch.isEmpty())
        assertTrue(state.reflTransmissiveScratch.isEmpty())
        assertTrue(state.reflTransparentScratch.isEmpty())
        assertTrue(state.planarMirrorOpaqueScratch.isEmpty())
        assertTrue(state.planarMirrorTransmissiveScratch.isEmpty())
        assertTrue(state.planarMirrorTransparentScratch.isEmpty())
        assertTrue(state.localProbeOpaqueScratch.isEmpty())
        assertTrue(state.localProbeTransmissiveScratch.isEmpty())
        assertEquals(0, state.transparentSortScratch.distSq.size)
        assertEquals(0, state.transparentSortScratch.indices.size)
        assertEquals(0, state.transparentSortScratch.auxIndices.size)

        // Lazy reallocation works cleanly after clear().
        val sortable = mutableListOf(
            dummyDrawItem(1L, "near", zPos = 2f),
            dummyDrawItem(2L, "far", zPos = 20f),
        )
        sortTransparentDrawItemsBackToFront(sortable, floatArrayOf(0f, 0f, 0f), state.transparentSortScratch)
        assertEquals(listOf(2L, 1L), sortable.map { it.localId })
        assertTrue(state.transparentSortScratch.distSq.size >= 128)
    }

    @Test
    fun passScopedReflectionDisablePreservesActiveSiblingPassAndResetsAllWhenNoneRemain() {
        val state = GlesPlanarReflectionCullingState()
        val pose = CameraPose(Vec3(128f, 128f, 30f), Vec3(128f, 148f, 30f), fovYDegrees = 60f)
        state.updateFrustum(
            eligible = true,
            pose = pose,
            fovDegrees = 60f,
            safeAspect = 1.5f,
            near = 0.1f,
            farDist = 128f,
            waterHeight = 20f,
        )
        state.updatePlanarMirrorFrustum(
            eligible = true,
            mirror = ResolvedPlanarMirror(
                localId = 99L,
                planePoint = Vec3(128f, 138f, 30f),
                planeNormal = Vec3(0f, -1f, 0f),
                scale = Vec3(4f, 0.1f, 4f),
                clipDistance = 0.1f,
                ambiance = 1f,
                isDynamic = true,
                distSq = 100f,
            ),
            pose = pose,
            fovDegrees = 60f,
            safeAspect = 1.5f,
            near = 0.1f,
            farDist = 128f,
        )
        state.mainOpaqueScratch += dummyGlesMeshDrawItem(1L)
        state.reflOpaqueScratch += dummyGlesMeshDrawItem(2L)
        state.planarMirrorOpaqueScratch += dummyGlesMeshDrawItem(3L)

        // Disabling water reflection while planar mirror is active clears only water scratch.
        state.resetWaterReflectionPass()
        assertNull(state.reflectionFrustumCuller)
        assertTrue(state.reflOpaqueScratch.isEmpty())
        assertNotNull(state.planarMirrorFrustumCuller)
        assertEquals(1, state.planarMirrorOpaqueScratch.size)
        assertEquals(1, state.mainOpaqueScratch.size)

        // Disabling planar mirror leaves no active passes, triggering full reset().
        state.resetPlanarMirrorPass()
        assertFalse(state.hasAnyActivePass)
        assertNull(state.planarMirrorFrustumCuller)
        assertTrue(state.planarMirrorOpaqueScratch.isEmpty())
        assertTrue(state.mainOpaqueScratch.isEmpty())
    }

    @Test
    fun glesDrawListFilterHelpersClearOutBeforeEarlyReturning() {
        val stale = dummyDrawItem(999L, "stale")
        val live = listOf(dummyDrawItem(1L, "live1"), dummyDrawItem(2L, "live2"))

        val mainOut = mutableListOf(stale)
        val mainResult = filterDrawItemsForMainPass(
            items = live,
            reflectionOnlyLocalIds = emptySet(),
            out = mainOut,
        )
        assertSame(live, mainResult)
        assertTrue("filterDrawItemsForMainPass must clear out on early return", mainOut.isEmpty())

        val reflOpaqueOut = mutableListOf(stale)
        val reflOpaqueResult = filterOpaqueDrawItemsForReflectionPass(
            opaqueItems = live,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = reflOpaqueOut,
        )
        assertSame(live, reflOpaqueResult)
        assertTrue("filterOpaqueDrawItemsForReflectionPass must clear out on early return", reflOpaqueOut.isEmpty())

        val reflTransparentOut = mutableListOf(stale)
        val reflTransparentResult = filterTransparentDrawItemsForReflectionPass(
            transparentItems = live,
            reflectionCuller = null,
            reflectionOnlyLocalIds = emptySet(),
            out = reflTransparentOut,
            cameraPos = null,
        )
        assertSame(live, reflTransparentResult)
        assertTrue("filterTransparentDrawItemsForReflectionPass must clear out on early return", reflTransparentOut.isEmpty())

        // Guard: if a caller passes the same list for items and out, it must not clear items.
        val sameList = mutableListOf(dummyDrawItem(7L, "same"))
        val sameMain = filterDrawItemsForMainPass(sameList, emptySet(), sameList)
        assertEquals(1, sameMain.size)
        val sameRefl = filterOpaqueDrawItemsForReflectionPass(sameList, null, emptySet(), sameList)
        assertEquals(1, sameRefl.size)
    }

    @Test
    fun reflectionDisabledHelpersResetCullingStateAlongsideTargetReleaseAndSkip() {
        val events = mutableListOf<String>()

        assertTrue(
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = false,
                hasAllocatedTargets = true,
                releaseTargets = { events += "water:release" },
                markSkippedThisFrame = { events += "water:skip" },
                resetCullingState = { events += "water:resetCulling" },
            ),
        )
        assertFalse(
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = false,
                hasAllocatedTargets = false,
                releaseTargets = { events += "water:release" },
                markSkippedThisFrame = { events += "water:skip" },
                resetCullingState = { events += "water:resetCulling" },
            ),
        )
        assertFalse(
            handleGlesWaterPlanarReflectionDisabled(
                canRunWaterReflection = true,
                hasAllocatedTargets = true,
                releaseTargets = { events += "water:release" },
                markSkippedThisFrame = { events += "water:skip" },
                resetCullingState = { events += "water:resetCulling" },
            ),
        )
        assertTrue(
            handleGlesPlanarMirrorDisabled(
                canRunMirror = false,
                hasAllocatedTargets = true,
                releaseTargets = { events += "mirror:release" },
                markSkippedThisFrame = { events += "mirror:skip" },
                resetCullingState = { events += "mirror:resetCulling" },
            ),
        )
        assertFalse(
            handleGlesPlanarMirrorDisabled(
                canRunMirror = false,
                hasAllocatedTargets = false,
                releaseTargets = { events += "mirror:release" },
                markSkippedThisFrame = { events += "mirror:skip" },
                resetCullingState = { events += "mirror:resetCulling" },
            ),
        )

        assertEquals(
            listOf(
                "water:release",
                "water:resetCulling",
                "water:skip",
                "water:resetCulling",
                "mirror:release",
                "mirror:resetCulling",
                "mirror:skip",
                "mirror:resetCulling",
            ),
            events,
        )
    }

    @Test
    fun runGlesMemoryTrimAndRegionChangeInvokeScratchLifecycleCoordinator() {
        val observed = mutableListOf<String>()
        val coordinator = RendererScratchLifecycleCoordinator().apply {
            register(
                onMemoryTrim = { tier -> observed += "trim:$tier" },
                onRegionChange = { observed += "regionChange" },
            )
        }

        runGlesMemoryTrim(
            tier = MemoryTrimTier.NORMAL,
            protectActiveFrame = true,
            trimTextures = { _, _ -> },
            trimAndSweepGeometry = {},
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseTerrainStagingBuffers = {},
            releaseGeometryScratchBuffers = {},
            onScratchLifecycleTrim = coordinator::onMemoryTrim,
            clearSculptFaceCache = {},
            releasePostTargets = {},
            releaseShadowTargets = {},
        )
        runGlesMemoryTrim(
            tier = MemoryTrimTier.AGGRESSIVE,
            protectActiveFrame = false,
            trimTextures = { _, _ -> },
            trimAndSweepGeometry = {},
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseTerrainStagingBuffers = {},
            releaseGeometryScratchBuffers = {},
            onScratchLifecycleTrim = coordinator::onMemoryTrim,
            clearSculptFaceCache = {},
            releasePostTargets = {},
            releaseShadowTargets = {},
        )
        runGlesRegionChangeCacheEviction(
            trimAndSweepGeometry = {},
            clearSculptFaceCache = {},
            evictInactiveTextures = {},
            releaseParticleBuffers = {},
            releaseWeatherBuffers = {},
            releaseGeometryScratchBuffers = {},
            onScratchLifecycleRegionChange = coordinator::onRegionChange,
        )

        assertEquals(
            listOf("trim:NORMAL", "trim:AGGRESSIVE", "regionChange"),
            observed,
        )
    }

    @Test
    fun glesTransparentSortScratchReallocatesAfterClear() {
        val scratch = GlesTransparentSortScratch(initialCapacity = 32)
        scratch.ensureCapacity(256)
        assertEquals(256, scratch.distSq.size)

        scratch.clear()
        assertEquals(0, scratch.distSq.size)
        assertEquals(0, scratch.indices.size)
        assertEquals(0, scratch.auxIndices.size)

        scratch.ensureCapacity(10)
        assertEquals(32, scratch.distSq.size)
        assertEquals(32, scratch.indices.size)
        assertEquals(32, scratch.auxIndices.size)
    }
}
