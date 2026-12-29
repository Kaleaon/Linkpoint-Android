package app.linkpoint.core

import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraBookmarkCodec
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRail
import app.linkpoint.core.scene.CameraRailCodec
import app.linkpoint.core.scene.CameraRailDirection
import app.linkpoint.core.scene.CameraRailEasing
import app.linkpoint.core.scene.CameraRailPreset
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class CameraRailTest {

    private fun bookmark(
        id: String,
        yaw: Float,
        pitch: Float = 0.2f,
        distance: Float = 6f,
        fov: Float = 60f,
        roll: Float = 0f,
        mode: CameraMode = CameraMode.FOCUS,
        focusTarget: Vec3? = Vec3(128f, 128f, 25f),
        freeOffset: Vec3 = Vec3.ZERO,
    ) = CameraBookmark(
        id = id,
        name = "KF_$id",
        yaw = yaw,
        pitch = pitch,
        distance = distance,
        fovDegrees = fov,
        mode = mode,
        focusTarget = focusTarget,
        freeOffset = freeOffset,
        rollDegrees = roll,
    )

    @Test
    fun codecRoundTripsValidRailsAndDropsInvalidOrMalformedPayloads() {
        val valid = CameraRail(
            id = "rail-1",
            name = "Avatar Dolly",
            keyframes = listOf(
                bookmark("1", yaw = 0f, distance = 4f, fov = 50f, roll = -5f),
                bookmark("2", yaw = 1.2f, distance = 8f, fov = 70f, roll = 5f),
                bookmark("3", yaw = -2.4f, distance = 12f, fov = 45f, roll = 0f),
            ),
            durationSeconds = 12f,
            easing = CameraRailEasing.EASE_IN_OUT,
            recordOnPlay = true,
        )
        val tooFewKeyframes = CameraRail(
            id = "rail-bad",
            name = "Single",
            keyframes = listOf(bookmark("1", yaw = 0f)),
        )

        val encoded = CameraRailCodec.encode(listOf(valid, tooFewKeyframes))
        val decoded = CameraRailCodec.decode(encoded)

        assertEquals(1, decoded.size)
        assertEquals("rail-1", decoded[0].id)
        assertEquals("Avatar Dolly", decoded[0].name)
        assertEquals(3, decoded[0].keyframes.size)
        assertEquals(12f, decoded[0].durationSeconds, 1e-3f)
        assertEquals(CameraRailEasing.EASE_IN_OUT, decoded[0].easing)
        assertTrue(decoded[0].recordOnPlay)

        assertTrue(CameraRailCodec.decode(null).isEmpty())
        assertTrue(CameraRailCodec.decode("not valid json").isEmpty())
        assertTrue(CameraRailCodec.decode("{}").isEmpty())
    }

    @Test
    fun playerInterpolatesSmoothlyAcrossYawWrapBoundary() {
        val rig = CameraRig()
        val startYaw = (PI - 0.15).toFloat()
        val endYaw = (-PI + 0.15).toFloat()
        val rail = CameraRail(
            id = "wrap-rail",
            name = "Wrap Sweep",
            keyframes = listOf(
                bookmark("1", yaw = startYaw, distance = 4f, fov = 50f, roll = -10f, focusTarget = Vec3(10f, 20f, 30f)),
                bookmark("2", yaw = endYaw, distance = 10f, fov = 80f, roll = 10f, focusTarget = Vec3(20f, 30f, 40f)),
            ),
            durationSeconds = 2f,
            easing = CameraRailEasing.LINEAR,
        )

        var completedNaturally: Boolean? = null
        assertTrue(rig.startCameraRail(rail) { completedNaturally = it })
        assertTrue(rig.railPlaybackFlow.value.isPlaying)

        // Step in small increments and verify yaw stays near ±PI (shortest arc ~0.3 rad total, never crossing 0).
        var prevYaw = startYaw
        repeat(20) {
            assertTrue(rig.stepCameraRail(0.1f))
            val delta = abs(CameraRig.wrapAngle(rig.yaw - prevYaw))
            assertTrue("Yaw jump too large: $delta", delta < 0.25f)
            assertTrue("Shortest-arc yaw across ±PI should not pass through 0 (got ${rig.yaw})", abs(rig.yaw) > 2.5f)
            prevYaw = rig.yaw
        }

        assertFalse(rig.railPlaybackFlow.value.isPlaying)
        assertEquals(true, completedNaturally)
        assertEquals(10f, rig.distance, 1e-2f)
        assertEquals(80f, rig.fovDegrees, 1e-2f)
        assertEquals(10f, rig.rollDegrees, 1e-2f)
    }

    @Test
    fun playerEnforcesRlvaDistanceUnlockAndForcedMouselookLimits() {
        val rig = CameraRig()
        rig.applyDistanceLimits(minMeters = 3f, maxMeters = 6f, allowCameraUnlock = false)

        val rail = CameraRail(
            id = "rlva-rail",
            name = "Clamped Sweep",
            keyframes = listOf(
                bookmark("1", yaw = 0f, distance = 1.5f, mode = CameraMode.FOCUS),
                bookmark("2", yaw = 1f, distance = 20f, mode = CameraMode.FREE_PAN),
            ),
            durationSeconds = 2f,
            easing = CameraRailEasing.LINEAR,
        )

        assertTrue(rig.startCameraRail(rail))
        assertTrue(rig.stepCameraRail(0.5f))
        assertEquals("Decoupled mode must be clamped to ORBIT when @camunlock=n", CameraMode.ORBIT, rig.mode)
        assertTrue("Distance must respect @camdistmin/@camdistmax", rig.distance in 3f..6f)

        // Forced mouselook cancels playback immediately.
        rig.applyDistanceLimits(minMeters = null, maxMeters = 0.0f, allowCameraUnlock = false)
        assertFalse("Forced mouselook must cancel active rail immediately", rig.railPlaybackFlow.value.isPlaying)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
        assertFalse("Starting a rail while mouselook is forced must be rejected", rig.startCameraRail(rail))
    }

    @Test
    fun manualOrbitPanZoomAndGyroCancelRailImmediately() {
        val rail = CameraRail(
            id = "cancel-rail",
            name = "Cancelable",
            keyframes = listOf(
                bookmark("1", yaw = 0f, distance = 5f),
                bookmark("2", yaw = 1f, distance = 9f),
            ),
            durationSeconds = 4f,
        )

        // Orbit cancels
        val rig1 = CameraRig()
        var completed1: Boolean? = null
        assertTrue(rig1.startCameraRail(rail) { completed1 = it })
        rig1.orbit(0.1f, 0.05f)
        assertFalse(rig1.railPlaybackFlow.value.isPlaying)
        assertEquals(false, completed1)

        // Pan cancels
        val rig2 = CameraRig()
        assertTrue(rig2.startCameraRail(rail))
        rig2.pan(0.5f, 0.2f)
        assertFalse(rig2.railPlaybackFlow.value.isPlaying)

        // Zoom cancels
        val rig3 = CameraRig()
        assertTrue(rig3.startCameraRail(rail))
        rig3.zoom(1.0f)
        assertFalse(rig3.railPlaybackFlow.value.isPlaying)

        // Gyro delta cancels
        val rig4 = CameraRig()
        assertTrue(rig4.startCameraRail(rail))
        rig4.applyGyroDelta(0.05f, 0.02f)
        assertFalse(rig4.railPlaybackFlow.value.isPlaying)
    }

    @Test
    fun proceduralPresetsGenerateValidRailsWithUnwrappedYawProgressionAndCodecCompatibility() {
        val rig = CameraRig().apply {
            yaw = 0.75f
            pitch = 0.25f
            distance = 4.5f
            fovDegrees = 55f
            rollDegrees = 0f
        }

        for (preset in CameraRailPreset.entries) {
            for (direction in CameraRailDirection.entries) {
                val rail = preset.buildRailFromAnchor(
                    anchor = rig.captureRailAnchorPose(),
                    direction = direction,
                    durationSeconds = 8f,
                    easing = CameraRailEasing.LINEAR,
                )
                assertTrue("${preset.name} must build a valid rail", rail.isValid)
                assertTrue(
                    "${preset.name} must have 5..8 keyframes (got ${rail.keyframes.size})",
                    rail.keyframes.size in 5..CameraRail.MAX_KEYFRAMES,
                )

                // Codec round-trip compatibility
                val decoded = CameraRailCodec.decode(CameraRailCodec.encode(listOf(rail)))
                assertEquals(1, decoded.size)
                assertEquals(rail.keyframes.size, decoded.single().keyframes.size)

                // Verify unwrapped yaw progresses monotonically in the chosen direction
                var totalYawDelta = 0f
                for (i in 1 until rail.keyframes.size) {
                    val delta = CameraRig.wrapAngle(rail.keyframes[i].yaw - rail.keyframes[i - 1].yaw)
                    assertTrue(
                        "${preset.name} (${direction.name}) step $i delta=$delta should follow sign ${direction.sign}",
                        delta * direction.sign > 0f,
                    )
                    totalYawDelta += delta
                }
                if (preset == CameraRailPreset.ORBIT_360) {
                    assertEquals(direction.sign * (2.0 * PI).toFloat(), totalYawDelta, 1e-3f)
                } else if (preset == CameraRailPreset.ARC_180) {
                    assertEquals(direction.sign * PI.toFloat(), totalYawDelta, 1e-3f)
                }
            }
        }
    }

    @Test
    fun proceduralPresetsRespectRlvaDistanceUnlockAndForcedMouselookDuringPlayback() {
        for (preset in CameraRailPreset.entries) {
            val rig = CameraRig().apply {
                yaw = 0.2f
                pitch = 0.2f
                distance = 4.5f
            }
            rig.applyDistanceLimits(minMeters = 3.0f, maxMeters = 5.0f, allowCameraUnlock = false)

            val rail = preset.buildRailFromAnchor(
                anchor = rig.captureRailAnchorPose(),
                direction = CameraRailDirection.CLOCKWISE,
                durationSeconds = 4f,
                easing = CameraRailEasing.LINEAR,
            )
            assertTrue("${preset.name} must start when mouselook is not forced", rig.startCameraRail(rail))
            repeat(8) {
                assertTrue(rig.stepCameraRail(0.5f))
                assertEquals(
                    "${preset.name} must stay in ORBIT when @camunlock=n",
                    CameraMode.ORBIT,
                    rig.mode,
                )
                assertTrue(
                    "${preset.name} distance ${rig.distance} must stay within RLVa [3.0, 5.0]",
                    rig.distance in 3.0f..5.0f,
                )
            }
            assertFalse(rig.railPlaybackFlow.value.isPlaying)

            // Forced mouselook rejects starting procedural rails
            rig.applyDistanceLimits(minMeters = null, maxMeters = 0.0f, allowCameraUnlock = false)
            assertFalse(
                "${preset.name} must be rejected when mouselook is forced",
                rig.startCameraRail(rail),
            )
        }
    }

    @Test
    fun previewPlaybackRestoresStartingPoseOnCompletionAndCancellationAndRespectsMouselookLock() {
        val startFocus = Vec3(110f, 140f, 32f)
        val rig = CameraRig()
        rig.focusOn(startFocus)
        rig.yaw = 0.65f
        rig.pitch = 0.35f
        rig.distance = 5.5f
        rig.fovDegrees = 52f
        rig.rollDegrees = -6f

        val rail = CameraRailPreset.ARC_180.buildRailFromAnchor(
            anchor = rig.captureRailAnchorPose(),
            direction = CameraRailDirection.COUNTER_CLOCKWISE,
            durationSeconds = 2f,
            easing = CameraRailEasing.LINEAR,
        )

        // Natural completion restores starting pose
        var completedNatural: Boolean? = null
        assertTrue(
            rig.startCameraRail(
                rail = rail,
                recordingActive = false,
                restorePoseOnEnd = true,
            ) { completedNatural = it },
        )
        assertTrue(rig.stepCameraRail(1f))
        assertTrue("Camera should move mid-preview", abs(CameraRig.wrapAngle(rig.yaw - 0.65f)) > 0.5f)
        assertTrue(rig.stepCameraRail(1f))
        assertFalse(rig.railPlaybackFlow.value.isPlaying)
        assertEquals(true, completedNatural)
        assertEquals(CameraMode.FOCUS, rig.mode)
        assertEquals(0.65f, rig.yaw, 1e-4f)
        assertEquals(0.35f, rig.pitch, 1e-4f)
        assertEquals(5.5f, rig.distance, 1e-4f)
        assertEquals(52f, rig.fovDegrees, 1e-4f)
        assertEquals(-6f, rig.rollDegrees, 1e-4f)
        assertEquals(startFocus, rig.focusTarget?.fallbackPosition)

        // Early cancellation restores starting pose
        var completedCancel: Boolean? = null
        assertTrue(
            rig.startCameraRail(
                rail = rail,
                recordingActive = false,
                restorePoseOnEnd = true,
            ) { completedCancel = it },
        )
        assertTrue(rig.stepCameraRail(0.8f))
        rig.cancelCameraRail()
        assertFalse(rig.railPlaybackFlow.value.isPlaying)
        assertEquals(false, completedCancel)
        assertEquals(0.65f, rig.yaw, 1e-4f)
        assertEquals(0.35f, rig.pitch, 1e-4f)
        assertEquals(5.5f, rig.distance, 1e-4f)
        assertEquals(52f, rig.fovDegrees, 1e-4f)
        assertEquals(-6f, rig.rollDegrees, 1e-4f)
        assertEquals(startFocus, rig.focusTarget?.fallbackPosition)

        // Forced RLVa mouselook lock suppresses pose restoration
        assertTrue(
            rig.startCameraRail(
                rail = rail,
                recordingActive = false,
                restorePoseOnEnd = true,
            ),
        )
        assertTrue(rig.stepCameraRail(0.5f))
        rig.applyDistanceLimits(minMeters = null, maxMeters = 0.0f, allowCameraUnlock = false)
        assertFalse(rig.railPlaybackFlow.value.isPlaying)
        assertEquals(CameraMode.MOUSELOOK, rig.mode)
    }

    @Test
    fun defaultRailNameIncludesDirectionLabel() {
        assertEquals(
            "360° Orbit CW (8s)",
            CameraRailPreset.ORBIT_360.defaultRailName(8f, CameraRailDirection.CLOCKWISE),
        )
        assertEquals(
            "360° Orbit CCW (8s)",
            CameraRailPreset.ORBIT_360.defaultRailName(8f, CameraRailDirection.COUNTER_CLOCKWISE),
        )
        assertEquals(
            "180° Arc CCW (12s)",
            CameraRailPreset.ARC_180.defaultRailName(12f, CameraRailDirection.COUNTER_CLOCKWISE),
        )
    }

    @Test
    fun bookmarkCodecAndRailPlayerInterpolateOptionalDofFocusDistanceBackwardCompatibly() {
        // Legacy JSON without dofFocusDistanceMeters decodes with null (backward compatible).
        val legacyJson = """[{"id":"legacy","name":"Old","yaw":0.1,"pitch":0.2,"distance":5.0,"fovDegrees":60.0,"mode":"ORBIT"}]"""
        val legacyDecoded = CameraBookmarkCodec.decode(legacyJson)
        assertEquals(1, legacyDecoded.size)
        assertEquals(null, legacyDecoded[0].dofFocusDistanceMeters)

        // Keyframes with optional dofFocusDistanceMeters round-trip and interpolate via Catmull-Rom during playback.
        val rail = CameraRail(
            id = "dof-rail",
            name = "Rack Focus Dolly",
            keyframes = listOf(
                bookmark("1", yaw = 0f, distance = 4f).copy(dofFocusDistanceMeters = 2.0f),
                bookmark("2", yaw = 0.5f, distance = 6f).copy(dofFocusDistanceMeters = 6.0f),
                bookmark("3", yaw = 1.0f, distance = 8f).copy(dofFocusDistanceMeters = 10.0f),
            ),
            durationSeconds = 2f,
            easing = CameraRailEasing.LINEAR,
        )
        val roundTripped = CameraRailCodec.decode(CameraRailCodec.encode(listOf(rail))).single()
        assertEquals(2.0f, roundTripped.keyframes[0].dofFocusDistanceMeters!!, 1e-4f)
        assertEquals(6.0f, roundTripped.keyframes[1].dofFocusDistanceMeters!!, 1e-4f)
        assertEquals(10.0f, roundTripped.keyframes[2].dofFocusDistanceMeters!!, 1e-4f)

        val rig = CameraRig()
        assertTrue(rig.startCameraRail(roundTripped))
        assertTrue(rig.stepCameraRail(1.0f))
        val midDof = rig.currentRailDofFocusDistanceMeters
        assertTrue("Expected rail DoF near midpoint 6.0m, got $midDof", midDof != null && abs(midDof - 6.0f) < 0.25f)
        assertEquals(midDof, rig.railPlaybackFlow.value.activeDofFocusDistanceMeters)

        // Completing the rail clears active rail DoF focus override.
        assertTrue(rig.stepCameraRail(1.0f))
        assertFalse(rig.railPlaybackFlow.value.isPlaying)
        assertEquals(null, rig.currentRailDofFocusDistanceMeters)
        assertEquals(null, rig.railPlaybackFlow.value.activeDofFocusDistanceMeters)
    }
}
