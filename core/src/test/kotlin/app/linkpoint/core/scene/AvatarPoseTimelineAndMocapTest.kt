package app.linkpoint.core.scene

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

class AvatarPoseTimelineAndMocapTest {

    @Test
    fun quatToBoneRotationDegRoundTripsWithToQuat() {
        val original = BoneRotationDeg(pitchDeg = -22f, yawDeg = 35f, rollDeg = 48f)
        val q = original.toQuat()
        val roundTripped = AvatarPoseTimelineEvaluator.quatToBoneRotationDeg(q)
        val q2 = roundTripped.toQuat()
        assertTrue(
            "Expected quaternion round-trip within 0.01 deg, dot=${abs(q.dot(q2))}",
            abs(q.dot(q2)) > 0.99999f,
        )
        assertEquals(original.pitchDeg, roundTripped.pitchDeg, 0.05f)
        assertEquals(original.yawDeg, roundTripped.yawDeg, 0.05f)
        assertEquals(original.rollDeg, roundTripped.rollDeg, 0.05f)
    }

    @Test
    fun evaluatorInterpolatesRotationsWithSlerpAndPositionsLinearly() {
        val kf0 = PoseTimelineKeyframe(
            id = "k0",
            timeSec = 0f,
            pose = AvatarPoseState(
                enabled = true,
                rotations = mapOf("mShoulderRight" to BoneRotationDeg(rollDeg = 0f)),
                positions = mapOf("mFaceJaw" to BonePositionOffset(z = 0f)),
            ),
        )
        val kf1 = PoseTimelineKeyframe(
            id = "k1",
            timeSec = 2f,
            pose = AvatarPoseState(
                enabled = true,
                rotations = mapOf("mShoulderRight" to BoneRotationDeg(rollDeg = 80f)),
                positions = mapOf("mFaceJaw" to BonePositionOffset(z = 0.02f)),
            ),
        )
        val timeline = AvatarPoseTimelineState(
            keyframes = listOf(kf0, kf1),
            loopInSec = 0f,
            loopOutSec = 2f,
        )

        val mid = AvatarPoseTimelineEvaluator.samplePoseAt(timeline, 1f)
        assertEquals(40f, mid.rotations["mShoulderRight"]?.rollDeg ?: 0f, 0.25f)
        assertEquals(0.01f, mid.positions["mFaceJaw"]?.z ?: 0f, 1e-4f)
    }

    @Test
    fun advancePlayheadWrapsWithinLoopBoundsAndStopsOneShot() {
        val timeline = AvatarPoseTimelineState(
            keyframes = listOf(
                PoseTimelineKeyframe(id = "k0", timeSec = 0f, pose = AvatarPoseState(enabled = true)),
                PoseTimelineKeyframe(id = "k1", timeSec = 4f, pose = AvatarPoseState(enabled = true)),
            ),
            playheadSec = 2.8f,
            isPlaying = true,
            loopEnabled = true,
            loopInSec = 1f,
            loopOutSec = 3f,
        )
        val (wrappedTime, stillPlaying) = AvatarPoseTimelineEvaluator.advancePlayhead(timeline, 0.5f)
        assertTrue(stillPlaying)
        assertEquals(1.3f, wrappedTime, 1e-3f)

        val oneShot = timeline.copy(loopEnabled = false, playheadSec = 3.8f)
        val (clampedTime, oneShotPlaying) = AvatarPoseTimelineEvaluator.advancePlayhead(oneShot, 0.5f)
        assertFalse(oneShotPlaying)
        assertEquals(4f, clampedTime, 1e-3f)
    }

    @Test
    fun mocapProcessorSmoothsJitterAndDecimatesStreamWithQuaternionRdp() {
        // 3 seconds at 30 Hz = 91 frames of a smooth wave + high-frequency camera jitter.
        val rawSamples = (0..90).map { i ->
            val t = i / 30f
            val baseAngle = 50f * sin(2.0 * PI * (t / 3.0)).toFloat()
            val jitter = if (i % 2 == 0) 1.2f else -1.2f
            MocapRawSample(
                timeSec = t,
                pose = AvatarPoseState(
                    enabled = true,
                    rotations = mapOf(
                        "mShoulderRight" to BoneRotationDeg(rollDeg = baseAngle + jitter),
                        "mHead" to BoneRotationDeg(yawDeg = 10f), // static bone
                    ),
                ),
            )
        }

        val result = MocapClipProcessor.process(
            samples = rawSamples,
            options = MocapProcessOptions(
                smoothingAlpha = 0.45f,
                rotationErrorThresholdDeg = 2.5f,
            ),
        )
        assertEquals(91, result.rawFrameCount)
        assertTrue(
            "Expected RDP decimation to significantly compact 91 frames (was ${result.decimatedKeyframeCount})",
            result.decimatedKeyframeCount in 4..25,
        )
        assertEquals(3.0f, result.durationSec, 0.05f)
        assertEquals(2, result.animatedBoneCount)
        assertEquals(0f, result.keyframes.first().timeSec, 1e-4f)
        assertEquals(3.0f, result.keyframes.last().timeSec, 0.05f)
    }

