package app.linkpoint.viewer.world

import app.linkpoint.core.diagnostics.MouselookSelfVisibility
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.AvatarRenderOverride
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CrowdBudgetResolution
import app.linkpoint.viewer.world.shared.CubemapCullingParams
import app.linkpoint.viewer.world.shared.KotlinSoftwareOcclusionRasterizer
import app.linkpoint.viewer.world.shared.OcclusionCullingConfig
import app.linkpoint.viewer.world.shared.OcclusionViewProj
import app.linkpoint.viewer.world.shared.SharedAvatarPoseCoordinator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

class BackgroundFramePrepWorkerCoalescingTest {
    private val selfLocalId = 1L
    private val headMeshId = UUID(10L, 1L)
    private val mouselookFilter = RenderDebugFilter(mouselookSelfVisibility = MouselookSelfVisibility.HIDE_HEAD_ONLY)

    private fun buildSceneWithSelfMesh(): SceneStore {
        val scene = SceneStore()
        scene.putForTest(
            SimObject(
                localId = selfLocalId,
                fullId = UUID(1L, selfLocalId),
                pcode = PCode.AVATAR,
                position = Vec3(128f, 128f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
                params = PrimParams(),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 10L,
                fullId = UUID(0L, 10L),
                parentId = selfLocalId,
                pcode = PCode.PRIM,
                position = Vec3.ZERO,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.3f, 0.3f, 0.3f),
                params = PrimParams(),
                sculpt = SculptInfo(assetId = headMeshId, type = 5),
                attachmentPoint = 40,
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 100L,
                fullId = UUID(2L, 100L),
                pcode = PCode.PRIM,
                position = Vec3(128f, 136f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 2f),
            ),
        )
        return scene
    }

    private fun cullerLookingNorth(camPos: Vec3): FrustumCuller = FrustumCuller.fromCamera(
        CameraPose(camPos, Vec3(camPos.x, camPos.y + 20f, camPos.z), fovYDegrees = 60f),
        aspect = 1.5f,
        near = 0.1f,
        far = 128f,
    )

