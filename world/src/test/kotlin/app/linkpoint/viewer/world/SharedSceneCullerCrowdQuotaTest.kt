package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.SceneCullingResult
import app.linkpoint.viewer.world.shared.SceneDrawCandidate
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class SharedSceneCullerCrowdQuotaTest {
    private fun candidate(localId: Long, tier: Int, distSq: Float): SceneDrawCandidate = SceneDrawCandidate(
        obj = SimObject(localId = localId, fullId = UUID(0L, localId), pcode = PCode.PRIM),
        pos = Vec3(0f, 0f, 0f),
        rot = Quat.IDENTITY,
        distSq = distSq,
        priorityTier = tier,
    )

    @Test
    fun `30 nearby avatars with over 300 tier-1 candidates still leave reserved world share at 175 cap`() {
        val candidates = ArrayList<SceneDrawCandidate>()
        // 10 tier-0 self items
        for (i in 1..10) {
            candidates += candidate(localId = i.toLong(), tier = 0, distSq = i.toFloat())
        }
        // 330 tier-1 nearby avatars & attachments (30 avatars * 11 items each)
        for (i in 1..330) {
            candidates += candidate(localId = 1000L + i, tier = 1, distSq = 4f + i * 0.1f)
        }
        // 150 tier-2 world floors, walls, buildings
        for (i in 1..150) {
            candidates += candidate(localId = 5000L + i, tier = 2, distSq = 1f + i * 0.5f)
        }

        val maxObjects = 175
        val minWorldShare = 0.40f
        val selected = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = maxObjects,
            minWorldGeometryShare = minWorldShare,
        )

        assertEquals(maxObjects, selected.size)
        val tier0Count = selected.count { it.priorityTier == 0 }
        val tier1Count = selected.count { it.priorityTier == 1 }
        val tier2Count = selected.count { it.priorityTier == 2 }
        assertEquals("All tier-0 self items must be guaranteed", 10, tier0Count)
        assertEquals("Tier-2 world geometry must receive 40% (70) of 175 cap", 70, tier2Count)
        assertEquals("Remaining 95 slots fill with tier-1 avatars/attachments", 95, tier1Count)

        // With 0f share (HIGH_END / STANDARD FULL), existing strict tier-order truncation is preserved.
        val unrestricted = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = maxObjects,
            minWorldGeometryShare = 0f,
        )
        assertEquals(maxObjects, unrestricted.size)
        assertEquals(0, unrestricted.count { it.priorityTier == 2 })

        // With PROTECT_AVATARS 15% world share (26 of 175), tier-1 avatars receive more slots than at 40% or 35%
        // while world geometry still retains its 15% floor.
        val protectAvatarsSelected = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = candidates,
            maxDrawnObjects = maxObjects,
            minWorldGeometryShare = 0.15f,
        )
        assertEquals(maxObjects, protectAvatarsSelected.size)
        val protectAvatarsTier0 = protectAvatarsSelected.count { it.priorityTier == 0 }
        val protectAvatarsTier1 = protectAvatarsSelected.count { it.priorityTier == 1 }
        val protectAvatarsTier2 = protectAvatarsSelected.count { it.priorityTier == 2 }
        assertEquals(10, protectAvatarsTier0)
        assertEquals("PROTECT_AVATARS must reserve 15% (26) of 175 cap for tier-2 world geometry", 26, protectAvatarsTier2)
        assertEquals("PROTECT_AVATARS must grant remaining 139 slots to tier-1 avatars", 139, protectAvatarsTier1)
        assertTrue(protectAvatarsTier1 > tier1Count)
    }

    @Test
    fun `unused tier-2 world slots spill to tier-1 and unused tier-1 slots spill to tier-2`() {
        // Case A: sparse world (only 20 world prims, 300 tier-1, 10 tier-0) at cap 175 with 40% share (70).
        val sparseWorld = ArrayList<SceneDrawCandidate>()
        for (i in 1..10) sparseWorld += candidate(i.toLong(), tier = 0, distSq = i.toFloat())
        for (i in 1..300) sparseWorld += candidate(1000L + i, tier = 1, distSq = i.toFloat())
        for (i in 1..20) sparseWorld += candidate(5000L + i, tier = 2, distSq = i.toFloat())

        val selectedSparse = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = sparseWorld,
            maxDrawnObjects = 175,
            minWorldGeometryShare = 0.40f,
        )
        assertEquals(175, selectedSparse.size)
        assertEquals(10, selectedSparse.count { it.priorityTier == 0 })
        assertEquals(20, selectedSparse.count { it.priorityTier == 2 })
        assertEquals("50 unused world slots must spill back to tier-1", 145, selectedSparse.count { it.priorityTier == 1 })

        // Case B: few avatars (15 tier-1, 250 tier-2, 10 tier-0) at cap 175 with 40% share.
        val sparseCrowd = ArrayList<SceneDrawCandidate>()
        for (i in 1..10) sparseCrowd += candidate(i.toLong(), tier = 0, distSq = i.toFloat())
        for (i in 1..15) sparseCrowd += candidate(1000L + i, tier = 1, distSq = i.toFloat())
        for (i in 1..250) sparseCrowd += candidate(5000L + i, tier = 2, distSq = i.toFloat())

        val selectedQuiet = SharedSceneCuller.selectDrawBudgetCandidates(
            candidates = sparseCrowd,
            maxDrawnObjects = 175,
            minWorldGeometryShare = 0.40f,
        )
        assertEquals(175, selectedQuiet.size)
        assertEquals(10, selectedQuiet.count { it.priorityTier == 0 })
        assertEquals(15, selectedQuiet.count { it.priorityTier == 1 })
        assertEquals("Unused tier-1 slots must spill back to tier-2 world geometry", 150, selectedQuiet.count { it.priorityTier == 2 })
    }

    @Test
    fun `distant tiny world Animesh is exempt by default and culled when cullWorldAnimeshByScreenSize is true`() {
        val scene = SceneStore()
        val cam = Vec3(128f, 128f, 25f)
        val tinyWorldAnimesh = SimObject(
            localId = 42L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 228f, 25f), // 100m away
            scale = Vec3(0.05f, 0.05f, 0.05f),
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            isAnimesh = true,
        )
        scene.putForTest(tinyWorldAnimesh)
        val culler = FrustumCuller.fromCamera(
            CameraPose(cam, Vec3(128f, 228f, 25f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.25f,
            far = 256f,
        )

        val defaultResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = cam.x,
            camY = cam.y,
            camZ = cam.z,
            drawDistanceMeters = 256f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            minScreenSizePx = 3.0f,
            viewportHeightPx = 1080,
            fovYDegrees = 60f,
            cullWorldAnimeshByScreenSize = false,
        )
        assertTrue(
            "World Animesh must stay exempt when cullWorldAnimeshByScreenSize is false",
            defaultResult.candidates.any { it.obj.localId == 42L },
        )

        val gatedResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = cam.x,
            camY = cam.y,
            camZ = cam.z,
            drawDistanceMeters = 256f,
            culler = culler,
            filter = RenderDebugFilter(),
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            minScreenSizePx = 3.0f,
            viewportHeightPx = 1080,
            fovYDegrees = 60f,
            cullWorldAnimeshByScreenSize = true,
        )
        assertFalse(
            "Tiny distant world Animesh must cull when cullWorldAnimeshByScreenSize is true",
            gatedResult.candidates.any { it.obj.localId == 42L },
        )
        assertEquals(1, gatedResult.culledCount)
    }

    @Test
    fun `BackgroundFramePrepWorker invalidates cache on JellyDoll version, Animesh cull flag, and draw quota changes`() {
        val cam = Vec3(128f, 128f, 25f)
        val filter = RenderDebugFilter()
        val prepared = BackgroundFramePrepWorker.PreparedScene(
            sceneVersion = 5L,
            camPos = cam,
            drawDistanceMeters = 128f,
            isMouselook = false,
            filter = filter,
            selfLocalId = 1L,
            culling = SceneCullingResult(emptyList(), 0, 0, 0, emptySet()),
            jellyDollStateVersion = 3L,
            cullWorldAnimeshByScreenSize = true,
            maxDrawnObjects = 350,
            minWorldGeometryShare = 0.40f,
        )

        assertTrue(
            prepared.matches(
                sceneVersion = 5L,
                camPos = cam,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = 1L,
                jellyDollStateVersion = 3L,
                cullWorldAnimeshByScreenSize = true,
                maxDrawnObjects = 350,
                minWorldGeometryShare = 0.40f,
            ),
        )
        assertFalse(
            prepared.matches(
                sceneVersion = 5L,
                camPos = cam,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = 1L,
                jellyDollStateVersion = 4L,
                cullWorldAnimeshByScreenSize = true,
                maxDrawnObjects = 350,
                minWorldGeometryShare = 0.40f,
            ),
        )
        assertFalse(
            prepared.matches(
                sceneVersion = 5L,
                camPos = cam,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = 1L,
                jellyDollStateVersion = 3L,
                cullWorldAnimeshByScreenSize = false,
                maxDrawnObjects = 350,
                minWorldGeometryShare = 0.40f,
            ),
        )
        assertFalse(
            prepared.matches(
                sceneVersion = 5L,
                camPos = cam,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = 1L,
                jellyDollStateVersion = 3L,
                cullWorldAnimeshByScreenSize = true,
                maxDrawnObjects = 175,
                minWorldGeometryShare = 0.40f,
            ),
        )
        assertFalse(
            prepared.matches(
                sceneVersion = 5L,
                camPos = cam,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = 1L,
                jellyDollStateVersion = 3L,
                cullWorldAnimeshByScreenSize = true,
                maxDrawnObjects = 350,
                minWorldGeometryShare = 0.35f,
            ),
        )

        // End-to-end schedule + consumeIfFresh forwards cullWorldAnimeshByScreenSize.
        val scene = SceneStore()
        val tinyWorldAnimesh = SimObject(
            localId = 77L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(128f, 228f, 25f),
            scale = Vec3(0.05f, 0.05f, 0.05f),
            sculpt = SculptInfo(UUID.randomUUID(), type = 5),
            isAnimesh = true,
        )
        scene.putForTest(tinyWorldAnimesh)
        val worker = BackgroundFramePrepWorker("test-crowd-quota-prep")
        try {
            val culler = FrustumCuller.fromCamera(
                CameraPose(cam, Vec3(128f, 228f, 25f), fovYDegrees = 60f),
                aspect = 16f / 9f,
                near = 0.25f,
                far = 256f,
            )
            worker.schedule(
                scene = scene,
                camPos = cam,
                drawDistanceMeters = 256f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                minScreenSizePx = 3.0f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                jellyDollStateVersion = 2L,
                cullWorldAnimeshByScreenSize = true,
                maxDrawnObjects = 175,
                minWorldGeometryShare = 0.40f,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))

            assertNull(
                "Stale jellyDollStateVersion must miss cache",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = cam,
                    drawDistanceMeters = 256f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    minScreenSizePx = 3.0f,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    jellyDollStateVersion = 3L,
                    cullWorldAnimeshByScreenSize = true,
                    maxDrawnObjects = 175,
                    minWorldGeometryShare = 0.40f,
                ),
            )

            val fresh = worker.consumeIfFresh(
                sceneVersion = scene.structuralVersion,
                camPos = cam,
                drawDistanceMeters = 256f,
                isMouselook = false,
                filter = filter,
                selfLocalId = null,
                minScreenSizePx = 3.0f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                jellyDollStateVersion = 2L,
                cullWorldAnimeshByScreenSize = true,
                maxDrawnObjects = 175,
                minWorldGeometryShare = 0.40f,
            )
            assertNotNull(fresh)
            assertTrue(fresh!!.candidates.isEmpty())
        } finally {
            worker.shutdown()
        }
    }
}
