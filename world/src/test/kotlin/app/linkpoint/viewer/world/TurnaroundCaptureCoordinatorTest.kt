package app.linkpoint.viewer.world

import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.viewer.world.shared.TurnaroundCaptureResult
import app.linkpoint.viewer.world.shared.TurnaroundRetakeResult
import app.linkpoint.viewer.world.shared.captureTurnaroundSequence
import app.linkpoint.viewer.world.shared.retakeSingleTurnaroundAngle
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class TurnaroundCaptureCoordinatorTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun captureTurnaroundSequenceStepsAllAnglesReportsProgressAndRestoresAnchor() = runBlocking {
        val rig = CameraRig().apply {
            yaw = 0.4f
            pitch = 0.2f
            distance = 4.5f
        }
        val steps = mutableListOf<String>()
        val capturedYaws = mutableListOf<Float>()
        val recycled = mutableListOf<String>()

        val result = captureTurnaroundSequence(
            cameraRig = rig,
            preset = TurnaroundPreset.LOOKBOOK_4,
            scrimDelayMs = 0L,
            onStepProgress = { step, total, label ->
                val _ = steps.add("$step/$total:$label")
            },
            awaitFrameReady = { true },
            captureFrame = { angle ->
                val _ = capturedYaws.add(rig.yaw)
                "frame_${angle.index}_${angle.label}"
            },
            recycleFrame = { frame ->
                val _ = recycled.add(frame)
            },
        )

        assertTrue(result is TurnaroundCaptureResult.Success)
        val success = result as TurnaroundCaptureResult.Success
        assertEquals(4, success.frames.size)
        assertEquals(
            listOf("1/4:Front", "2/4:Left", "3/4:Back", "4/4:Right"),
            steps,
        )
        assertEquals(4, capturedYaws.size)
        assertTrue(recycled.isEmpty())
        // Original anchor pose is restored after completion
        assertEquals(0.4f, rig.yaw, 1e-4f)
        assertEquals(0.2f, rig.pitch, 1e-4f)
        assertEquals(4.5f, rig.distance, 1e-4f)
    }

    @Test
    fun timeoutMidSequenceRestoresAnchorAndRecyclesPartialFrames() = runBlocking {
        val rig = CameraRig().apply {
            yaw = -0.6f
            pitch = 0.35f
            distance = 5.0f
        }
        val recycled = mutableListOf<String>()
        var callCount = 0

        val result = captureTurnaroundSequence(
            cameraRig = rig,
            preset = TurnaroundPreset.VENDOR_6,
            scrimDelayMs = 0L,
            awaitFrameReady = {
                callCount++
                callCount <= 2
            },
            captureFrame = { angle -> "partial_${angle.index}" },
            recycleFrame = { frame ->
                val _ = recycled.add(frame)
            },
        )

        assertEquals(TurnaroundCaptureResult.TimedOut, result)
        assertEquals(listOf("partial_0", "partial_1"), recycled)
        assertEquals(-0.6f, rig.yaw, 1e-4f)
        assertEquals(0.35f, rig.pitch, 1e-4f)
        assertEquals(5.0f, rig.distance, 1e-4f)
    }

    @Test
    fun cancellationMidSequenceRestoresAnchorAndRecyclesPartialFrames() = runBlocking {
        val rig = CameraRig().apply {
            yaw = 1.2f
            pitch = 0.15f
            distance = 3.5f
        }
        val recycled = mutableListOf<String>()
        var cancelled = false

        try {
            val _ = captureTurnaroundSequence(
                cameraRig = rig,
                preset = TurnaroundPreset.LOOKBOOK_4,
                scrimDelayMs = 0L,
                awaitFrameReady = { true },
                captureFrame = { angle ->
                    if (angle.index == 2) throw CancellationException("User cancelled")
                    "frame_${angle.index}"
                },
                recycleFrame = { frame ->
                    val _ = recycled.add(frame)
                },
            )
        } catch (_: CancellationException) {
            cancelled = true
        }

        assertTrue(cancelled)
        assertEquals(listOf("frame_0", "frame_1"), recycled)
        assertEquals(1.2f, rig.yaw, 1e-4f)
        assertEquals(0.15f, rig.pitch, 1e-4f)
        assertEquals(3.5f, rig.distance, 1e-4f)
    }

    @Test
    fun rlvaBlockedReturnsImmediatelyWithoutMutatingRig() = runBlocking {
        val rig = CameraRig().apply {
            yaw = 0.9f
            cameraUnlockAllowed = false
        }
        val result = captureTurnaroundSequence(
            cameraRig = rig,
            preset = TurnaroundPreset.LOOKBOOK_4,
            scrimDelayMs = 0L,
            awaitFrameReady = { true },
            captureFrame = { "should_not_capture" },
            recycleFrame = {},
        )

        assertEquals(TurnaroundCaptureResult.BlockedByRlva, result)
        assertEquals(0.9f, rig.yaw, 1e-4f)
    }

    @Test
    fun retakeSingleAngleAppliesExactStoredPoseAndRestoresLiveAnchor() = runBlocking {
        val rig = CameraRig().apply {
            yaw = 0.2f
            pitch = 0.18f
            distance = 4.0f
        }
        val initialPlan = (
            captureTurnaroundSequence(
                cameraRig = rig,
                preset = TurnaroundPreset.VENDOR_6,
                scrimDelayMs = 0L,
                awaitFrameReady = { true },
                captureFrame = { it.label },
                recycleFrame = {},
            ) as TurnaroundCaptureResult.Success
            ).plan

        // Simulate user orbiting elsewhere before tapping Retake on tile #2
        rig.yaw = -1.1f
        rig.pitch = 0.42f
        rig.distance = 6.2f

        val targetPose = initialPlan.angles[2]
        var capturedYaw = Float.NaN
        var capturedPitch = Float.NaN
        var capturedDist = Float.NaN

        val retake = retakeSingleTurnaroundAngle(
            cameraRig = rig,
            angle = targetPose,
            scrimDelayMs = 0L,
            awaitFrameReady = { true },
            captureFrame = {
                capturedYaw = rig.yaw
                capturedPitch = rig.pitch
                capturedDist = rig.distance
                "retaken_${it.label}"
            },
        )

        assertTrue(retake is TurnaroundRetakeResult.Success)
        assertEquals("retaken_${targetPose.label}", (retake as TurnaroundRetakeResult.Success).frame)
        assertEquals(targetPose.yawRad, capturedYaw, 1e-4f)
        assertEquals(targetPose.pitchRad, capturedPitch, 1e-4f)
        assertEquals(targetPose.distanceMeters, capturedDist, 1e-4f)
        // Live camera pose restored after retake
        assertEquals(-1.1f, rig.yaw, 1e-4f)
        assertEquals(0.42f, rig.pitch, 1e-4f)
        assertEquals(6.2f, rig.distance, 1e-4f)
    }
}
