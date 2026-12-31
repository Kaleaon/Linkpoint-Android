package app.linkpoint.core

import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CameraSnapPreset
import app.linkpoint.core.scene.TurnaroundCapture
import app.linkpoint.core.scene.TurnaroundPreset
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs

class TurnaroundCaptureTest {

    @Test
    fun lookbook4PresetDerivesFromCardinalSnapPresetsAndPreservesAnchorFraming() {
        val rig = CameraRig().apply {
            yaw = 0.5f
            pitch = 0.22f
            distance = 4.2f
            fovDegrees = 52f
            rollDegrees = 3f
        }
        val anchor = rig.captureRailAnchorPose()
        val plan = TurnaroundCapture.buildPlan(
            preset = TurnaroundPreset.LOOKBOOK_4,
            anchor = anchor,
            subjectYawRad = 0f,
        )

        assertEquals(TurnaroundPreset.LOOKBOOK_4, plan.preset)
        assertEquals(2, plan.preset.columns)
        assertEquals(2, plan.preset.rows)
        assertEquals(4, plan.angles.size)
        assertEquals(listOf("Front", "Left", "Back", "Right"), plan.angles.map { it.label })

        val expectedOffsets = listOf(
            CameraSnapPreset.FRONT.yawOffsetRad,
            CameraSnapPreset.LEFT.yawOffsetRad,
            CameraSnapPreset.BEHIND.yawOffsetRad,
            CameraSnapPreset.RIGHT.yawOffsetRad,
        )
        for ((idx, angle) in plan.angles.withIndex()) {
            assertEquals(idx, angle.index)
            assertEquals(CameraRig.wrapAngle(expectedOffsets[idx]), angle.yawRad, 1e-4f)
            assertEquals(0.22f, angle.pitchRad, 1e-4f)
            assertEquals(4.2f, angle.distanceMeters, 1e-4f)
            assertEquals(52f, angle.fovDegrees, 1e-4f)
            assertEquals(3f, angle.rollDegrees, 1e-4f)
        }
    }

    @Test
    fun vendor6AndOrbit360PresetsProduceUniformOrbitalSteps() {
        val rig = CameraRig()
        val anchor = rig.captureRailAnchorPose()

        val vendor6 = TurnaroundCapture.buildPlan(TurnaroundPreset.VENDOR_6, anchor, subjectYawRad = 0f)
        assertEquals(3, vendor6.preset.columns)
        assertEquals(2, vendor6.preset.rows)
        assertEquals(6, vendor6.angles.size)
        assertEquals("Front", vendor6.angles.first().label)
        assertEquals("Back", vendor6.angles[3].label)

        val orbit8 = TurnaroundCapture.buildPlan(TurnaroundPreset.ORBIT_360_8, anchor, subjectYawRad = 0f)
        assertEquals(4, orbit8.preset.columns)
        assertEquals(2, orbit8.preset.rows)
        assertEquals(8, orbit8.angles.size)
        // Verify adjacent steps are spaced by 45 degrees (PI / 4)
        val expectedStep = (PI / 4.0).toFloat()
        for (i in 0 until orbit8.angles.size) {
            val a = orbit8.angles[i].yawRad
            val b = orbit8.angles[(i + 1) % orbit8.angles.size].yawRad
            val delta = abs(CameraRig.wrapAngle(a - b))
            assertEquals(expectedStep, delta, 1e-3f)
        }
    }

    @Test
    fun cameraRigStepsThroughTurnaroundPosesAndRestoresAnchorExactly() {
        val rig = CameraRig()
        rig.focusOn(Vec3(128f, 128f, 24f))
        rig.yaw = 0.75f
        rig.pitch = 0.30f
        rig.distance = 5.5f
        rig.fovDegrees = 55f
        rig.rollDegrees = -4f

        val anchor = rig.captureRailAnchorPose()
        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, anchor)

        for (angle in plan.angles) {
            assertTrue(rig.applyTurnaroundPose(angle))
            assertEquals(CameraMode.FOCUS, rig.mode)
            assertEquals(angle.yawRad, rig.yaw, 1e-4f)
            assertEquals(angle.pitchRad, rig.pitch, 1e-4f)
            assertEquals(angle.distanceMeters, rig.distance, 1e-4f)
        }

