package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.model.WearableType
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.AnimFetcher
import app.linkpoint.core.scene.AvatarBodyMesh
import app.linkpoint.core.scene.BundledAnims
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.VisualParams
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Deterministic JVM benchmark for [SharedAvatarPoseCoordinator] covering crowd avatar posing,
 * bundled `.anim` keyframe blending, `VisualParams` shape morphing, Animesh skeletal stepping,
 * bone palette flattening, and attachment world transforms.
 */
class SharedAvatarPoseCoordinatorBenchmarkTest {

    private companion object {
        // Canonical looping built-in Second Life animations from BundledAnims.MANIFEST.
        val AVATAR_ANIM_IDS: List<UUID> = listOf(
            UUID.fromString("2408fe9e-df1d-1d7d-f4ff-1384fa7b350f"), // ANIM_AGENT_STAND
            UUID.fromString("6ed24bd8-91aa-4b12-ccc7-c97c857ab4e0"), // ANIM_AGENT_WALK
            UUID.fromString("05ddbff8-aaa9-92a1-2b74-8fe77a29b445"), // ANIM_AGENT_RUN
            UUID.fromString("aec4610c-757f-bc4e-c092-c6e9caf18daf"), // ANIM_AGENT_FLY
        )

        val ANIMESH_ANIM_IDS: List<UUID> = listOf(
            UUID.fromString("1a5fe8ac-a804-8a5d-7cbd-56bd83184568"), // ANIM_AGENT_SIT
            UUID.fromString("4ae8016b-31b9-03bb-c401-b1ea941db41d"), // ANIM_AGENT_HOVER
            UUID.fromString("c541c47f-e0c0-058b-ad1a-d6ae3a4584d9"), // ANIM_AGENT_TYPE
        )

        val OFFLINE_STUB_HTTP: Http = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(501, ByteArray(0))
        }

        fun variedVisualParams(avatarIndex: Int): ByteArray = VisualParams.defaultParams().also { params ->
            params[VisualParams.IDX_HEIGHT] = (48 + (avatarIndex * 11) % 160).toByte()
            params[VisualParams.IDX_BODY_THICKNESS] = (64 + (avatarIndex * 13) % 128).toByte()
            params[VisualParams.IDX_SHOULDER_WIDTH] = (72 + (avatarIndex * 17) % 112).toByte()
            params[VisualParams.IDX_HIP_WIDTH] = (68 + (avatarIndex * 19) % 120).toByte()
            params[VisualParams.IDX_TORSO_LENGTH] = (76 + (avatarIndex * 7) % 104).toByte()
            params[VisualParams.IDX_HEAD_SIZE] = (80 + (avatarIndex * 9) % 96).toByte()
            params[VisualParams.IDX_LEG_LENGTH] = (60 + (avatarIndex * 15) % 136).toByte()
            params[VisualParams.IDX_ARM_LENGTH] = (70 + (avatarIndex * 5) % 116).toByte()
        }

        val PHYSICS_SLIDERS = VisualParams.CLOTHING_SLIDERS.filter { it.wearableType == WearableType.PHYSICS }

