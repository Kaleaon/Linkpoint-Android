package app.linkpoint.core.scene

import app.linkpoint.core.benchmark.BenchmarkBlackhole
import app.linkpoint.core.benchmark.BenchmarkReporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.cos
import kotlin.math.sin

/**
 * Pure-JVM benchmark for binary `.anim` decoding ([AnimDecoder.decode]) and multi-track skeletal
 * pose blending across crowded avatars ([AnimationPlayer.evaluateInto] and
 * [AnimationPlayer.evaluate]).
 */
class AvatarAnimationPipelineBenchmarkTest {

    private fun buildDeterministicAnim(
        clipIndex: Int,
        basePriority: Int,
        jointNames: List<String>,
        rotKeyCount: Int = 12,
        posKeyCount: Int = 6,
        easeIn: Float = 0.25f,
        easeOut: Float = 0.25f,
    ): KeyframeAnim {
        val duration = 2.4f
        val joints = jointNames.mapIndexed { jIdx, name ->
            val rotKeys = List(rotKeyCount) { k ->
                val t = (k.toFloat() / (rotKeyCount - 1).toFloat()) * duration
                val angle = 0.35f * sin((k + 1) * 0.6f + jIdx * 0.2f + clipIndex * 0.4f)
                val axis = when (jIdx % 3) {
                    0 -> Vec3(1f, 0f, 0f)
                    1 -> Vec3(0f, 1f, 0f)
                    else -> Vec3(0f, 0f, 1f)
                }
                KeyframeAnim.RotKey(t, Quat.fromAxisAngle(axis, angle))
            }
            val posKeys = if (jIdx < 2) {
                List(posKeyCount) { k ->
                    val t = (k.toFloat() / (posKeyCount - 1).toFloat()) * duration
                    KeyframeAnim.PosKey(
                        t,
                        Vec3(
                            0.05f * cos(t * 2f + clipIndex),
                            0.04f * sin(t * 2f + jIdx),
                            0.03f * sin(t * 3f),
                        ),
                    )
                }
            } else {
                emptyList()
            }
            KeyframeAnim.JointTrack(
                name = name,
                priority = basePriority + (jIdx % 2),
                rotations = rotKeys,
                positions = posKeys,
            )
        }
        val constraints = listOf(
            KeyframeAnim.AnimConstraint(
                chainLength = 2,
                constraintType = 1,
                sourceVolume = "L_HAND",
                sourceOffset = Vec3(0.01f, 0.02f, 0.03f),
                targetVolume = "R_HAND",
                targetOffset = Vec3(-0.02f, 0.01f, -0.01f),
                targetDir = Vec3(0f, 0f, 1f),
                easeInStart = 0.1f,
                easeInStop = 0.4f,
                easeOutStart = 1.8f,
                easeOutStop = 2.2f,
            ),
            KeyframeAnim.AnimConstraint(
                chainLength = 1,
                constraintType = 0,
                sourceVolume = "L_FOOT",
                sourceOffset = Vec3(0f, 0f, -0.05f),
                targetVolume = "GROUND",
                targetOffset = Vec3.ZERO,
                targetDir = Vec3(0f, 0f, 1f),
                easeInStart = 0.0f,
                easeInStop = 0.2f,
                easeOutStart = 2.0f,
                easeOutStop = 2.4f,
            ),
        )
        return KeyframeAnim(
            version = 1,
            subVersion = 0,
            basePriority = basePriority,
            duration = duration,
            emoteName = "",
            loopInPoint = 0.0f,
            loopOutPoint = duration,
            loop = true,
            easeInDuration = easeIn,
            easeOutDuration = easeOut,
            handPose = clipIndex % 4,
            joints = joints,
            constraints = constraints,
        )
    }

    @Test
    fun benchmarkAnimDecoderDecode() {
        val jointNames = AvatarRig.JOINTS.take(20).map { it.name }
        val clipCount = 10
        val encodedClips = List(clipCount) { idx ->
            val anim = buildDeterministicAnim(
                clipIndex = idx,
                basePriority = 2 + (idx % 4),
                jointNames = jointNames,
            )
            AnimDecoder.encode(anim)
        }

        // Verify decode sanity before timing.
        val sanityDecoded = AnimDecoder.decode(encodedClips.first())
        assertEquals(20, sanityDecoded.joints.size)
        assertEquals(12, sanityDecoded.joints[0].rotations.size)
        assertEquals(6, sanityDecoded.joints[0].positions.size)

        // Warmup JIT thoroughly so C2 compilation completes before timed sampling.
        repeat(60) {
            for (clip in encodedClips) {
                val decoded = AnimDecoder.decode(clip)
                assertEquals(20, decoded.joints.size)
            }
        }

        val sampleCount = 40
        val decodeSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var checksum = 0.0

        for (s in 0 until sampleCount) {
            val t0 = System.nanoTime()
            for (clip in encodedClips) {
                val decoded = AnimDecoder.decode(clip)
                val firstRot = decoded.joints[0].rotations[0].rotation
                val sample = decoded.joints.size + firstRot.w + firstRot.x
                blackhole.consume(sample)
                checksum += sample
            }
            decodeSamplesNs[s] = System.nanoTime() - t0
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite .anim decode checksum", checksum.isFinite() && checksum > 0.0)
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "anim_decoder_decode_20_joints_10_clips",
            samplesNanos = decodeSamplesNs,
            unit = "ms",
        )
    }

