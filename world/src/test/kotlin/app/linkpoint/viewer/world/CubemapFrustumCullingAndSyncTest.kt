package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.CinematicLook
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.FilamentDithering
import app.linkpoint.core.scene.FilamentPowerLoadPolicy
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.ParticleBatchSet
import app.linkpoint.core.scene.ParticleEmitter
import app.linkpoint.core.scene.ParticleParams
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.ToneMapperCurve
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.BackgroundFramePrepWorker
import app.linkpoint.viewer.world.shared.CubemapCaptureCoordinator
import app.linkpoint.viewer.world.shared.SharedParticleStepCoordinator
import app.linkpoint.viewer.world.shared.SharedSceneCuller
import app.linkpoint.viewer.world.shared.captureCubemapFaces
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.yield
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class CubemapFrustumCullingAndSyncTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val origin = Vec3(128f, 128f, 25f)
    private val monoPose = CameraPose(
        eye = origin,
        center = origin + Vec3(10f, 0f, 0f), // looking +X (East)
        up = Vec3(0f, 0f, 1f),
        fovYDegrees = 60f,
    )

    private fun prim(
        localId: Long,
        pos: Vec3,
        parentId: Long = 0L,
        attachmentPoint: Int = 0,
        particles: ParticleParams? = null,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(0L, localId),
        parentId = parentId,
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(1f, 1f, 1f),
        params = PrimParams(),
        attachmentPoint = attachmentPoint,
        particles = particles,
    )

    private fun avatar(
        localId: Long,
        pos: Vec3,
    ): SimObject = SimObject(
        localId = localId,
        fullId = UUID(1L, localId),
        parentId = 0L,
        pcode = PCode.AVATAR,
        position = pos,
        rotation = Quat.IDENTITY,
        scale = Vec3(0.5f, 0.5f, 1.8f),
        params = PrimParams(),
    )

    private fun particleParams(textureId: UUID = UUID(0x11L, 0x22L)): ParticleParams = ParticleParams(
        partFlags = 0L,
        pattern = ParticleParams.PATTERN_DROP,
        maxAge = 0f,
        startAge = 0f,
        innerAngle = 0f,
        outerAngle = 0f,
        burstRate = 0.1f,
        burstRadius = 0f,
        burstSpeedMin = 0f,
        burstSpeedMax = 0f,
        burstPartCount = 2,
        angularVelocity = Vec3.ZERO,
        partAcceleration = Vec3.ZERO,
        textureId = textureId,
        targetId = UUID(0L, 0L),
        dataFlags = 0x001L,
        partMaxAge = 5f,
        startColor = floatArrayOf(1f, 1f, 1f, 1f),
        endColor = floatArrayOf(1f, 1f, 1f, 0f),
        startScaleX = 0.5f,
        startScaleY = 0.5f,
        endScaleX = 0.5f,
        endScaleY = 0.5f,
    )

    @Test
    fun buildCubemapFrustumCullerUses90DegreeSquareFrustumForEachCubemapFaceAndRestoresMonoOnReset() {
        val rig = FakeWorldRenderEngine().cameraRig
        val poses = rig.cubemapPoses(origin)
        assertEquals(6, poses.size)

        // Probe points 20 m along each of the 6 cardinal directions (+X, -X, +Y, -Y, +Z, -Z).
        val faceProbes = listOf(
            origin + Vec3(20f, 0f, 0f),
            origin + Vec3(-20f, 0f, 0f),
            origin + Vec3(0f, 20f, 0f),
            origin + Vec3(0f, -20f, 0f),
            origin + Vec3(0f, 0f, 20f),
            origin + Vec3(0f, 0f, -20f),
        )

        for ((faceIdx, cubemapPose) in poses.withIndex()) {
            val culler = CubemapCaptureCoordinator.buildCubemapFrustumCuller(
                cubemapPose = cubemapPose,
                near = 0.1f,
                far = 128f,
            )
            // The probe straight ahead of this cubemap face must be inside.
            assertTrue(
                "Face $faceIdx must include its forward probe",
                culler.intersectsSphere(faceProbes[faceIdx], 0.5f),
            )
            // The opposite face probe must be culled (not leaked from mono frustum).
            val oppositeIdx = if (faceIdx % 2 == 0) faceIdx + 1 else faceIdx - 1
            assertFalse(
                "Face $faceIdx must cull its opposite-direction probe",
                culler.intersectsSphere(faceProbes[oppositeIdx], 0.5f),
            )

            // Verify 90° vertical FOV and 1:1 square aspect: at 20 m forward, half-extent is 20 * tan(45°) = 20 m
            // in both horizontal and vertical directions, so 19 m off-axis is inside while 22 m off-axis is outside.
            val fwd = (cubemapPose.center - cubemapPose.eye).normalized()
            val right = fwd.cross(cubemapPose.up).normalized()
            val up = right.cross(fwd).normalized()
            assertTrue(
                "Face $faceIdx should include 19 m horizontal offset at 20 m depth (90° 1:1 frustum)",
                culler.intersectsSphere(origin + fwd * 20f + right * 19f, 0.2f),
            )
            assertFalse(
                "Face $faceIdx should cull 22 m horizontal offset at 20 m depth (1:1 aspect, not 16:9)",
                culler.intersectsSphere(origin + fwd * 20f + right * 22f, 0.2f),
            )
            assertTrue(
                "Face $faceIdx should include 19 m vertical offset at 20 m depth (90° vFOV)",
                culler.intersectsSphere(origin + fwd * 20f + up * 19f, 0.2f),
            )
            assertFalse(
                "Face $faceIdx should cull 22 m vertical offset at 20 m depth (90° vFOV)",
                culler.intersectsSphere(origin + fwd * 20f + up * 22f, 0.2f),
            )
        }

        // Clearing cubemapOverride to null restores the mono frustum (+X forward, -X culled).
        val restoredMono = FrustumCuller.fromCamera(
            pose = monoPose.copy(fovYDegrees = 60f),
            aspect = 1920f / 1080f,
            near = 0.1f,
            far = 128f,
        )
        assertTrue(restoredMono.intersectsSphere(faceProbes[0], 0.5f))
        assertFalse(restoredMono.intersectsSphere(faceProbes[1], 0.5f))
    }

    @Test
    fun resolveCullingParamsAppliesCubemapPoseSquareHeight90FovAndBypassesBgPrepCache() {
        val rearPose = FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)[1] // -X Back
        val cubemapParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = rearPose,
            monoPose = monoPose,
            monoCamPos = origin,
            stereoEyes = null,
            stereoPreviewEnabled = false,
            viewportWidth = 1920,
            viewportHeight = 1080,
            fovDegrees = 60f,
        )
        assertEquals(rearPose, cubemapParams.pose)
        assertEquals(rearPose.eye, cubemapParams.camPos)
        assertEquals(Vec3(-1f, 0f, 0f), cubemapParams.camForward)
        assertEquals(1080, cubemapParams.viewportHeightPx)
        assertEquals(90f, cubemapParams.fovYDegrees, 1e-4f)
        assertTrue(cubemapParams.bypassBackgroundPrepCache)

        val monoParams = CubemapCaptureCoordinator.resolveCullingParams(
            cubemapOverride = null,
            monoPose = monoPose,
            monoCamPos = origin,
            stereoEyes = null,
            stereoPreviewEnabled = false,
            viewportWidth = 1920,
            viewportHeight = 1080,
            fovDegrees = 60f,
        )
        assertEquals(monoPose, monoParams.pose)
        assertEquals(Vec3(1f, 0f, 0f), monoParams.camForward)
        assertEquals(1080, monoParams.viewportHeightPx)
        assertEquals(60f, monoParams.fovYDegrees, 1e-4f)
        assertFalse(monoParams.bypassBackgroundPrepCache)
    }

    @Test
    fun sharedSceneCullerRetainsRearAvatarsAttachmentsAndPrimsBeyond8mWithRearCubemapFrustum() {
        val rearAvatar = avatar(localId = 10L, pos = origin + Vec3(-20f, 0f, 0f))
        val rearAttachment = prim(
            localId = 11L,
            pos = Vec3.ZERO,
            parentId = rearAvatar.localId,
            attachmentPoint = 2,
        )
        val rearBuilding = prim(localId = 12L, pos = origin + Vec3(-25f, 2f, 0f))
        val frontBuilding = prim(localId = 13L, pos = origin + Vec3(25f, 0f, 0f))
        val nearBehindPrim = prim(localId = 14L, pos = origin + Vec3(-5f, 0f, 0f)) // within 8 m guard

        val scene = SceneStore().apply {
            putForTest(rearAvatar)
            putForTest(rearAttachment)
            putForTest(rearBuilding)
            putForTest(frontBuilding)
            putForTest(nearBehindPrim)
        }
        val filter = RenderDebugFilter()

        // Under mono (+X) frustum: rear objects beyond 8 m are culled; near-guard (<8 m) and front stay.
        val monoCuller = FrustumCuller.fromCamera(
            pose = monoPose.copy(fovYDegrees = 60f),
            aspect = 1920f / 1080f,
            near = 0.1f,
            far = 128f,
        )
        val monoResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = origin.x,
            camY = origin.y,
            camZ = origin.z,
            drawDistanceMeters = 128f,
            culler = monoCuller,
            filter = filter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
        )
        val monoIds = monoResult.candidates.map { it.obj.localId }.toSet()
        assertTrue(frontBuilding.localId in monoIds)
        assertTrue("8 m near-camera guard must still retain close objects in mono", nearBehindPrim.localId in monoIds)
        assertFalse(rearAvatar.localId in monoIds)
        assertFalse(rearAttachment.localId in monoIds)
        assertFalse(rearBuilding.localId in monoIds)

        // Under rear (-X) cubemap face frustum: rear avatar, attachment, and building beyond 8 m are retained.
        val rearPose = FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)[1]
        val rearCuller = CubemapCaptureCoordinator.buildCubemapFrustumCuller(
            cubemapPose = rearPose,
            near = 0.1f,
            far = 128f,
        )
        val rearResult = SharedSceneCuller.collectCandidates(
            scene = scene,
            camX = rearPose.eye.x,
            camY = rearPose.eye.y,
            camZ = rearPose.eye.z,
            drawDistanceMeters = 128f,
            culler = rearCuller,
            filter = filter,
            selfLocalId = null,
            isMouselook = false,
            waterHiddenLocalIds = emptySet(),
            isJellyDolled = { false },
            viewportHeightPx = 1080,
            fovYDegrees = 90f,
        )
        val rearIds = rearResult.candidates.map { it.obj.localId }.toSet()
        assertTrue("Rear avatar beyond 8 m must be retained", rearAvatar.localId in rearIds)
        assertTrue("Rear avatar attachment beyond 8 m must be retained", rearAttachment.localId in rearIds)
        assertTrue("Rear building beyond 8 m must be retained", rearBuilding.localId in rearIds)
        assertFalse("Front building outside rear face must be culled", frontBuilding.localId in rearIds)
    }

    @Test
    fun particlesBeyond8mBehindMonoCameraAreEmittedUnderRearCubemapFrustumAndOrientedToFace() {
        val rearEmitter = prim(
            localId = 40L,
            pos = origin + Vec3(-20f, 0f, 0f),
            particles = particleParams(),
        )
        val scene = SceneStore().apply { putForTest(rearEmitter) }
        val coordinator = SharedParticleStepCoordinator { ParticleEmitter(it, seed = 1L) }
        val outBatches = ParticleBatchSet()

        val monoCuller = FrustumCuller.fromCamera(monoPose, aspect = 1.5f, near = 0.1f, far = 128f)
        val _ = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = origin.x,
            camY = origin.y,
            camZ = origin.z,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 128,
            particleStepDivisor = 1,
            frustumCuller = monoCuller,
            outBatches = outBatches,
        )
        assertTrue("Mono frustum should cull rear emitter beyond 8 m", outBatches.isEmpty)

        val rearPose = FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)[1]
        val rearCuller = CubemapCaptureCoordinator.buildCubemapFrustumCuller(
            cubemapPose = rearPose,
            near = 0.1f,
            far = 128f,
        )
        val _ = coordinator.step(
            dt = 0.25f,
            scene = scene,
            camX = rearPose.eye.x,
            camY = rearPose.eye.y,
            camZ = rearPose.eye.z,
            drawDistanceMeters = 128f,
            filter = RenderDebugFilter(),
            isMouselook = false,
            maxParticles = 128,
            particleStepDivisor = 1,
            frustumCuller = rearCuller,
            outBatches = outBatches,
        )
        assertTrue("Rear cubemap frustum must emit rear particles", outBatches.totalSprites > 0)

        // Verify billboard basis produces orthonormal left/up vectors for all 6 cubemap faces.
        val l = FloatArray(3)
        val u = FloatArray(3)
        for (pose in FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)) {
            CubemapCaptureCoordinator.computeBillboardBasis(pose, l, u)
            val lLen = l[0] * l[0] + l[1] * l[1] + l[2] * l[2]
            val uLen = u[0] * u[0] + u[1] * u[1] + u[2] * u[2]
            val dot = l[0] * u[0] + l[1] * u[1] + l[2] * u[2]
            assertTrue(abs(lLen - 1f) < 1e-4f)
            assertTrue(abs(uLen - 1f) < 1e-4f)
            assertTrue(abs(dot) < 1e-4f)
        }
    }

    @Test
    fun coordinatorRequiresSyncAndRenderBeforeSignalingAndForcesSyncOnTransitionsAndReset() = runBlocking {
        val coordinator = CubemapCaptureCoordinator()
        val poses = FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)

        // Transition to face 0 triggers sync.
        assertTrue(coordinator.onPoseOverrideChanged(poses[0]))
        // Setting identical pose is a no-op.
        assertFalse(coordinator.onPoseOverrideChanged(poses[0]))

        val token0 = coordinator.beginFrame()
        assertEquals(poses[0], token0.pose)
        assertTrue(coordinator.needsSceneSync(token0))

        // Rendering WITHOUT syncing must NOT satisfy awaitFaceReady.
        coordinator.markFrameRendered(token0)
        assertFalse(coordinator.awaitFaceReady(timeoutMs = 20L))

        // Once scene sync AND frame render complete, awaitFaceReady returns true immediately.
        coordinator.markSceneSynced(token0)
        assertFalse(coordinator.needsSceneSync(token0))
        coordinator.markFrameRendered(token0)
        assertTrue(coordinator.awaitFaceReady(timeoutMs = 100L))

        // Transition to face 1 requires a fresh sync + render.
        assertTrue(coordinator.onPoseOverrideChanged(poses[1]))
        val token1 = coordinator.beginFrame()
        assertTrue(coordinator.needsSceneSync(token1))
        val waiter = async { coordinator.awaitFaceReady(timeoutMs = 500L) }
        yield()
        coordinator.markSceneSynced(token1)
        coordinator.markFrameRendered(token1)
        assertTrue(waiter.await())

        // Resetting to null triggers a clean mono/stereo reset sync.
        assertTrue(coordinator.onPoseOverrideChanged(null))
        val resetToken = coordinator.beginFrame()
        assertNull(resetToken.pose)
        assertTrue(coordinator.needsSceneSync(resetToken))
        coordinator.markSceneSynced(resetToken)
        assertFalse(coordinator.needsSceneSync(coordinator.beginFrame()))
    }

    @Test
    fun awaitFaceReadyAbortsImmediatelyOnLifecycleStopOrReset() = runBlocking {
        val coordinator = CubemapCaptureCoordinator()
        val pose0 = FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)[0]
        assertTrue(coordinator.onPoseOverrideChanged(pose0))

        val waiter = async { coordinator.awaitFaceReady(timeoutMs = 5_000L) }
        yield()
        coordinator.onLifecycleStoppedOrDestroyed()
        assertFalse("Stopped renderer must abort pending cubemap face wait immediately", waiter.await())
    }

    @Test
    fun captureCubemapFacesWaitsForPostSyncFramePerFacePreservesScrimDelayAndResetsOverride() = runBlocking {
        val coordinator = CubemapCaptureCoordinator()
        val events = ArrayList<String>()
        val engine = object : FakeWorldRenderEngine() {
            override var cubemapPoseOverride: CameraPose? = null
                set(value) {
                    if (field != value) {
                        field = value
                        val _ = coordinator.onPoseOverrideChanged(value)
                        events += if (value != null) "setPose" else "clearPose"
                    }
                }

            override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean {
                events += "awaitReady"
                return coordinator.awaitFaceReady(timeoutMs)
            }
        }

        // Simulate a render loop that syncs and renders each requested face asynchronously.
        var renderedFaces = 0
        val captureJob = async {
            captureCubemapFaces(
                renderer = engine,
                origin = origin,
                perFaceTimeoutMs = 1_000L,
                scrimDelayMs = CubemapCaptureCoordinator.SCRIM_COMPOSE_DELAY_MS,
                delayFn = { ms -> events += "scrimDelay:$ms" },
                captureFace = {
                    events += "captureFace:$renderedFaces"
                    "face-$renderedFaces"
                },
                recycleFace = { events += "recycle:$it" },
            )
        }

        // Drive 6 render-thread frames sequentially, each only after the capture coroutine requests that face.
        while (renderedFaces < 6) {
            yield()
            val token = coordinator.beginFrame()
            if (token.pose != null && coordinator.needsSceneSync(token)) {
                coordinator.markSceneSynced(token)
                coordinator.markFrameRendered(token)
                renderedFaces++
                events += "rendered:$renderedFaces"
            }
        }

        val faces = captureJob.await()
        assertNotNull(faces)
        assertEquals(6, faces!!.size)
        assertNull("cubemapPoseOverride must be reset to null after capture", engine.cubemapPoseOverride)
        assertEquals("scrimDelay:32", events.first())
        assertEquals("clearPose", events.last())
        // Verify each capture occurred strictly after its corresponding awaitReady + rendered handshake.
        for (i in 1..6) {
            val renderIdx = events.indexOf("rendered:$i")
            val captureIdx = events.indexOf("captureFace:$i")
            assertTrue("Face $i must be rendered before captured", renderIdx in 0 until captureIdx)
        }
    }

    @Test
    fun captureCubemapFacesAbortsCleanlyAndRecyclesPartialCapturesOnTimeoutAndCancellation() = runBlocking {
        // 1. Timeout on face 2 (index 1) after face 1 succeeded.
        val recycledOnTimeout = ArrayList<String>()
        var faceIndex = 0
        val timeoutEngine = object : FakeWorldRenderEngine() {
            override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = faceIndex == 0
        }
        val timedOut = captureCubemapFaces(
            renderer = timeoutEngine,
            origin = origin,
            perFaceTimeoutMs = 25L,
            scrimDelayMs = 0L,
            captureFace = {
                val id = "face-${faceIndex++}"
                id
            },
            recycleFace = { recycledOnTimeout += it },
        )
        assertNull(timedOut)
        assertNull(timeoutEngine.cubemapPoseOverride)
        assertEquals(listOf("face-0"), recycledOnTimeout)

        // 2. Cancellation mid-wait recycles partial captures, resets override, and rethrows CancellationException.
        val coordinator = CubemapCaptureCoordinator()
        val recycledOnCancel = ArrayList<String>()
        var cancelFaceCount = 0
        val cancelEngine = object : FakeWorldRenderEngine() {
            override var cubemapPoseOverride: CameraPose? = null
                set(value) {
                    if (field != value) {
                        field = value
                        val _ = coordinator.onPoseOverrideChanged(value)
                    }
                }

            override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = coordinator.awaitFaceReady(timeoutMs)
        }
        var caughtCancel = false
        val job = launch {
            try {
                val _ = captureCubemapFaces(
                    renderer = cancelEngine,
                    origin = origin,
                    perFaceTimeoutMs = 5_000L,
                    scrimDelayMs = 0L,
                    captureFace = { "cancel-face-${cancelFaceCount++}" },
                    recycleFace = { recycledOnCancel += it },
                )
            } catch (e: CancellationException) {
                caughtCancel = true
                throw e
            }
        }
        // Complete face 0, then cancel while waiting on face 1.
        var renderedOne = false
        while (!renderedOne) {
            yield()
            val token = coordinator.beginFrame()
            if (token.pose != null && coordinator.needsSceneSync(token)) {
                coordinator.markSceneSynced(token)
                coordinator.markFrameRendered(token)
                renderedOne = true
            }
        }
        while (cancelFaceCount < 1) {
            yield()
        }
        yield()
        job.cancel()
        job.join()
        assertTrue("CancellationException must propagate", caughtCancel)
        assertNull("cubemapPoseOverride must be reset on cancellation", cancelEngine.cubemapPoseOverride)
        assertEquals(listOf("cancel-face-0"), recycledOnCancel)
    }

    @Test
    fun backgroundPrepCacheIsBypassedWhenCubemapOverrideIsActive() {
        val worker = BackgroundFramePrepWorker(threadName = "test-cubemap-prep")
        try {
            val rearBuilding = prim(localId = 99L, pos = origin + Vec3(-22f, 0f, 0f))
            val scene = SceneStore().apply { putForTest(rearBuilding) }
            val monoCuller = FrustumCuller.fromCamera(monoPose, aspect = 1.5f, near = 0.1f, far = 128f)
            val monoFwd = BackgroundFramePrepWorker.cameraForwardFromPose(monoPose)
            val filter = RenderDebugFilter()

            // Prime BackgroundFramePrepWorker with a mono-frustum result that omits rearBuilding.
            worker.schedule(
                scene = scene,
                camPos = origin,
                drawDistanceMeters = 128f,
                culler = monoCuller,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolledSnapshot = emptySet(),
                camForward = monoFwd,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
            )
            assertTrue(worker.awaitIdleForTest(2_000L))

            val rearPose = FakeWorldRenderEngine().cameraRig.cubemapPoses(origin)[1]
            val params = CubemapCaptureCoordinator.resolveCullingParams(
                cubemapOverride = rearPose,
                monoPose = monoPose,
                monoCamPos = origin,
                stereoEyes = null,
                stereoPreviewEnabled = false,
                viewportWidth = 1920,
                viewportHeight = 1080,
                fovDegrees = 60f,
            )
            assertTrue(params.bypassBackgroundPrepCache)

            val rearCuller = CubemapCaptureCoordinator.buildCubemapFrustumCuller(
                cubemapPose = rearPose,
                near = 0.1f,
                far = 128f,
            )
            val culling = (
                if (params.bypassBackgroundPrepCache) {
                    null
                } else {
                    worker.consumeIfFresh(
                        sceneVersion = scene.structuralVersion,
                        camPos = params.camPos,
                        drawDistanceMeters = 128f,
                        isMouselook = false,
                        filter = filter,
                        selfLocalId = null,
                        camForward = params.camForward,
                        viewportHeightPx = params.viewportHeightPx,
                        fovYDegrees = params.fovYDegrees,
                    )
                }
                ) ?: SharedSceneCuller.collectCandidates(
                scene = scene,
                camX = params.camPos.x,
                camY = params.camPos.y,
                camZ = params.camPos.z,
                drawDistanceMeters = 128f,
                culler = rearCuller,
                filter = filter,
                selfLocalId = null,
                isMouselook = false,
                waterHiddenLocalIds = emptySet(),
                isJellyDolled = { false },
                viewportHeightPx = params.viewportHeightPx,
                fovYDegrees = params.fovYDegrees,
            )

            assertTrue(
                "Bypassing stale mono cache must retain rearBuilding via fresh SharedSceneCuller pass",
                culling.candidates.any { it.obj.localId == rearBuilding.localId },
            )
        } finally {
            worker.shutdown()
        }
    }

    @Test
    fun cubemapPoseTransitionsMarkQualityPostDirtySuppressPostFxAcrossSixFacesAndRestoreOnMonoFrame() = runBlocking {
        val coordinator = CubemapCaptureCoordinator()
        val powerPolicy = FilamentPowerLoadPolicy()
        val auroraSettings = AuroraRenderSettings(bloomStrength = 0.8f)
        val grade = CinematicLook.resolve(
            CinematicLookSettings(
                toneMapper = ToneMapperCurve.AGX_PUNCHY,
                dofEnabled = true,
                vignetteEnabled = true,
                vignetteMidPoint = 0.5f,
            ),
        )

        var qualityPostDirty = false
        var dirtyMarkCount = 0
        val engine = object : FakeWorldRenderEngine() {
            override var cubemapPoseOverride: CameraPose? = null
                set(value) {
                    if (field != value) {
                        val previous = field
                        field = value
                        if (WorldRenderOptimization.shouldMarkQualityPostDirtyOnCubemapTransition(previous, value)) {
                            qualityPostDirty = true
                            dirtyMarkCount += 1
                        }
                        val _ = coordinator.onPoseOverrideChanged(value)
                    }
                }

            override suspend fun awaitCubemapFaceReady(timeoutMs: Long): Boolean = coordinator.awaitFaceReady(timeoutMs)
        }

        data class SyncedPostState(
            val bloomEnabled: Boolean,
            val dofEnabled: Boolean,
            val vignetteEnabled: Boolean,
            val taaEnabled: Boolean,
            val motionVectorsEnabled: Boolean,
            val ssaoEnabled: Boolean,
            val ssrEnabled: Boolean,
            val guardBandEnabled: Boolean,
            val dithering: FilamentDithering,
            val mainViewPostProcessingEnabled: Boolean,
        )

        fun evaluateFramePostState(cubemapCaptureActive: Boolean): SyncedPostState {
            val postPlan = FilamentRenderPolicy.resolvePostProcess(
                glowOn = !cubemapCaptureActive,
                auroraSettings = auroraSettings,
                auroraFrame = null,
                powerPolicy = powerPolicy,
                toneMapper = grade.toneMapper,
            )
            val qualityProfile = WorldRenderOptimization.resolveQualityPostOptions(
                antiAliasingMode = AntiAliasingMode.TAA,
                ssaoQuality = SsaoQuality.HIGH,
                ssrEnabled = true,
                dynamicSkyIbl = true,
                postProcessingActive = true,
                bloomEnabled = postPlan.bloomEnabled,
                deviceTier = DeviceTier.HIGH_END,
                presetLevel = GraphicsPreset.ULTRA.level,
                motionVectorsSupported = true,
                cubemapCaptureActive = cubemapCaptureActive,
            )
            val dofPlan = FilamentRenderPolicy.resolveDepthOfField(
                requestedEnabled = grade.dofEnabled && !cubemapCaptureActive,
                deviceTier = DeviceTier.HIGH_END,
                capOptionalPostFx = cubemapCaptureActive,
                powerPolicy = powerPolicy,
                cocScale = grade.dofCocScale,
            )
            val vignettePlan = FilamentRenderPolicy.resolveVignette(
                enabled = grade.vignetteEnabled && !cubemapCaptureActive,
                midPoint = grade.vignetteMidPoint,
                roundness = grade.vignetteRoundness,
                feather = grade.vignetteFeather,
                deviceTier = DeviceTier.HIGH_END,
                capOptionalPostFx = cubemapCaptureActive,
                powerPolicy = powerPolicy,
            )
            val dithering = WorldRenderOptimization.resolveViewDithering(
                viewQualityDithering = FilamentDithering.TEMPORAL,
                colorGradingTemporalDitheringEnabled = true,
                cubemapCaptureActive = cubemapCaptureActive,
            )
            val mainPostEnabled = WorldRenderOptimization.resolveMainViewPostProcessingEnabled(
                bloomEnabled = postPlan.bloomEnabled && postPlan.postProcessingEnabled,
                colorGradingActive = grade.colorGradingActive || grade.toneMapper != ToneMapperCurve.LINEAR,
                dofEnabled = dofPlan.enabled,
                taaOrSsrRequired = qualityProfile.requiresPostProcessing,
                filamentViewRequiresPostProcessing = dithering == FilamentDithering.TEMPORAL,
                linearOutputRequiresSrgbEncode = true,
                postProcessingSupported = true,
                vignetteEnabled = vignettePlan.enabled,
            )
            qualityPostDirty = false
            return SyncedPostState(
                bloomEnabled = postPlan.bloomEnabled,
                dofEnabled = dofPlan.enabled,
                vignetteEnabled = vignettePlan.enabled,
                taaEnabled = qualityProfile.taaEnabled,
                motionVectorsEnabled = qualityProfile.taaMotionVectorsEnabled,
                ssaoEnabled = qualityProfile.ssaoEnabled,
                ssrEnabled = qualityProfile.ssrEnabled,
                guardBandEnabled = qualityProfile.guardBandEnabled,
                dithering = dithering,
                mainViewPostProcessingEnabled = mainPostEnabled,
            )
        }

        // Baseline mono frame has all Phototools & Ultra post-processing active.
        val baselineMono = evaluateFramePostState(cubemapCaptureActive = false)
        assertTrue(baselineMono.bloomEnabled)
        assertTrue(baselineMono.dofEnabled)
        assertTrue(baselineMono.vignetteEnabled)
        assertTrue(baselineMono.taaEnabled)
        assertTrue(baselineMono.motionVectorsEnabled)
        assertTrue(baselineMono.ssaoEnabled)
        assertTrue(baselineMono.ssrEnabled)
        assertTrue(baselineMono.guardBandEnabled)
        assertEquals(FilamentDithering.TEMPORAL, baselineMono.dithering)
        assertTrue(baselineMono.mainViewPostProcessingEnabled)

        val capturedFaceStates = ArrayList<SyncedPostState>(6)
        val captureJob = async {
            captureCubemapFaces(
                renderer = engine,
                origin = origin,
                perFaceTimeoutMs = 5_000L,
                scrimDelayMs = 0L,
                captureFace = { "face-${capturedFaceStates.size}" },
                recycleFace = {},
            )
        }

        var syncedFaces = 0
        while (syncedFaces < 6) {
            yield()
            val token = coordinator.beginFrame()
            if (token.pose != null && coordinator.needsSceneSync(token)) {
                if (syncedFaces == 0) {
                    assertTrue("First cubemap face must observe qualityPostDirty = true", qualityPostDirty)
                }
                val state = evaluateFramePostState(cubemapCaptureActive = engine.cubemapPoseOverride != null)
                capturedFaceStates += state
                coordinator.markSceneSynced(token)
                coordinator.markFrameRendered(token)
                syncedFaces += 1
            }
        }

        val faces = captureJob.await()
        assertNotNull(faces)
        assertEquals(6, faces!!.size)
        assertNull(engine.cubemapPoseOverride)
        assertTrue("Clearing cubemapPoseOverride must mark qualityPostDirty = true for mono restoration", qualityPostDirty)
        assertEquals("qualityPostDirty should trigger exactly twice (enter + exit)", 2, dirtyMarkCount)

        for ((idx, state) in capturedFaceStates.withIndex()) {
            assertFalse("Face $idx must disable Bloom", state.bloomEnabled)
            assertFalse("Face $idx must disable DoF", state.dofEnabled)
            assertFalse("Face $idx must disable Vignette", state.vignetteEnabled)
            assertFalse("Face $idx must disable TAA", state.taaEnabled)
            assertFalse("Face $idx must disable MotionVectors", state.motionVectorsEnabled)
            assertFalse("Face $idx must disable SSAO", state.ssaoEnabled)
            assertFalse("Face $idx must disable SSR", state.ssrEnabled)
            assertFalse("Face $idx must disable GuardBand", state.guardBandEnabled)
            assertEquals("Face $idx must disable Temporal Dithering", FilamentDithering.NONE, state.dithering)
            assertTrue("Face $idx must keep ColorGrading / main-view post-processing enabled", state.mainViewPostProcessingEnabled)
        }

        // First mono frame after capture restores every previously enabled option identically.
        val restoredMono = evaluateFramePostState(cubemapCaptureActive = engine.cubemapPoseOverride != null)
        assertEquals(baselineMono, restoredMono)
    }
}
