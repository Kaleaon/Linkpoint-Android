package app.linkpoint.viewer.world.shared

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import app.linkpoint.core.scene.AvatarBodyMesh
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
 * Deterministic JVM benchmark for [SharedAvatarPoseCoordinator] covering crowd avatar posing,
 * Animesh skeletal stepping, bone palette flattening, and attachment world transforms.
 */
class SharedAvatarPoseCoordinatorBenchmarkTest {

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

            // Attach an active animation UUID so the animation player blends keyframes each step.
            scene.applyAvatarAnimation(
                avatarId = fullId,
                animations = listOf(UUID(0xB000L, (a % 4 + 1).toLong())),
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
                animations = listOf(UUID(0xB100L, (m % 3 + 1).toLong())),
            )
        }

        val cameraPos = Vec3(128f, 114f, 27f)
        val culler = FrustumCuller.fromCamera(
            CameraPose(eye = cameraPos, center = Vec3(128f, 128f, 25f), up = Vec3(0f, 0f, 1f), fovYDegrees = 60f),
            aspect = 16f / 9f,
            near = 0.1f,
            far = 128f,
        )
        val coordinator = SharedAvatarPoseCoordinator()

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
        assertTrue(coordinator.stateFor(avatarIds[0]) != null)
        assertTrue(coordinator.animeshStateFor(animeshIds[0]) != null)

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
    }
}
