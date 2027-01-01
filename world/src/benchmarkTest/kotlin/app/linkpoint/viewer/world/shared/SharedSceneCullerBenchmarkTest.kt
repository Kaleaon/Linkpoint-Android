package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.diagnostics.RenderDebugFilter
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic JVM benchmark for [SharedSceneCuller.collectCandidates] and
 * [SharedSceneCuller.selectDrawBudgetCandidates] over a mixed scene of avatars, body attachments,
 * and world prims/meshes with frustum culling and screen-size culling enabled.
 */
class SharedSceneCullerBenchmarkTest {

    @Test
    fun benchmarkCollectCandidatesAndDrawBudgetSelection() {
        val scene = SceneStore()
        val allObjects = ArrayList<SimObject>(1_650)

        val selfAvatarId = UUID(0x1000L, 1L)
        val selfLocalId = 1L
        val avatarCount = 30
        val attachmentsPerAvatar = 4
        val worldObjectCount = 1_500

        // Avatars distributed around the camera in a 256x256 region.
        for (a in 0 until avatarCount) {
            val localId = (a + 1).toLong()
            val angle = (a * 2.0 * Math.PI / avatarCount).toFloat()
            val radius = if (a == 0) 0f else 6f + (a % 10) * 9f
            val avatar = SimObject(
                localId = localId,
                fullId = if (a == 0) selfAvatarId else UUID(0x1000L, localId),
                pcode = PCode.AVATAR,
                position = Vec3(128f + cos(angle) * radius, 128f + sin(angle) * radius, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            )
            scene.putForTest(avatar)
            val _ = allObjects.add(avatar)

            for (attIdx in 0 until attachmentsPerAvatar) {
                val attLocalId = 10_000L + a * 16L + attIdx
                val attachment = SimObject(
                    localId = attLocalId,
                    fullId = UUID(0x2000L, attLocalId),
                    parentId = localId,
                    pcode = PCode.PRIM,
                    position = Vec3(0f, 0f, 0.2f * attIdx),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.35f, 0.35f, 0.35f),
                    attachmentPoint = 1 + (attIdx % 10),
                    sculpt = if (attIdx % 2 == 0) SculptInfo(UUID(0x3000L, attLocalId), type = 5) else null,
                )
                scene.putForTest(attachment)
                val _ = allObjects.add(attachment)
            }
        }

        // World prims and meshes across the region so ~30-45% pass frustum & distance culling.
        for (i in 0 until worldObjectCount) {
            val localId = 100_000L + i.toLong()
            val angle = (i * 2.399963f) // golden angle distribution around camera
            val radius = 8f + (i % 96).toFloat()
            val x = 128f + cos(angle) * radius
            val y = 128f + sin(angle) * radius
            val z = 22f + (i % 16).toFloat() * 0.75f
            val scale = 0.5f + (i % 9) * 0.45f
            val obj = SimObject(
                localId = localId,
                fullId = UUID(0x4000L, localId),
                pcode = PCode.PRIM,
                position = Vec3(x, y, z),
                rotation = Quat.IDENTITY,
                scale = Vec3(scale, scale, scale),
                sculpt = if (i % 3 == 0) SculptInfo(UUID(0x5000L, localId), type = 5) else null,
            )
            scene.putForTest(obj)
            val _ = allObjects.add(obj)
        }

        val poseCount = 8
        val poses = List(poseCount) { idx ->
            val angle = (idx * 2.0 * Math.PI / poseCount).toFloat()
            val eye = Vec3(128f, 128f, 27f)
            val center = Vec3(eye.x + cos(angle) * 32f, eye.y + sin(angle) * 32f, 25f)
            CameraPose(eye = eye, center = center, up = Vec3(0f, 0f, 1f), fovYDegrees = 60f)
        }
        val cullers = List(poseCount) { idx ->
            FrustumCuller.fromCamera(
                poses[idx],
                aspect = 16f / 9f,
                near = 0.1f,
                far = 192f,
            )
        }
        val occlusionConfigs = List(poseCount) { idx ->
            val vp = FloatArray(16)
            assertTrue(
                "Expected valid view-projection matrix for camera pose $idx",
                OcclusionViewProj.buildFromCamera(
                    pose = poses[idx],
                    aspect = 16f / 9f,
                    near = 0.1f,
                    far = 192f,
                    outMatrix = vp,
                ),
            )
            OcclusionCullingConfig(
                enabled = true,
                viewProj = vp,
                backend = KotlinSoftwareOcclusionRasterizer,
            )
        }
        val filter = RenderDebugFilter()
        val waterHidden = emptySet<Long>()
        val priorVisible = HashSet<Long>(512)
        val scratch = SharedSceneCuller.Scratch()
        val initialResult = SharedSceneCuller.collectCandidates(
            all = allObjects,
            scene = scene,
            camX = 128f,
            camY = 128f,
            camZ = 27f,
            drawDistanceMeters = 128f,
            culler = cullers.first(),
            filter = filter,
            selfLocalId = selfLocalId,
            isMouselook = false,
            waterHiddenLocalIds = waterHidden,
            isJellyDolled = { false },
            selfAvatarId = selfAvatarId,
            minScreenSizePx = 4f,
            viewportHeightPx = 1080,
            fovYDegrees = 60f,
            scratch = scratch,
        )
        for (c in initialResult.candidates) {
            val _ = priorVisible.add(c.obj.localId)
        }
        assertTrue(
            "Expected more than 250 visible candidates so selectDrawBudgetCandidates exercises budget partitioning (got ${initialResult.candidates.size})",
            initialResult.candidates.size > 250,
        )

        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()

        val warmupRounds = 60
        var warmupCandidates = initialResult.candidates
        repeat(warmupRounds) { w ->
            val res = SharedSceneCuller.collectCandidates(
                all = allObjects,
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 27f,
                drawDistanceMeters = 128f,
                culler = cullers[w % poseCount],
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = waterHidden,
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = 4f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                priorVisibleLocalIds = priorVisible,
                scratch = scratch,
            )
            warmupCandidates = res.candidates
            blackhole.consume(res.candidates.size)
            repeat(10) {
                val selected = SharedSceneCuller.selectDrawBudgetCandidates(
                    candidates = warmupCandidates,
                    maxDrawnObjects = 250,
                    minWorldGeometryShare = 0.40f,
                )
                blackhole.consume(selected.size)
            }
        }

        val samples = 40
        val collectBatch = 8
        val budgetBatch = 80
        val collectSamplesNs = LongArray(samples)
        val budgetSamplesNs = LongArray(samples)
        val capturedCandidates = Array(samples) { initialResult.candidates }

        for (s in 0 until samples) {
            val culler = cullers[s % poseCount]
            val t0 = System.nanoTime()
            var lastResult = initialResult
            repeat(collectBatch) {
                lastResult = SharedSceneCuller.collectCandidates(
                    all = allObjects,
                    scene = scene,
                    camX = 128f,
                    camY = 128f,
                    camZ = 27f,
                    drawDistanceMeters = 128f,
                    culler = culler,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    isMouselook = false,
                    waterHiddenLocalIds = waterHidden,
                    isJellyDolled = { false },
                    selfAvatarId = selfAvatarId,
                    minScreenSizePx = 4f,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    priorVisibleLocalIds = priorVisible,
                    scratch = scratch,
                )
                blackhole.consume(lastResult.candidates.size)
                blackhole.consume(lastResult.culledCount)
            }
            collectSamplesNs[s] = (System.nanoTime() - t0) / collectBatch
            capturedCandidates[s] = lastResult.candidates
        }

        for (s in 0 until samples) {
            val candidates = capturedCandidates[s]
            val t1 = System.nanoTime()
            repeat(budgetBatch) {
                val selected = SharedSceneCuller.selectDrawBudgetCandidates(
                    candidates = candidates,
                    maxDrawnObjects = 250,
                    minWorldGeometryShare = 0.40f,
                )
                blackhole.consume(selected.size)
            }
            budgetSamplesNs[s] = (System.nanoTime() - t1) / budgetBatch
        }

        val occlusionScratch = SharedSceneCuller.Scratch()
        val occlusionWarmupRounds = 24
        repeat(occlusionWarmupRounds) { w ->
            val poseIdx = w % poseCount
            val res = SharedSceneCuller.collectCandidates(
                all = allObjects,
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 27f,
                drawDistanceMeters = 128f,
                culler = cullers[poseIdx],
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = waterHidden,
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = 4f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                priorVisibleLocalIds = priorVisible,
                scratch = occlusionScratch,
                occlusionConfig = occlusionConfigs[poseIdx],
            )
            blackhole.consume(res.candidates.size)
            blackhole.consume(res.occludedCount)
            blackhole.consume(res.pendingOcclusionCount)
        }

        val occlusionBatch = 4
        val occlusionSamplesNs = LongArray(samples)
        var totalOcclusionActivity = 0L
        for (s in 0 until samples) {
            val poseIdx = s % poseCount
            val culler = cullers[poseIdx]
            val occConfig = occlusionConfigs[poseIdx]
            val t2 = System.nanoTime()
            repeat(occlusionBatch) {
                val res = SharedSceneCuller.collectCandidates(
                    all = allObjects,
                    scene = scene,
                    camX = 128f,
                    camY = 128f,
                    camZ = 27f,
                    drawDistanceMeters = 128f,
                    culler = culler,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    isMouselook = false,
                    waterHiddenLocalIds = waterHidden,
                    isJellyDolled = { false },
                    selfAvatarId = selfAvatarId,
                    minScreenSizePx = 4f,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    priorVisibleLocalIds = priorVisible,
                    scratch = occlusionScratch,
                    occlusionConfig = occConfig,
                )
                totalOcclusionActivity += res.occludedCount.toLong() + res.pendingOcclusionCount.toLong()
                blackhole.consume(res.candidates.size)
                blackhole.consume(res.culledCount)
                blackhole.consume(res.occludedCount)
            }
            occlusionSamplesNs[s] = (System.nanoTime() - t2) / occlusionBatch
        }

        assertTrue(
            "Expected Kotlin software occlusion pass to evaluate occlusion on benchmark scene",
            totalOcclusionActivity > 0L,
        )

        val sunShadowVolume = SunShadowCullingVolume.fromHalfExtent(
            center = Vec3(128f, 128f, 25f),
            halfExtentMeters = 64f,
            drawDistanceMeters = 128f,
            tinyObjectRadiusMeters = 0.35f,
            tinyObjectMaxDistanceMeters = 32f,
        )
        val projectorShadowFrustums = listOf(
            FrustumCuller.fromCamera(
                CameraPose(
                    eye = Vec3(110f, 128f, 34f),
                    center = Vec3(128f, 128f, 25f),
                    up = Vec3(0f, 0f, 1f),
                    fovYDegrees = 55f,
                ),
                aspect = 1f,
                near = 0.25f,
                far = 48f,
            ),
            FrustumCuller.fromCamera(
                CameraPose(
                    eye = Vec3(146f, 134f, 32f),
                    center = Vec3(128f, 122f, 24f),
                    up = Vec3(0f, 0f, 1f),
                    fovYDegrees = 50f,
                ),
                aspect = 1f,
                near = 0.25f,
                far = 44f,
            ),
        )
        val lightVolumeScratch = SharedSceneCuller.Scratch()
        repeat(24) { w ->
            val res = SharedSceneCuller.collectCandidates(
                all = allObjects,
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 27f,
                drawDistanceMeters = 128f,
                culler = cullers[w % poseCount],
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = waterHidden,
                isJellyDolled = { false },
                selfAvatarId = selfAvatarId,
                minScreenSizePx = 4f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                priorVisibleLocalIds = priorVisible,
                scratch = lightVolumeScratch,
                sunShadowVolume = sunShadowVolume,
                projectorShadowFrustums = projectorShadowFrustums,
            )
            blackhole.consume(res.candidates.size)
            blackhole.consume(res.culledCount)
        }

        val lightVolumeBatch = 8
        val lightVolumeSamplesNs = LongArray(samples)
        var shadowOnlyRetained = 0L
        for (s in 0 until samples) {
            val culler = cullers[s % poseCount]
            val t3 = System.nanoTime()
            repeat(lightVolumeBatch) {
                val res = SharedSceneCuller.collectCandidates(
                    all = allObjects,
                    scene = scene,
                    camX = 128f,
                    camY = 128f,
                    camZ = 27f,
                    drawDistanceMeters = 128f,
                    culler = culler,
                    filter = filter,
                    selfLocalId = selfLocalId,
                    isMouselook = false,
                    waterHiddenLocalIds = waterHidden,
                    isJellyDolled = { false },
                    selfAvatarId = selfAvatarId,
                    minScreenSizePx = 4f,
                    viewportHeightPx = 1080,
                    fovYDegrees = 60f,
                    priorVisibleLocalIds = priorVisible,
                    scratch = lightVolumeScratch,
                    sunShadowVolume = sunShadowVolume,
                    projectorShadowFrustums = projectorShadowFrustums,
                )
                if (s == 0) {
                    for (c in res.candidates) {
                        if ((c.visibilityMask and SceneDrawCandidate.PASS_MAIN) == 0 &&
                            (
                                (c.visibilityMask and SceneDrawCandidate.PASS_SUN_SHADOW) != 0 ||
                                    (c.visibilityMask and SceneDrawCandidate.PASS_PROJECTOR_SHADOW) != 0
                                )
                        ) {
                            shadowOnlyRetained++
                        }
                    }
                }
                blackhole.consume(res.candidates.size)
                blackhole.consume(res.culledCount)
            }
            lightVolumeSamplesNs[s] = (System.nanoTime() - t3) / lightVolumeBatch
        }

        assertTrue(
            "Expected light-volume shadow culling to retain off-frustum shadow-only candidates",
            shadowOnlyRetained > 0L,
        )

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected blackhole to consume culling results", blackhole.consumedCount > 0L)
        assertTrue("Expected blackhole accumulator to diverge from initial seed", flushedBlackhole != initialBlackholeState)

        val isJellyDolledFalse: (Long) -> Boolean = { false }
        BenchmarkReporter.recordAllocations(
            suite = "SharedSceneCullerBenchmarkTest",
            metric = "collect_candidates_1650_objs_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 120_000L,
        ) { pass ->
            val res = SharedSceneCuller.collectCandidates(
                all = allObjects,
                scene = scene,
                camX = 128f,
                camY = 128f,
                camZ = 27f,
                drawDistanceMeters = 128f,
                culler = cullers[pass % poseCount],
                filter = filter,
                selfLocalId = selfLocalId,
                isMouselook = false,
                waterHiddenLocalIds = waterHidden,
                isJellyDolled = isJellyDolledFalse,
                selfAvatarId = selfAvatarId,
                minScreenSizePx = 4f,
                viewportHeightPx = 1080,
                fovYDegrees = 60f,
                priorVisibleLocalIds = priorVisible,
                scratch = scratch,
            )
            blackhole.consume(res.candidates.size)
            blackhole.consume(res.culledCount)
        }
        BenchmarkReporter.recordAllocations(
            suite = "SharedSceneCullerBenchmarkTest",
            metric = "select_draw_budget_250_cap_alloc_bytes",
            sampleCount = samples,
            warmupPasses = 4,
            maxAllowedBytes = 256L,
        ) { pass ->
            val selected = SharedSceneCuller.selectDrawBudgetCandidates(
                candidates = capturedCandidates[pass],
                maxDrawnObjects = 250,
                minWorldGeometryShare = 0.40f,
            )
            blackhole.consume(selected.size)
        }

        BenchmarkReporter.recordNanos(
            suite = "SharedSceneCullerBenchmarkTest",
            metric = "collect_candidates_1650_objs",
            samplesNanos = collectSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "SharedSceneCullerBenchmarkTest",
            metric = "select_draw_budget_250_cap",
            samplesNanos = budgetSamplesNs,
            unit = "us/pass",
            scaleDivisor = 1_000.0,
        )
        BenchmarkReporter.recordNanos(
            suite = "SharedSceneCullerBenchmarkTest",
            metric = "collect_candidates_1650_objs_kotlin_occlusion",
            samplesNanos = occlusionSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = "SharedSceneCullerBenchmarkTest",
            metric = "collect_candidates_1650_objs_light_volumes",
            samplesNanos = lightVolumeSamplesNs,
            unit = "ms",
        )
    }
}