    @Test
    fun seamlessLoopBlendMatchesLoopInAndLoopOutOrientations() {
        val keyframes = (0..20).map { i ->
            val t = i * 0.1f
            PoseTimelineKeyframe(
                id = "k$i",
                timeSec = t,
                pose = AvatarPoseState(
                    enabled = true,
                    rotations = mapOf(
                        "mShoulderRight" to BoneRotationDeg(rollDeg = i * 4f), // 0 deg -> 80 deg
                    ),
                ),
            )
        }
        val blended = MocapClipProcessor.applySeamlessLoopBlend(
            keyframes = keyframes,
            loopInSec = 0.2f,
            loopOutSec = 2.0f,
            blendWindowSec = 0.4f,
        )
        val poseIn = AvatarPoseTimelineEvaluator.sampleKeyframesAt(blended, 0.2f)
        val poseOut = AvatarPoseTimelineEvaluator.sampleKeyframesAt(blended, 2.0f)
        val qIn = poseIn.rotations["mShoulderRight"]!!.toQuat()
        val qOut = poseOut.rotations["mShoulderRight"]!!.toQuat()
        val errDeg = MocapClipProcessor.angularErrorDeg(qIn, qOut)
        assertTrue("Expected seamless loop-in and loop-out to match (err=$errDeg deg)", errDeg < 0.25f)
    }