        fun activePhysicsVisualParams(avatarIndex: Int): ByteArray {
            var params = variedVisualParams(avatarIndex)
            for ((idx, spec) in PHYSICS_SLIDERS.withIndex()) {
                val normalized = when (spec.id) {
                    // Max-effect sliders: keep strongly non-zero so all 6 physics channels stay active.
                    10003, 10007, 10014, 10021, 10025, 10029 -> 0.55f + ((avatarIndex + idx) % 4) * 0.08f

                    // Mass / gravity / drag / spring / gain / damping: realistic active ranges.
                    else -> 0.30f + ((avatarIndex * 3 + idx) % 5) * 0.10f
                }
                params = VisualParams.writeSlider(params, spec, normalized)
            }
            return params
        }
    }

    @Test
    fun benchmarkCrowdPosingAndBonePaletteFlattening() {
        val scene = SceneStore()
        val allObjects = ArrayList<SimObject>(256)
        val selfAvatarId = UUID(0xA000L, 1L)
        val avatarCount = 16
        val attachmentsPerAvatar = 3
        val animeshCount = 6

        val avatarIds = LongArray(avatarCount)
        val attachmentObjects = ArrayList<SimObject>(avatarCount * attachmentsPerAvatar)
        val animeshIds = LongArray(animeshCount)

        for (a in 0 until avatarCount) {
            val localId = (a + 1).toLong()
            avatarIds[a] = localId
            val fullId = if (a == 0) selfAvatarId else UUID(0xA000L, localId)
            val angle = (a * 2.0 * Math.PI / avatarCount).toFloat()
            val radius = if (a == 0) 0f else 4f + (a % 6) * 3.5f
            val avatar = SimObject(
                localId = localId,
                fullId = fullId,
                pcode = PCode.AVATAR,
                position = Vec3(128f + cos(angle) * radius, 128f + sin(angle) * radius, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            )
            scene.putForTest(avatar)
            val _ = allObjects.add(avatar)

            // Populate varied non-neutral VisualParams so AvatarShapeMorph evaluation is active.
            val _ = scene.applyAvatarAppearance(
                avatarId = fullId,
                textureEntryBytes = ByteArray(0),
                visualParams = variedVisualParams(a),
                appearanceVersion = 1,
                cofVersion = 1,
            )

            // Attach a bundled animation UUID so the animation player blends real keyframes each step.
            scene.applyAvatarAnimation(
                avatarId = fullId,
                animations = listOf(AVATAR_ANIM_IDS[a % AVATAR_ANIM_IDS.size]),
                timestampMs = 1_000L,
            )

            for (attIdx in 0 until attachmentsPerAvatar) {
                val attLocalId = 5_000L + a * 16L + attIdx
                val attachment = SimObject(
                    localId = attLocalId,
                    fullId = UUID(0xC000L, attLocalId),
                    parentId = localId,
                    pcode = PCode.PRIM,
                    position = Vec3(0.05f * attIdx, 0f, 0.15f * attIdx),
                    rotation = Quat.IDENTITY,
                    scale = Vec3(0.3f, 0.3f, 0.3f),
                    attachmentPoint = 1 + (attIdx % 12),
                    sculpt = SculptInfo(UUID(0xD000L, attLocalId), type = 5),
                )
                scene.putForTest(attachment)
                val _ = allObjects.add(attachment)
                val _ = attachmentObjects.add(attachment)
            }
        }

        for (m in 0 until animeshCount) {
            val localId = 20_000L + m.toLong()
            animeshIds[m] = localId
            val fullId = UUID(0xE000L, localId)
            val angle = (m * 2.0 * Math.PI / animeshCount).toFloat()
            val animesh = SimObject(
                localId = localId,
                fullId = fullId,
                pcode = PCode.PRIM,
                position = Vec3(128f + cos(angle) * 10f, 128f + sin(angle) * 10f, 25f),
                rotation = Quat.IDENTITY,
                scale = Vec3(1.2f, 1.2f, 1.8f),
                isAnimesh = true,
                sculpt = SculptInfo(UUID(0xF000L, localId), type = 5),
            )
            scene.putForTest(animesh)
            val _ = allObjects.add(animesh)
            scene.applyObjectAnimation(
                objectId = fullId,
                animations = listOf(ANIMESH_ANIM_IDS[m % ANIMESH_ANIM_IDS.size]),
            )
        }

        val cameraPos = Vec3(128f, 114f, 27f)
        val culler = FrustumCuller.fromCamera(
            CameraPose(eye = cameraPos, center = Vec3(128f, 128f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )

        val animScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val animFetcher = AnimFetcher(
                http = OFFLINE_STUB_HTTP,
                scope = animScope,
                capability = { null },
            )
            // Pre-warm bundled animation pack decoding outside timed samples.
            for (animId in AVATAR_ANIM_IDS + ANIMESH_ANIM_IDS) {
                assertTrue("Expected $animId in BundledAnims.MANIFEST", BundledAnims.contains(animId))
                assertNotNull("Expected bundled animation $animId to decode offline", animFetcher.peek(animId))
            }

            val coordinator = SharedAvatarPoseCoordinator(animFetcher = animFetcher)

            val warmupIterations = 12
            val sampleCount = 35
            val updateBatch = 4
            var nowNanos = 1_000_000_000L
            val stepNanos = 50_000_000L // 50ms > 33ms active skinning interval
            var sink = 0L

            repeat(warmupIterations) {
                nowNanos += stepNanos
                coordinator.updatePoses(
                    all = allObjects,
                    scene = scene,
                    dt = 0.05f,
                    nowNanos = nowNanos,
                    ownAvatarId = selfAvatarId,
                    cameraPos = cameraPos,
                    frustumCuller = culler,
                )
                sink += coordinator.stateFor(avatarIds[0])?.poseRevision ?: 0L
            }

            val updateSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until updateBatch) {
                    nowNanos += stepNanos
                    coordinator.updatePoses(
                        all = allObjects,
                        scene = scene,
                        dt = 0.05f,
                        nowNanos = nowNanos,
                        ownAvatarId = selfAvatarId,
                        cameraPos = cameraPos,
                        frustumCuller = culler,
                    )
                    localSink += coordinator.stateFor(avatarIds[b % avatarCount])?.poseRevision ?: 0L
                    localSink += coordinator.animeshPoseRevision(animeshIds[b % animeshCount])
                }
                updateSamples[s] = (System.nanoTime() - start) / updateBatch
                sink = sink xor localSink
            }

            val paletteBatch = 20
            val skin = AvatarBodyMesh.SKIN
            val paletteBuffer = FloatArray(skin.jointNames.size * 16)
            val transformScratch = SharedAvatarPoseCoordinator.AttachmentWorldTransformScratch()
            val avatarById = HashMap<Long, SimObject>(avatarCount)
            for (o in allObjects) {
                if (o.isAvatar) avatarById[o.localId] = o
            }
            val paletteSamples = LongArray(sampleCount)

            repeat(warmupIterations) {
                val pose = coordinator.poseFor(avatarIds[0])
                if (pose != null) {
                    val _ = coordinator.flattenBonePalette(skin, pose, paletteBuffer)
                }
                for (att in attachmentObjects) {
                    val av = avatarById[att.parentId] ?: continue
                    val _ = coordinator.attachmentWorldTransformInto(
                        avatar = av,
                        avatarWorldPos = av.position,
                        avatarWorldRot = av.rotation,
                        attachRoot = att,
                        member = att,
                        scene = scene,
                        isRigged = false,
                        out = transformScratch,
                    )
                }
                sink += paletteBuffer[0].toBits().toLong() + transformScratch.px.toBits().toLong()
            }

            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until paletteBatch) {
                    val avId = avatarIds[b % avatarCount]
                    val pose = coordinator.poseFor(avId)
                    if (pose != null) {
                        val _ = coordinator.flattenBonePalette(skin, pose, paletteBuffer)
                        localSink += paletteBuffer[b % paletteBuffer.size].toBits().toLong()
                    }
                    for (att in attachmentObjects) {
                        val av = avatarById[att.parentId] ?: continue
                        val ok = coordinator.attachmentWorldTransformInto(
                            avatar = av,
                            avatarWorldPos = av.position,
                            avatarWorldRot = av.rotation,
                            attachRoot = att,
                            member = att,
                            scene = scene,
                            isRigged = false,
                            out = transformScratch,
                        )
                        if (ok) {
                            localSink += transformScratch.px.toBits().toLong()
                        }
                    }
                }
                paletteSamples[s] = (System.nanoTime() - start) / paletteBatch
                sink = sink xor localSink
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)
            var animatedAvatarCount = 0
            for (avatarId in avatarIds) {
                val state = coordinator.stateFor(avatarId)
                assertNotNull("Expected avatar state for localId=$avatarId", state)
                val nonNullState = state!!
                assertTrue("Expected VisualParams morph active on avatar $avatarId", nonNullState.shapeMorph.hasVisualParams)
                if (nonNullState.wasInFrustum) {
                    assertTrue("Expected active animation tracks on visible avatar $avatarId", nonNullState.animPlayer.hasTracks())
                    assertTrue("Expected positive poseRevision progress on visible avatar $avatarId", nonNullState.poseRevision > 1L)
                    animatedAvatarCount++
                }
            }
            assertTrue("Expected self avatar to remain in frustum with active tracks", coordinator.stateFor(avatarIds[0])!!.animPlayer.hasTracks())
            assertTrue("Expected majority of crowd avatars to animate in frustum (got $animatedAvatarCount)", animatedAvatarCount >= avatarCount / 2)

            var animatedAnimeshCount = 0
            for (animeshId in animeshIds) {
                val state = coordinator.animeshStateFor(animeshId)
                assertNotNull("Expected Animesh state for localId=$animeshId", state)
                val nonNullState = state!!
                if (nonNullState.wasInFrustum) {
                    assertTrue("Expected active animation tracks on visible Animesh $animeshId", nonNullState.animPlayer.hasTracks())
                    assertTrue("Expected positive poseRevision progress on visible Animesh $animeshId", nonNullState.poseRevision > 1L)
                    animatedAnimeshCount++
                }
            }
            assertTrue("Expected Animesh objects to animate in frustum (got $animatedAnimeshCount)", animatedAnimeshCount > 0)

            BenchmarkReporter.recordNanos(
                suite = "SharedAvatarPoseCoordinatorBenchmarkTest",
                metric = "update_poses_16_avatars_6_animesh",
                samplesNanos = updateSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedAvatarPoseCoordinatorBenchmarkTest",
                metric = "flatten_bone_palette_and_48_attachment_transforms",
                samplesNanos = paletteSamples,
                unit = "us/pass",
                scaleDivisor = 1_000.0,
            )
        } finally {
            animScope.cancel()
        }
    }

    @Test
    fun benchmarkCrowdPosingWithActivePhysics() {
        val scene = SceneStore()
        val selfAvatarId = UUID(0xA100L, 1L)
        val avatarCount = 16
        val avatarIds = LongArray(avatarCount)
        val basePositions = Array(avatarCount) { Vec3.ZERO }
        val avatarFullIds = Array(avatarCount) { UUID(0L, 0L) }

        for (a in 0 until avatarCount) {
            val localId = (a + 1).toLong()
            avatarIds[a] = localId
            val fullId = if (a == 0) selfAvatarId else UUID(0xA100L, localId)
            avatarFullIds[a] = fullId
            val angle = (a * 2.0 * Math.PI / avatarCount).toFloat()
            val radius = if (a == 0) 0f else 2.0f + (a % 4) * 1.5f
            val basePos = Vec3(128f + cos(angle) * radius, 126f + sin(angle) * radius, 25f)
            basePositions[a] = basePos
            val avatar = SimObject(
                localId = localId,
                fullId = fullId,
                pcode = PCode.AVATAR,
                position = basePos,
                rotation = Quat.IDENTITY,
                scale = Vec3(0.5f, 0.5f, 1.8f),
            )
            scene.putForTest(avatar)

            val physicsParams = activePhysicsVisualParams(a)
            assertTrue(
                "Expected decoded physics profile to be active for avatar $a",
                VisualParams.decodePhysicsProfile(physicsParams).isActive,
            )
            val _ = scene.applyAvatarAppearance(
                avatarId = fullId,
                textureEntryBytes = ByteArray(0),
                visualParams = physicsParams,
                appearanceVersion = 1,
                cofVersion = 1,
            )
            scene.applyAvatarAnimation(
                avatarId = fullId,
                animations = listOf(AVATAR_ANIM_IDS[a % AVATAR_ANIM_IDS.size]),
                timestampMs = 1_000L,
            )
        }

        // Pre-build 64 smooth motion frames with per-frame displacement < 0.15m (well below the
        // 2.0m AvatarPhysicsSolver.TELEPORT_JUMP_DIST_SQ threshold) so springs integrate smoothly
        // without allocating SimObject instances inside timed loops.
        val motionFrameCount = 64
        val motionFrames = Array(motionFrameCount) { frameIdx ->
            val phase = (frameIdx.toDouble() * 2.0 * Math.PI / motionFrameCount).toFloat()
            ArrayList<SimObject>(avatarCount).apply {
                for (a in 0 until avatarCount) {
                    val basePos = basePositions[a]
                    val p = phase + a * 0.35f
                    val dx = sin(p) * 0.35f
                    val dy = cos(p * 2f) * 0.15f
                    val dz = sin(p * 2f) * 0.08f
                    val yawHalf = sin(p) * 0.18f
                    val _ = add(
                        SimObject(
                            localId = avatarIds[a],
                            fullId = avatarFullIds[a],
                            pcode = PCode.AVATAR,
                            position = Vec3(basePos.x + dx, basePos.y + dy, basePos.z + dz),
                            rotation = Quat(0f, 0f, sin(yawHalf), cos(yawHalf)),
                            scale = Vec3(0.5f, 0.5f, 1.8f),
                        ),
                    )
                }
            }
        }

        val cameraPos = Vec3(128f, 114f, 27f)
        val culler = FrustumCuller.fromCamera(
            CameraPose(eye = cameraPos, center = Vec3(128f, 128f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )

        val animScope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val animFetcher = AnimFetcher(
                http = OFFLINE_STUB_HTTP,
                scope = animScope,
                capability = { null },
            )
            for (animId in AVATAR_ANIM_IDS) {
                assertTrue("Expected $animId in BundledAnims.MANIFEST", BundledAnims.contains(animId))
                assertNotNull("Expected bundled animation $animId to decode offline", animFetcher.peek(animId))
            }

            val coordinator = SharedAvatarPoseCoordinator(animFetcher = animFetcher)
            coordinator.avatarPhysicsDetail = 1.0f

            val warmupIterations = 16
            val sampleCount = 35
            val updateBatch = 4
            var nowNanos = 1_000_000_000L
            val stepNanos = 50_000_000L // 50ms > 33ms active skinning interval
            var frameIdx = 0
            var sink = 0L

            repeat(warmupIterations) {
                nowNanos += stepNanos
                val frameObjects = motionFrames[frameIdx % motionFrameCount]
                frameIdx++
                coordinator.updatePoses(
                    all = frameObjects,
                    scene = scene,
                    dt = 0.05f,
                    nowNanos = nowNanos,
                    ownAvatarId = selfAvatarId,
                    cameraPos = cameraPos,
                    frustumCuller = culler,
                )
                sink += coordinator.stateFor(avatarIds[0])?.poseRevision ?: 0L
            }

            // Fail immediately if physics execution was skipped on visible avatars.
            var physicsActiveAvatarCount = 0
            for (avatarId in avatarIds) {
                val state = coordinator.stateFor(avatarId)
                assertNotNull("Expected avatar state for localId=$avatarId", state)
                val nonNullState = state!!
                if (nonNullState.wasInFrustum) {
                    assertTrue(
                        "Expected workspace.hasPhysicsOffsets to be true on visible avatar $avatarId",
                        nonNullState.poseWorkspace.hasPhysicsOffsets,
                    )
                    physicsActiveAvatarCount++
                }
            }
            assertTrue(
                "Expected self avatar to have active physics offsets",
                coordinator.stateFor(avatarIds[0])!!.poseWorkspace.hasPhysicsOffsets,
            )
            assertTrue(
                "Expected majority of crowd avatars to have active physics offsets (got $physicsActiveAvatarCount)",
                physicsActiveAvatarCount >= avatarCount / 2,
            )

            val physicsUpdateSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until updateBatch) {
                    nowNanos += stepNanos
                    val frameObjects = motionFrames[frameIdx % motionFrameCount]
                    frameIdx++
                    coordinator.updatePoses(
                        all = frameObjects,
                        scene = scene,
                        dt = 0.05f,
                        nowNanos = nowNanos,
                        ownAvatarId = selfAvatarId,
                        cameraPos = cameraPos,
                        frustumCuller = culler,
                    )
                    val st = coordinator.stateFor(avatarIds[b % avatarCount])
                    localSink += st?.poseRevision ?: 0L
                    if (st != null && st.poseWorkspace.hasPhysicsOffsets) {
                        localSink += 1L
                    }
                }
                physicsUpdateSamples[s] = (System.nanoTime() - start) / updateBatch
                sink = sink xor localSink
            }

            // Measure steady-state per-frame heap allocations during active-physics crowd posing.
            BenchmarkReporter.recordAllocations(
                suite = "SharedAvatarPoseCoordinatorBenchmarkTest",
                metric = "update_poses_16_avatars_active_physics_alloc_bytes",
                sampleCount = sampleCount,
                warmupPasses = 6,
                maxAllowedBytes = 64_000L,
            ) { pass ->
                nowNanos += stepNanos
                val frameObjects = motionFrames[(frameIdx + pass) % motionFrameCount]
                coordinator.updatePoses(
                    all = frameObjects,
                    scene = scene,
                    dt = 0.05f,
                    nowNanos = nowNanos,
                    ownAvatarId = selfAvatarId,
                    cameraPos = cameraPos,
                    frustumCuller = culler,
                )
                sink = sink xor (coordinator.stateFor(avatarIds[pass % avatarCount])?.poseRevision ?: 0L)
            }

            // Benchmark governor-degraded avatarPhysicsDetail levels alongside 1.0f:
            // BALANCED tier (0.5f base detail) and CONSERVE tier (self-only physics, crowd capped).
            val degradedCoordinator = SharedAvatarPoseCoordinator(animFetcher = animFetcher)
            degradedCoordinator.avatarPhysicsDetail = 0.5f
            val degradedTiers = arrayOf(
                AdaptiveFrameGovernor.BudgetTier.BALANCED,
                AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            )
            repeat(warmupIterations) { w ->
                nowNanos += stepNanos
                val frameObjects = motionFrames[frameIdx % motionFrameCount]
                frameIdx++
                degradedCoordinator.updatePoses(
                    all = frameObjects,
                    scene = scene,
                    dt = 0.05f,
                    nowNanos = nowNanos,
                    ownAvatarId = selfAvatarId,
                    cameraPos = cameraPos,
                    frustumCuller = culler,
                    governorTier = degradedTiers[w and 1],
                )
                sink += degradedCoordinator.stateFor(avatarIds[0])?.poseRevision ?: 0L
            }
            assertTrue(
                "Expected self avatar to retain active physics offsets under degraded detail",
                degradedCoordinator.stateFor(avatarIds[0])!!.poseWorkspace.hasPhysicsOffsets,
            )

            val degradedPhysicsSamples = LongArray(sampleCount)
            for (s in 0 until sampleCount) {
                val start = System.nanoTime()
                var localSink = 0L
                for (b in 0 until updateBatch) {
                    nowNanos += stepNanos
                    val frameObjects = motionFrames[frameIdx % motionFrameCount]
                    frameIdx++
                    degradedCoordinator.updatePoses(
                        all = frameObjects,
                        scene = scene,
                        dt = 0.05f,
                        nowNanos = nowNanos,
                        ownAvatarId = selfAvatarId,
                        cameraPos = cameraPos,
                        frustumCuller = culler,
                        governorTier = degradedTiers[(s + b) and 1],
                    )
                    val st = degradedCoordinator.stateFor(avatarIds[b % avatarCount])
                    localSink += st?.poseRevision ?: 0L
                }
                degradedPhysicsSamples[s] = (System.nanoTime() - start) / updateBatch
                sink = sink xor localSink
            }

            val blackhole = BenchmarkBlackhole()
            blackhole.consume(sink)
            val _ = blackhole.flush()
            assertTrue(blackhole.consumedCount > 0L)
            assertTrue(
                "Expected self avatar to retain active physics offsets after timed samples",
                coordinator.stateFor(avatarIds[0])!!.poseWorkspace.hasPhysicsOffsets,
            )

            BenchmarkReporter.recordNanos(
                suite = "SharedAvatarPoseCoordinatorBenchmarkTest",
                metric = "update_poses_16_avatars_active_physics",
                samplesNanos = physicsUpdateSamples,
                unit = "ms",
            )
            BenchmarkReporter.recordNanos(
                suite = "SharedAvatarPoseCoordinatorBenchmarkTest",
                metric = "update_poses_16_avatars_degraded_physics",
                samplesNanos = degradedPhysicsSamples,
                unit = "ms",
            )
        } finally {
            animScope.cancel()
        }
    }
}