    @Test
    fun benchmarkAnimationPlayerCrowdedAvatars() {
        val avatarCount = 24
        val allJoints = AvatarRig.JOINTS.take(24).map { it.name }
        val upperJoints = allJoints.drop(6).take(12)
        val handHeadJoints = listOf("mHead", "mNeck", "mWristLeft", "mWristRight", "mElbowLeft", "mElbowRight")

        val standId = UUID(0x1001L, 0x0001L)
        val walkId = UUID(0x1002L, 0x0002L)
        val gestureId = UUID(0x1003L, 0x0003L)
        val overlayId = UUID(0x1004L, 0x0004L)

        // Decode from wire bytes so jointIndex caching and keyframe layout match production paths.
        val animCatalog = mapOf(
            standId to AnimDecoder.decode(
                AnimDecoder.encode(buildDeterministicAnim(0, basePriority = 2, jointNames = allJoints)),
            ),
            walkId to AnimDecoder.decode(
                AnimDecoder.encode(buildDeterministicAnim(1, basePriority = 3, jointNames = allJoints)),
            ),
            gestureId to AnimDecoder.decode(
                AnimDecoder.encode(
                    buildDeterministicAnim(2, basePriority = 4, jointNames = upperJoints, easeIn = 0.5f, easeOut = 0.5f),
                ),
            ),
            overlayId to AnimDecoder.decode(
                AnimDecoder.encode(
                    buildDeterministicAnim(3, basePriority = 5, jointNames = handHeadJoints, easeIn = 0.3f, easeOut = 0.3f),
                ),
            ),
        )
        val resolve: (UUID) -> KeyframeAnim? = { id -> animCatalog[id] }

        val players = Array(avatarCount) { idx ->
            AnimationPlayer().apply {
                syncActiveSequenced(
                    listOf(
                        standId to (10 + idx),
                        walkId to (20 + idx),
                        gestureId to (30 + idx),
                        overlayId to (40 + idx),
                    ),
                    nowSec = idx * 0.05f,
                )
            }
        }
        val workspaces = Array(avatarCount) { AvatarPoseWorkspace() }
        val motions = AvatarMotionPose.entries
        val baseRotations: Map<String, Quat> = allJoints.associateWith { Quat.IDENTITY }

        // Sanity checks before timing.
        AvatarRig.writeProceduralLocalRotationsInto(workspaces[0], AvatarMotionPose.WALK, 0.25f)
        assertTrue(players[0].evaluateInto(nowSec = 1.25f, workspace = workspaces[0], resolve = resolve))
        val sanityPose = players[0].evaluate(nowSec = 1.25f, baseRotations = baseRotations, resolve = resolve)
        assertTrue(sanityPose.rotations.isNotEmpty())

        // Warmup JIT thoroughly so C2 compilation completes before timed sampling.
        repeat(40) { round ->
            val nowSec = 2.0f + round * 0.1f
            for (i in 0 until avatarCount) {
                AvatarRig.writeProceduralLocalRotationsInto(workspaces[i], motions[i % motions.size], nowSec)
                val applied = players[i].evaluateInto(nowSec = nowSec, workspace = workspaces[i], resolve = resolve)
                assertTrue(applied)
                val blended = players[i].evaluate(nowSec = nowSec, baseRotations = baseRotations, resolve = resolve)
                assertTrue(blended.rotations.isNotEmpty())
            }
        }

        val sampleCount = 40
        val evaluateIntoSamplesNs = LongArray(sampleCount)
        val evaluateMapSamplesNs = LongArray(sampleCount)
        val blackhole = BenchmarkBlackhole()
        val initialBlackholeState = blackhole.flush()
        var intoChecksum = 0.0
        var mapChecksum = 0.0

        for (s in 0 until sampleCount) {
            val nowSec = 3.0f + s * 0.033f
            val t0 = System.nanoTime()
            for (i in 0 until avatarCount) {
                val ws = workspaces[i]
                AvatarRig.writeProceduralLocalRotationsInto(ws, motions[i % motions.size], nowSec)
                val applied = players[i].evaluateInto(nowSec = nowSec, workspace = ws, resolve = resolve)
                if (applied) {
                    val sample = ws.localRot[0] + ws.localRot[3]
                    blackhole.consume(sample)
                    intoChecksum += sample
                }
            }
            evaluateIntoSamplesNs[s] = System.nanoTime() - t0
        }

        for (s in 0 until sampleCount) {
            val nowSec = 3.0f + s * 0.033f
            val t1 = System.nanoTime()
            for (i in 0 until avatarCount) {
                val pose = players[i].evaluate(nowSec = nowSec, baseRotations = baseRotations, resolve = resolve)
                val head = pose.rotations["mHead"]
                if (head != null) {
                    val sample = head.w + head.x
                    blackhole.consume(sample)
                    mapChecksum += sample
                }
            }
            evaluateMapSamplesNs[s] = System.nanoTime() - t1
        }

        val flushedBlackhole = blackhole.flush()
        assertTrue("Expected finite evaluateInto checksum", intoChecksum.isFinite())
        assertTrue("Expected finite evaluate checksum", mapChecksum.isFinite())
        assertTrue("Expected benchmark blackhole to consume results", blackhole.consumedCount > 0L)
        assertTrue("Expected benchmark blackhole state to advance", flushedBlackhole != initialBlackholeState)

        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "animation_player_evaluate_into_24_avatars",
            samplesNanos = evaluateIntoSamplesNs,
            unit = "ms",
        )
        BenchmarkReporter.recordNanos(
            suite = SUITE,
            metric = "animation_player_evaluate_map_24_avatars",
            samplesNanos = evaluateMapSamplesNs,
            unit = "ms",
        )
    }

    private companion object {
        const val SUITE = "AvatarAnimationPipelineBenchmarkTest"
    }
}