    @Test
    fun mocapFrameRecorderEnforces60SecondLimitAndBufferCap() {
        val recorder = MocapFrameRecorder(
            maxDurationSec = BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC,
            maxBufferedSamples = 20,
            minSampleIntervalMs = 30L,
        )
        recorder.start(basePose = AvatarPoseState.INACTIVE, startTimestampMs = 1_000L)
        val sampleLandmarks = mapOf(
            BodyLandmarkType.LEFT_HIP to BodyLandmark3D(0.12f, 0.0f, 0.0f, 0.95f),
            BodyLandmarkType.RIGHT_HIP to BodyLandmark3D(-0.12f, 0.0f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_SHOULDER to BodyLandmark3D(0.18f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.RIGHT_SHOULDER to BodyLandmark3D(-0.18f, -0.50f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_ELBOW to BodyLandmark3D(0.18f, -0.78f, 0.0f, 0.95f),
            BodyLandmarkType.LEFT_WRIST to BodyLandmark3D(0.18f, -1.03f, 0.0f, 0.95f),
        )

        var lastContinue = true
        for (i in 0 until 25) {
            lastContinue = recorder.recordBodyFrame(
                landmarks = sampleLandmarks,
                timestampMs = 1_000L + i * 50L,
            )
            if (!lastContinue) break
        }
        assertFalse("Recorder should stop once maxBufferedSamples is reached", lastContinue)
        assertTrue(recorder.maxDurationReached)
        assertEquals(20, recorder.frameCount)

        // Verify 60.0s hard duration cutoff on a fresh session.
        val durationRecorder = MocapFrameRecorder()
        durationRecorder.start(startTimestampMs = 0L)
        assertTrue(durationRecorder.recordBodyFrame(sampleLandmarks, timestampMs = 0L))
        assertTrue(durationRecorder.recordBodyFrame(sampleLandmarks, timestampMs = 30_000L))
        assertFalse(durationRecorder.recordBodyFrame(sampleLandmarks, timestampMs = 60_500L))
        val result = durationRecorder.stopAndProcess()
        assertTrue(result.durationSec <= BvhToAnimEncoder.SL_MAX_ANIMATION_DURATION_SEC)
    }

    @Test
    fun compileTimelineEmitsMultiKeyframeAnimV1WithCustomLoopPointsAndRoundTrips() {
        val timeline = AvatarPoseTimelineState(
            keyframes = listOf(
                PoseTimelineKeyframe(
                    id = "k0",
                    timeSec = 0f,
                    pose = AvatarPoseState(
                        enabled = true,
                        rotations = mapOf(
                            "mShoulderRight" to BoneRotationDeg(rollDeg = 10f),
                            "mHead" to BoneRotationDeg(yawDeg = -15f),
                        ),
                        positions = mapOf("mFaceJaw" to BonePositionOffset(z = 0f)),
                    ),
                ),
                PoseTimelineKeyframe(
                    id = "k1",
                    timeSec = 1.0f,
                    pose = AvatarPoseState(
                        enabled = true,
                        rotations = mapOf(
                            "mShoulderRight" to BoneRotationDeg(rollDeg = 70f),
                            "mHead" to BoneRotationDeg(yawDeg = 15f),
                        ),
                        positions = mapOf("mFaceJaw" to BonePositionOffset(z = 0.015f)),
                    ),
                ),
                PoseTimelineKeyframe(
                    id = "k2",
                    timeSec = 2.5f,
                    pose = AvatarPoseState(
                        enabled = true,
                        rotations = mapOf(
                            "mShoulderRight" to BoneRotationDeg(rollDeg = 20f),
                            "mHead" to BoneRotationDeg(yawDeg = 0f),
                        ),
                        positions = mapOf("mFaceJaw" to BonePositionOffset(z = 0.005f)),
                    ),
                ),
            ),
            loopEnabled = true,
            loopInSec = 0.25f,
            loopOutSec = 2.25f,
            seamlessLoopBlend = true,
        )

        val compiled = AvatarPoseAnimCompiler.compileTimeline(
            timeline = timeline,
            options = PoseAnimExportOptions(
                priority = 5,
                loop = true,
                easeInSec = 0.2f,
                easeOutSec = 0.2f,
                seamlessLoopBlend = true,
            ),
        )
        assertTrue(compiled.animBytes.isNotEmpty())
        assertEquals(3, compiled.jointCount)
        assertEquals(2.5f, compiled.durationSec, 1e-3f)

        val prepared = BvhToAnimCompiler.prepareForUpload(compiled.animBytes)
        val decoded = AnimDecoder.decode(prepared)
        assertEquals(1, decoded.version)
        assertEquals(0, decoded.subVersion)
        assertEquals(5, decoded.basePriority)
        assertTrue(decoded.loop)
        assertEquals(0.25f, decoded.loopInPoint, 1e-3f)
        assertEquals(2.25f, decoded.loopOutPoint, 1e-3f)

        val shoulderTrack = decoded.joints.first { it.name == "mShoulderRight" }
        assertTrue("Expected distinct multi-keyframe rotation keys", shoulderTrack.rotations.size >= 3)
        val qIn = decoded.sampleRotation(shoulderTrack, decoded.loopInPoint)!!
        val qOut = decoded.sampleRotation(shoulderTrack, decoded.loopOutPoint)!!
        assertTrue(
            "Expected compiled seamless loop-in and loop-out to match closely",
            MocapClipProcessor.angularErrorDeg(qIn, qOut) < 1.5f,
        )

        val jawTrack = decoded.joints.first { it.name == "mFaceJaw" }
        assertTrue("Expected distinct multi-keyframe position keys", jawTrack.positions.size >= 3)
    }

    @Test
    fun compileTimelineRejectsDurationBeyond60SecondsAndUnanimatableJoints() {
        assertThrows(IllegalArgumentException::class.java) {
            PoseTimelineKeyframe(
                timeSec = 60.5f,
                pose = AvatarPoseState(enabled = true),
            )
        }
        val badTimeline = AvatarPoseTimelineState(
            keyframes = listOf(
                PoseTimelineKeyframe(
                    timeSec = 0f,
                    pose = AvatarPoseState(enabled = true, rotations = mapOf("HEAD" to BoneRotationDeg(pitchDeg = 10f))),
                ),
                PoseTimelineKeyframe(
                    timeSec = 1f,
                    pose = AvatarPoseState(enabled = true, rotations = mapOf("HEAD" to BoneRotationDeg(pitchDeg = 20f))),
                ),
            ),
        )
        assertThrows(IllegalArgumentException::class.java) {
            AvatarPoseAnimCompiler.compileTimeline(badTimeline)
        }
    }
}