    @Test
    fun `coalesces overlapping schedule calls while busy and publishes latest pose and version`() {
        val scene = buildSceneWithSelfMesh()
        val worker = BackgroundFramePrepWorker("test-coalesce-latest")
        val job1Started = CountDownLatch(1)
        val releaseJob1 = CountDownLatch(1)
        val job2Runs = AtomicInteger(0)
        val job3Runs = AtomicInteger(0)

        val pose1 = Vec3(128f, 120f, 25f)
        val pose2 = Vec3(128f, 124f, 25f)
        val pose3 = Vec3(128f, 128f, 25f)

        try {
            val initialVer = scene.structuralVersion
            worker.schedule(
                scene = scene,
                camPos = pose1,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose1),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                blacklistVersion = 1L,
                meshDecodeVersion = 1L,
                isHeadRiggedMesh = {
                    job1Started.countDown()
                    val _ = releaseJob1.await(5L, TimeUnit.SECONDS)
                    false
                },
            )
            assertTrue("Job 1 should start executing", job1Started.await(3L, TimeUnit.SECONDS))

            assertTrue(
                "In-flight job 1 should be reported as fresh",
                worker.hasFreshOrInFlight(
                    sceneVersion = initialVer,
                    camPos = pose1,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )
            assertFalse(
                "Drifted pose 2 must not match in-flight job 1",
                worker.hasFreshOrInFlight(
                    sceneVersion = initialVer,
                    camPos = pose2,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            // Queue job 2 while job 1 is running; it should later be overwritten by job 3.
            worker.schedule(
                scene = scene,
                camPos = pose2,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose2),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                blacklistVersion = 1L,
                meshDecodeVersion = 1L,
                isHeadRiggedMesh = {
                    val _ = job2Runs.incrementAndGet()
                    false
                },
            )
            assertTrue(
                "Coalesced pending job 2 should report as fresh for pose 2",
                worker.hasFreshOrInFlight(
                    sceneVersion = initialVer,
                    camPos = pose2,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            // Stream a new object into the scene and submit job 3 to overwrite job 2 in the single pending slot.
            val streamedPrimId = 200L
            scene.putForTest(
                SimObject(
                    localId = streamedPrimId,
                    fullId = UUID(2L, streamedPrimId),
                    pcode = PCode.PRIM,
                    position = Vec3(128f, 140f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(2f, 2f, 2f),
                ),
            )
            val updatedVer = scene.structuralVersion
            assertTrue(updatedVer > initialVer)

            worker.schedule(
                scene = scene,
                camPos = pose3,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose3),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                blacklistVersion = 2L,
                meshDecodeVersion = 3L,
                isHeadRiggedMesh = {
                    val _ = job3Runs.incrementAndGet()
                    false
                },
            )
            assertTrue(
                "Coalesced pending job 3 should report as fresh for pose 3 and updated versions",
                worker.hasFreshOrInFlight(
                    sceneVersion = updatedVer,
                    camPos = pose3,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 2L,
                    meshDecodeVersion = 3L,
                ),
            )
            assertFalse(
                "Overwritten pose 2 should no longer report as fresh",
                worker.hasFreshOrInFlight(
                    sceneVersion = initialVer,
                    camPos = pose2,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            releaseJob1.countDown()
            assertTrue("Worker should drain active and coalesced jobs", worker.awaitIdleForTest(3_000L))

            assertEquals("Intermediate overwritten job 2 must not execute", 0, job2Runs.get())
            assertTrue("Latest coalesced job 3 must execute", job3Runs.get() > 0)

            assertNull(
                "Stale pose 1 must miss after coalesced job 3 publishes",
                worker.consumeIfFresh(
                    sceneVersion = initialVer,
                    camPos = pose1,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 1L,
                    meshDecodeVersion = 1L,
                ),
            )

            val consumed =
                worker.consumeIfFresh(
                    sceneVersion = updatedVer,
                    camPos = pose3,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 2L,
                    meshDecodeVersion = 3L,
                )
            assertNotNull("Latest coalesced pose 3 and versions must hit", consumed)
            assertTrue(
                "Published snapshot must include the newly streamed prim",
                consumed!!.candidates.any { it.obj.localId == streamedPrimId },
            )
            assertFalse(
                "hasFreshOrInFlight must return false once snapshot is consumed",
                worker.hasFreshOrInFlight(
                    sceneVersion = updatedVer,
                    camPos = pose3,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 2L,
                    meshDecodeVersion = 3L,
                ),
            )
        } finally {
            releaseJob1.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `hasFreshOrInFlight detects pose, rotation, and version drift against latest snapshot`() {
        val scene = buildSceneWithSelfMesh()
        val worker = BackgroundFramePrepWorker("test-freshness-drift")
        val camPos = Vec3(128f, 120f, 25f)
        val forwardNorth = Vec3(0f, 1f, 0f)
        val filter = RenderDebugFilter()
        try {
            val ver = scene.structuralVersion
            assertFalse(
                "Empty worker must not report fresh",
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    camForward = forwardNorth,
                ),
            )

            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(camPos),
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                blacklistVersion = 4L,
                camForward = forwardNorth,
                meshDecodeVersion = 5L,
                jellyDollStateVersion = 6L,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))

            // Within position (<= 1.5m) and rotation (~1 deg) tolerance: fresh.
            assertTrue(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = Vec3(128.5f, 120f, 25f),
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 4L,
                    camForward = Vec3(0.01745f, 0.99985f, 0f),
                    meshDecodeVersion = 5L,
                    jellyDollStateVersion = 6L,
                ),
            )

            // Position drift > 1.5m: stale.
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = Vec3(130f, 120f, 25f),
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 4L,
                    camForward = forwardNorth,
                    meshDecodeVersion = 5L,
                    jellyDollStateVersion = 6L,
                ),
            )

            // Rotation drift ~10 deg (> ~4.05 deg): stale.
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 4L,
                    camForward = Vec3(0.1736f, 0.9848f, 0f),
                    meshDecodeVersion = 5L,
                    jellyDollStateVersion = 6L,
                ),
            )

            // Structural version bump: stale.
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver + 1L,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 4L,
                    camForward = forwardNorth,
                    meshDecodeVersion = 5L,
                    jellyDollStateVersion = 6L,
                ),
            )

            // Blacklist version bump: stale.
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 5L,
                    camForward = forwardNorth,
                    meshDecodeVersion = 5L,
                    jellyDollStateVersion = 6L,
                ),
            )

            // Mesh decode version bump: stale.
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 4L,
                    camForward = forwardNorth,
                    meshDecodeVersion = 6L,
                    jellyDollStateVersion = 6L,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `invalidate clears latest snapshot, suppresses in-flight publication, and drops pending request`() {
        val scene = buildSceneWithSelfMesh()
        val worker = BackgroundFramePrepWorker("test-invalidate-pending")
        val job1Started = CountDownLatch(1)
        val releaseJob1 = CountDownLatch(1)
        val pendingJobRuns = AtomicInteger(0)

        val pose0 = Vec3(128f, 118f, 25f)
        val pose1 = Vec3(128f, 122f, 25f)
        val pose2 = Vec3(128f, 126f, 25f)

        try {
            val ver = scene.structuralVersion

            // 1. Publish a snapshot and verify invalidate() clears it.
            worker.schedule(
                scene = scene,
                camPos = pose0,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose0),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
            )
            assertTrue(worker.awaitIdleForTest(3_000L))
            assertTrue(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = pose0,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )
            worker.invalidate()
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = pose0,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = ver,
                    camPos = pose0,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )

            // 2. Start job 1 (held on latch) and queue pending job 2, then invalidate().
            worker.schedule(
                scene = scene,
                camPos = pose1,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose1),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                isHeadRiggedMesh = {
                    job1Started.countDown()
                    val _ = releaseJob1.await(5L, TimeUnit.SECONDS)
                    false
                },
            )
            assertTrue(job1Started.await(3L, TimeUnit.SECONDS))

            worker.schedule(
                scene = scene,
                camPos = pose2,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose2),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                isHeadRiggedMesh = {
                    val _ = pendingJobRuns.incrementAndGet()
                    false
                },
            )

            worker.invalidate()
            assertFalse(
                "invalidate() must clear pending request freshness immediately",
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = pose2,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )

            releaseJob1.countDown()
            assertTrue(worker.awaitIdleForTest(3_000L))

            assertEquals("Pending request cleared by invalidate() must never run", 0, pendingJobRuns.get())
            assertNull(
                "In-flight job 1 invalidated before completion must not publish",
                worker.consumeIfFresh(
                    sceneVersion = ver,
                    camPos = pose1,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )
            assertNull(
                "Cleared pending job 2 must not publish",
                worker.consumeIfFresh(
                    sceneVersion = ver,
                    camPos = pose2,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )
        } finally {
            releaseJob1.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `shutdown clears coalesced pending request and prevents subsequent publications`() {
        val scene = buildSceneWithSelfMesh()
        val worker = BackgroundFramePrepWorker("test-shutdown-pending")
        val job1Started = CountDownLatch(1)
        val releaseJob1 = CountDownLatch(1)
        val pendingJobRuns = AtomicInteger(0)
        val pose1 = Vec3(128f, 120f, 25f)
        val pose2 = Vec3(128f, 125f, 25f)

        try {
            worker.schedule(
                scene = scene,
                camPos = pose1,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose1),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                isHeadRiggedMesh = {
                    job1Started.countDown()
                    val _ = releaseJob1.await(5L, TimeUnit.SECONDS)
                    false
                },
            )
            assertTrue(job1Started.await(3L, TimeUnit.SECONDS))

            worker.schedule(
                scene = scene,
                camPos = pose2,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose2),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                isHeadRiggedMesh = {
                    val _ = pendingJobRuns.incrementAndGet()
                    false
                },
            )

            worker.shutdown()
            releaseJob1.countDown()
            assertTrue(worker.awaitTerminationForTest(3_000L))

            assertEquals("Pending job cleared by shutdown() must never execute", 0, pendingJobRuns.get())
            assertFalse(
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose2,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )
            assertNull(
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = pose1,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                ),
            )
        } finally {
            releaseJob1.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `coalesced pending cull yields executor queue fairness to predictive preload`() {
        val scene = buildSceneWithSelfMesh()
        val preloadTex = UUID.randomUUID()
        scene.putForTest(
            SimObject(
                localId = 300L,
                fullId = UUID(3L, 300L),
                pcode = PCode.PRIM,
                position = Vec3(138f, 118f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(2f, 2f, 2f),
                textures =
                TextureEntry(
                    default = FaceAppearance(preloadTex, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f),
                    faces = emptyMap(),
                ),
            ),
        )
        val worker = BackgroundFramePrepWorker("test-preload-fairness")
        val job1Started = CountDownLatch(1)
        val releaseJob1 = CountDownLatch(1)
        val events = Collections.synchronizedList(ArrayList<String>())
        val pose1 = Vec3(128f, 120f, 25f)
        val pose2 = Vec3(128f, 126f, 25f)
        val preloader = PredictiveTexturePreloader()

        try {
            worker.schedule(
                scene = scene,
                camPos = pose1,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose1),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                isHeadRiggedMesh = {
                    val _ = events.add("cull-1")
                    job1Started.countDown()
                    val _ = releaseJob1.await(5L, TimeUnit.SECONDS)
                    false
                },
            )
            assertTrue(job1Started.await(3L, TimeUnit.SECONDS))

            // Enqueue predictive preload while cull-1 is running, plus coalesce cull-2.
            val preloadScheduled =
                worker.schedulePredictivePreload(
                    preloader = preloader,
                    pose = CameraPose(pose1, Vec3(pose1.x, pose1.y + 20f, pose1.z), fovYDegrees = 60f),
                    aspect = 1.5f,
                    viewportFovDegrees = 60f,
                    drawDistanceMeters = 128f,
                    scene = scene,
                    selfId = null,
                    nowMs = 1_000L,
                    requestMip = { _, _ ->
                        val _ = events.add("preload")
                        true
                    },
                )
            assertTrue("Predictive preload must be accepted while culling is running", preloadScheduled)

            worker.schedule(
                scene = scene,
                camPos = pose2,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(pose2),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                isHeadRiggedMesh = {
                    val _ = events.add("cull-2")
                    false
                },
            )

            releaseJob1.countDown()
            assertTrue(worker.awaitIdleForTest(3_000L))

            val preloadIdx = events.indexOf("preload")
            val cull2Idx = events.indexOf("cull-2")
            assertTrue("Preload must have executed: $events", preloadIdx >= 0)
            assertTrue("Coalesced cull-2 must have executed: $events", cull2Idx >= 0)
            assertTrue("Preload must not be starved behind coalesced cull-2: $events", preloadIdx < cull2Idx)
        } finally {
            releaseJob1.countDown()
            worker.shutdown()
        }
    }

    @Test
    fun `changing avatarOverrides invalidates cached cull key without jellyDollStateVersion flip`() {
        val remoteId = UUID.randomUUID()
        val remoteLocalId = 2L
        val scene = buildSceneWithSelfMesh().apply {
            putForTest(
                SimObject(
                    localId = remoteLocalId,
                    fullId = remoteId,
                    pcode = PCode.AVATAR,
                    position = Vec3(128f, 134f, 25f),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.5f, 0.5f, 1.8f),
                    params = PrimParams(),
                ),
            )
            for (i in 0 until 3) {
                putForTest(
                    SimObject(
                        localId = 30L + i,
                        fullId = UUID(0L, 30L + i),
                        parentId = remoteLocalId,
                        pcode = PCode.PRIM,
                        position = Vec3.ZERO,
                        rotation = Quat.IDENTITY,
                        scale = Vec3(0.3f, 0.3f, 0.3f),
                        params = PrimParams(),
                        attachmentPoint = 2 + i,
                    ),
                )
            }
        }
        val coordinator = SharedAvatarPoseCoordinator()
        val initialOverrideVer = coordinator.avatarOverridesVersion
        val initialJellyVer = coordinator.jellyDollStateVersion

        val worker = BackgroundFramePrepWorker("test-avatar-overrides-invalidation")
        val camPos = Vec3(128f, 126f, 25f)
        val filter = RenderDebugFilter()
        val sceneVer = scene.structuralVersion
        try {
            // Initial pass with empty overrides and cap = 1 drops 2 of remote's 3 attachments.
            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                jellyDollStateVersion = initialJellyVer,
                maxAttachmentsPerAvatar = 1,
                avatarOverrides = coordinator.avatarOverrides,
                avatarOverridesVersion = initialOverrideVer,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))
            assertTrue(
                "Cached result must match initial override version",
                worker.hasFreshOrInFlight(
                    sceneVersion = sceneVer,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    jellyDollStateVersion = initialJellyVer,
                    maxAttachmentsPerAvatar = 1,
                    avatarOverridesVersion = initialOverrideVer,
                ),
            )

            // Flip remote resident to ALWAYS_RENDER without changing jellyDollStateVersion.
            coordinator.avatarOverrides = mapOf(remoteId to AvatarRenderOverride.ALWAYS_RENDER)
            val updatedOverrideVer = coordinator.avatarOverridesVersion
            assertTrue("avatarOverridesVersion must increment when overrides change", updatedOverrideVer > initialOverrideVer)
            assertEquals("jellyDollStateVersion must remain unchanged", initialJellyVer, coordinator.jellyDollStateVersion)

            assertFalse(
                "Cached cull key must invalidate on avatarOverridesVersion change",
                worker.hasFreshOrInFlight(
                    sceneVersion = sceneVer,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    jellyDollStateVersion = initialJellyVer,
                    maxAttachmentsPerAvatar = 1,
                    avatarOverridesVersion = updatedOverrideVer,
                ),
            )
            assertNull(
                "consumeIfFresh must miss when avatarOverridesVersion changes",
                worker.consumeIfFresh(
                    sceneVersion = sceneVer,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    jellyDollStateVersion = initialJellyVer,
                    maxAttachmentsPerAvatar = 1,
                    avatarOverridesVersion = updatedOverrideVer,
                ),
            )

            // Re-schedule with updated overrides -> all 3 remote attachments are kept despite cap = 1.
            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = null,
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                jellyDollStateVersion = initialJellyVer,
                maxAttachmentsPerAvatar = 1,
                avatarOverrides = coordinator.avatarOverrides,
                avatarOverridesVersion = updatedOverrideVer,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))
            val result = worker.consumeIfFresh(
                sceneVersion = sceneVer,
                camPos = camPos,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = selfLocalId,
                jellyDollStateVersion = initialJellyVer,
                maxAttachmentsPerAvatar = 1,
                avatarOverridesVersion = updatedOverrideVer,
            )
            assertNotNull("Fresh result must be returned for updated override version", result)
            val drawnIds = result!!.candidates.map { it.obj.localId }.toSet()
            assertEquals(
                "ALWAYS_RENDER resident must keep all 3 attachments after background re-cull",
                setOf(30L, 31L, 32L),
                setOf(30L, 31L, 32L).filter { it in drawnIds }.toSet(),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `hasFreshOrInFlight and consumeIfFresh treat occlusionEnabled change as cache miss`() {
        val scene = buildSceneWithSelfMesh()
        val worker = BackgroundFramePrepWorker("test-occlusion-cache-key")
        val camPos = Vec3(128f, 120f, 25f)
        val identityVp = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        val enabledOcclusionConfig = OcclusionCullingConfig(
            enabled = true,
            viewProj = identityVp,
            backend = KotlinSoftwareOcclusionRasterizer,
        )

        try {
            // Schedule with occlusion enabled -> cached snapshot has occlusionEnabled = true.
            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(camPos),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                occlusionConfig = enabledOcclusionConfig,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))

            assertTrue(
                "Matching occlusionEnabled=true must be fresh",
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = true,
                ),
            )
            assertFalse(
                "Flipping occlusionEnabled to false must miss hasFreshOrInFlight",
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = false,
                ),
            )
            assertNull(
                "Flipping occlusionEnabled to false must miss consumeIfFresh",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = false,
                ),
            )
            assertNotNull(
                "Matching occlusionEnabled=true must still consume the cached snapshot",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = true,
                ),
            )

            // Schedule with occlusion disabled -> cached snapshot has occlusionEnabled = false.
            worker.schedule(
                scene = scene,
                camPos = camPos,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(camPos),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                occlusionConfig = null,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))

            assertFalse(
                "Flipping occlusionEnabled from false to true must miss hasFreshOrInFlight",
                worker.hasFreshOrInFlight(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = true,
                ),
            )
            assertNull(
                "Flipping occlusionEnabled from false to true must miss consumeIfFresh",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = true,
                ),
            )
            assertNotNull(
                "Matching occlusionEnabled=false must consume the cached snapshot",
                worker.consumeIfFresh(
                    sceneVersion = scene.structuralVersion,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    occlusionEnabled = false,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `peekIfFresh returns cached result without clearing latest and scheduleIfStale skips rescheduling`() {
        val scene = buildSceneWithSelfMesh()
        val worker = BackgroundFramePrepWorker("test-peek-if-fresh")
        val camPos = Vec3(128f, 120f, 25f)
        val forwardNorth = Vec3(0f, 1f, 0f)
        val cullingParams = CubemapCullingParams(
            pose = CameraPose(camPos, Vec3(camPos.x, camPos.y + 20f, camPos.z), fovYDegrees = 60f),
            camPos = camPos,
            camForward = forwardNorth,
            viewportHeightPx = 1080,
            fovYDegrees = 60f,
            bypassBackgroundPrepCache = false,
        )
        val crowdBudget = CrowdBudgetResolution(
            maxNonImpostorAvatars = 24,
            maxActiveWorldAnimesh = 8,
            exemptMaxAvatarComplexity = 100_000,
            maxMorphedRemoteAvatars = 16,
            avatarMorphMaxDistanceMeters = 64f,
            cullWorldAnimeshByScreenSize = false,
            minWorldGeometryShare = 0f,
        )
        try {
            val ver = scene.structuralVersion
            val scheduleCount = AtomicInteger(0)
            worker.scheduleIfStale(
                cullingParams = cullingParams,
                scene = scene,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(camPos),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isAvatarJellyDolled = {
                    scheduleCount.incrementAndGet()
                    false
                },
                blacklistVersion = 2L,
                meshDecodeVersion = 3L,
                jellyDollStateVersion = 4L,
                crowdBudget = crowdBudget,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))
            assertEquals("Initial scheduleIfStale must execute once", 1, scheduleCount.get())

            val firstPeek = worker.peekIfFresh(
                sceneVersion = ver,
                camPos = camPos,
                drawDistanceMeters = 128f,
                isMouselook = true,
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                blacklistVersion = 2L,
                camForward = forwardNorth,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                meshDecodeVersion = 3L,
                jellyDollStateVersion = 4L,
            )
            assertNotNull("First peekIfFresh must hit", firstPeek)
            assertEquals("No pending occlusion queries expected", 0, firstPeek!!.pendingOcclusionCount)

            val secondPeek = worker.peekIfFresh(
                sceneVersion = ver,
                camPos = camPos,
                drawDistanceMeters = 128f,
                isMouselook = true,
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                blacklistVersion = 2L,
                camForward = forwardNorth,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                meshDecodeVersion = 3L,
                jellyDollStateVersion = 4L,
            )
            assertSame("Repeated peekIfFresh must return the same cached snapshot", firstPeek, secondPeek)

            assertTrue(
                "hasFreshOrInFlight must remain true after peekIfFresh when pendingOcclusionCount == 0",
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 2L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 3L,
                    jellyDollStateVersion = 4L,
                ),
            )

            // Calling scheduleIfStale with unchanged inputs must not allocate jellySnapshot or reschedule.
            worker.scheduleIfStale(
                cullingParams = cullingParams,
                scene = scene,
                drawDistanceMeters = 128f,
                culler = cullerLookingNorth(camPos),
                filter = mouselookFilter,
                selfLocalId = selfLocalId,
                isMouselook = true,
                waterHiddenLocalIds = emptySet(),
                isAvatarJellyDolled = {
                    scheduleCount.incrementAndGet()
                    false
                },
                blacklistVersion = 2L,
                meshDecodeVersion = 3L,
                jellyDollStateVersion = 4L,
                crowdBudget = crowdBudget,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))
            assertEquals("scheduleIfStale must skip scheduling when inputs are unchanged after peekIfFresh", 1, scheduleCount.get())

            // invalidate() must still clear latest so peekIfFresh misses.
            worker.invalidate()
            assertNull(
                "peekIfFresh must return null after invalidate()",
                worker.peekIfFresh(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = true,
                    filter = mouselookFilter,
                    selfLocalId = selfLocalId,
                    blacklistVersion = 2L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 3L,
                    jellyDollStateVersion = 4L,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun `peekIfFresh misses and triggers rescheduling on pose, version, or pending occlusion changes`() {
        val scene = SceneStore()
        val camPos = Vec3(128f, 100f, 25f)
        val pose = CameraPose(camPos, Vec3(128f, 128f, 25f), fovYDegrees = 60f)
        val forwardNorth = (pose.center - pose.eye).normalized()
        val culler = FrustumCuller.fromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f)
        val vp = FloatArray(16)
        assertTrue(OcclusionViewProj.buildFromCamera(pose, aspect = 16f / 9f, near = 0.1f, far = 256f, outMatrix = vp))
        scene.putForTest(
            SimObject(
                localId = 200L,
                fullId = UUID(2L, 200L),
                pcode = PCode.PRIM,
                position = Vec3(128f, 112f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(16f, 0.5f, 10f),
                params = PrimParams(),
            ),
        )
        scene.putForTest(
            SimObject(
                localId = 201L,
                fullId = UUID(2L, 201L),
                pcode = PCode.PRIM,
                position = Vec3(128f, 125f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1.5f, 1.5f, 1.5f),
                params = PrimParams(),
            ),
        )
        val filter = RenderDebugFilter()
        val worker = BackgroundFramePrepWorker("test-peek-miss-and-occlusion")
        val occlusionConfig = OcclusionCullingConfig(
            enabled = true,
            viewProj = vp,
            backend = KotlinSoftwareOcclusionRasterizer,
            hysteresisFrames = 2,
        )
        val crowdBudget = CrowdBudgetResolution(
            maxNonImpostorAvatars = 24,
            maxActiveWorldAnimesh = 8,
            exemptMaxAvatarComplexity = 100_000,
            maxMorphedRemoteAvatars = 16,
            avatarMorphMaxDistanceMeters = 64f,
            cullWorldAnimeshByScreenSize = false,
            minWorldGeometryShare = 0f,
        )
        val cullingParams = CubemapCullingParams(
            pose = pose,
            camPos = camPos,
            camForward = forwardNorth,
            viewportHeightPx = 1080,
            fovYDegrees = 60f,
            bypassBackgroundPrepCache = false,
        )
        try {
            val ver = scene.structuralVersion
            worker.schedule(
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
                camForward = forwardNorth,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                meshDecodeVersion = 1L,
                occlusionConfig = occlusionConfig,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))

            // Pass 1 has pendingOcclusionCount == 1: peekIfFresh hits, but hasFreshOrInFlight must stay false
            // so progressive software occlusion refinement schedules pass 2.
            val pass1 = worker.peekIfFresh(
                sceneVersion = ver,
                camPos = camPos,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = null,
                blacklistVersion = 1L,
                camForward = forwardNorth,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                meshDecodeVersion = 1L,
                occlusionEnabled = true,
            )
            assertNotNull("Pass 1 peekIfFresh must hit", pass1)
            assertEquals("Pass 1 must report pending occlusion", 1, pass1!!.pendingOcclusionCount)
            assertFalse(
                "hasFreshOrInFlight must return false when pendingOcclusionCount > 0",
                worker.hasFreshOrInFlight(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 1L,
                    occlusionEnabled = true,
                ),
            )

            // scheduleIfStale must reschedule because pendingOcclusionCount > 0, converging occlusion on pass 2.
            worker.scheduleIfStale(
                cullingParams = cullingParams,
                scene = scene,
                drawDistanceMeters = 128f,
                culler = culler,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isAvatarJellyDolled = { false },
                blacklistVersion = 1L,
                meshDecodeVersion = 1L,
                crowdBudget = crowdBudget,
                occlusionConfig = occlusionConfig,
            )
            assertTrue(worker.awaitIdleForTest(3_000L))
            val pass2 = worker.peekIfFresh(
                sceneVersion = ver,
                camPos = camPos,
                drawDistanceMeters = 128f,
                isMouselook = false,
                filter = filter,
                selfLocalId = null,
                blacklistVersion = 1L,
                camForward = forwardNorth,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                meshDecodeVersion = 1L,
                occlusionEnabled = true,
            )
            assertNotNull("Pass 2 peekIfFresh must hit", pass2)
            assertEquals("Pass 2 must converge occlusion", 1, pass2!!.occludedCount)
            assertEquals("Pass 2 must have zero pending occlusion", 0, pass2.pendingOcclusionCount)

            // Verify peekIfFresh misses when camera pose, sceneVersion, meshDecodeVersion, or blacklistVersion changes.
            assertNull(
                "Camera pose drift > 1.5m must miss peekIfFresh",
                worker.peekIfFresh(
                    sceneVersion = ver,
                    camPos = Vec3(camPos.x + 2.5f, camPos.y, camPos.z),
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 1L,
                    occlusionEnabled = true,
                ),
            )
            assertNull(
                "Changed sceneVersion must miss peekIfFresh",
                worker.peekIfFresh(
                    sceneVersion = ver + 1L,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 1L,
                    occlusionEnabled = true,
                ),
            )
            assertNull(
                "Changed meshDecodeVersion must miss peekIfFresh",
                worker.peekIfFresh(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 1L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 2L,
                    occlusionEnabled = true,
                ),
            )
            assertNull(
                "Changed blacklistVersion must miss peekIfFresh",
                worker.peekIfFresh(
                    sceneVersion = ver,
                    camPos = camPos,
                    drawDistanceMeters = 128f,
                    isMouselook = false,
                    filter = filter,
                    selfLocalId = null,
                    blacklistVersion = 2L,
                    camForward = forwardNorth,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    meshDecodeVersion = 1L,
                    occlusionEnabled = true,
                ),
            )
        } finally {
            worker.shutdown()
        }
    }
}