        rig.restoreTurnaroundAnchorPose(anchor)
        assertEquals(anchor.mode, rig.mode)
        assertEquals(anchor.yaw, rig.yaw, 1e-4f)
        assertEquals(anchor.pitch, rig.pitch, 1e-4f)
        assertEquals(anchor.distance, rig.distance, 1e-4f)
        assertEquals(anchor.fovDegrees, rig.fovDegrees, 1e-4f)
        assertEquals(anchor.rollDegrees, rig.rollDegrees, 1e-4f)
        assertEquals(anchor.focusTarget, rig.focusTarget?.fallbackPosition)
    }

    @Test
    fun rlvaCameraLockBlocksTurnaroundWithoutMutatingRig() {
        val rig = CameraRig().apply {
            yaw = 1.1f
            pitch = 0.25f
            distance = 4.0f
            cameraUnlockAllowed = false
        }
        assertFalse(TurnaroundCapture.canRunTurnaround(cameraUnlockAllowed = false, mouselookForced = false))
        assertFalse(TurnaroundCapture.canRunTurnaround(cameraUnlockAllowed = true, mouselookForced = true))
        assertTrue(TurnaroundCapture.canRunTurnaround(cameraUnlockAllowed = true, mouselookForced = false))

        val plan = TurnaroundCapture.buildPlan(TurnaroundPreset.LOOKBOOK_4, rig.captureRailAnchorPose())
        assertFalse(rig.applyTurnaroundPose(plan.angles.first()))
        assertEquals(1.1f, rig.yaw, 1e-4f)
        assertEquals(0.25f, rig.pitch, 1e-4f)
        assertEquals(4.0f, rig.distance, 1e-4f)
    }

    @Test
    fun thermalAndBatteryLimitsFallbackToLookbook4AndCapTileDimensions() {
        assertEquals(
            TurnaroundPreset.LOOKBOOK_4,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.ORBIT_360_8,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = true,
                thermalProtectionActive = false,
            ),
        )
        assertEquals(
            TurnaroundPreset.LOOKBOOK_4,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.VENDOR_6,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                thermalProtectionActive = true,
            ),
        )
        assertEquals(
            TurnaroundPreset.LOOKBOOK_4,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.VENDOR_6,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            ),
        )
        assertEquals(
            TurnaroundPreset.LOOKBOOK_4,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.ORBIT_360_8,
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            ),
        )
        assertEquals(
            TurnaroundPreset.VENDOR_6,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.VENDOR_6,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            ),
        )
        assertEquals(
            TurnaroundPreset.ORBIT_360_8,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.ORBIT_360_8,
                deviceTier = DeviceTier.STANDARD,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            ),
        )
        assertEquals(
            TurnaroundPreset.ORBIT_360_8,
            TurnaroundCapture.resolveEffectivePreset(
                requested = TurnaroundPreset.ORBIT_360_8,
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
            ),
        )

        assertEquals(
            TurnaroundCapture.MAX_TILE_LONG_EDGE_CONSTRAINED_PX,
            TurnaroundCapture.resolveTileMaxLongEdgePx(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = true,
                thermalProtectionActive = false,
                preset = TurnaroundPreset.LOOKBOOK_4,
            ),
        )
        assertEquals(
            TurnaroundCapture.MAX_TILE_LONG_EDGE_CONSTRAINED_PX,
            TurnaroundCapture.resolveTileMaxLongEdgePx(
                deviceTier = DeviceTier.CONSTRAINED,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                preset = TurnaroundPreset.LOOKBOOK_4,
            ),
        )
        assertEquals(
            TurnaroundCapture.MAX_TILE_LONG_EDGE_HIGH_END_PX,
            TurnaroundCapture.resolveTileMaxLongEdgePx(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                preset = TurnaroundPreset.LOOKBOOK_4,
            ),
        )
        assertEquals(
            TurnaroundCapture.MAX_TILE_LONG_EDGE_STANDARD_PX,
            TurnaroundCapture.resolveTileMaxLongEdgePx(
                deviceTier = DeviceTier.HIGH_END,
                batterySaverEnabled = false,
                thermalProtectionActive = false,
                preset = TurnaroundPreset.ORBIT_360_8,
            ),
        )
    }
}
