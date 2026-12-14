package app.linkpoint.core

import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI

class CameraRigGyroDeltaTest {

    @Test
    fun applyGyroDeltaUpdatesMonoPoseAndClampsPitchInMouselook() {
        val rig = CameraRig()
        rig.mode = CameraMode.MOUSELOOK
        rig.yaw = 0f
        rig.pitch = 0f

        rig.applyGyroDelta(deltaYaw = 0.5f, deltaPitch = 0.3f)
        assertEquals(0.5f, rig.yaw, 1e-5f)
        assertEquals(0.3f, rig.pitch, 1e-5f)

        val pose = rig.resolveMono(Vec3(128f, 128f, 25f))
        assertTrue("Positive mouselook pitch must look upward", pose.center.z > pose.eye.z)

        // Clamp upper and lower mouselook bounds (-1.42..1.42)
        rig.applyGyroDelta(deltaYaw = 0f, deltaPitch = 5.0f)
        assertEquals(1.42f, rig.pitch, 1e-5f)

        rig.applyGyroDelta(deltaYaw = 0f, deltaPitch = -5.0f)
        assertEquals(-1.42f, rig.pitch, 1e-5f)
    }

    @Test
    fun applyGyroDeltaClampsPitchInOrbitAndFocusModes() {
        for (mode in listOf(CameraMode.ORBIT, CameraMode.FOCUS)) {
            val rig = CameraRig()
            rig.mode = mode
            rig.pitch = 0.2f

            // Positive deltaPitch (tilting phone upward) lowers orbit pitch toward -0.45f so camera looks up
            rig.applyGyroDelta(deltaYaw = 0.25f, deltaPitch = 2.0f)
            assertEquals("Lower pitch bound in $mode", -0.45f, rig.pitch, 1e-5f)

            // Negative deltaPitch (tilting phone downward) raises orbit pitch toward +1.42f
            rig.applyGyroDelta(deltaYaw = -0.25f, deltaPitch = -3.0f)
            assertEquals("Upper pitch bound in $mode", 1.42f, rig.pitch, 1e-5f)
        }
    }

    @Test
    fun applyGyroDeltaWrapsYawAndIgnoresNonFiniteOrZeroDeltas() {
        val rig = CameraRig()
        rig.yaw = PI.toFloat() - 0.1f
        rig.pitch = 0.2f

        rig.applyGyroDelta(deltaYaw = 0.3f, deltaPitch = 0f)
        assertTrue("Wrapped yaw should stay within [-PI, PI]", rig.yaw in -PI.toFloat()..PI.toFloat())

        val yawBefore = rig.yaw
        val pitchBefore = rig.pitch
        rig.applyGyroDelta(Float.NaN, 0.2f)
        rig.applyGyroDelta(0.2f, Float.POSITIVE_INFINITY)
        rig.applyGyroDelta(0f, 0f)
        assertEquals(yawBefore, rig.yaw, 1e-6f)
        assertEquals(pitchBefore, rig.pitch, 1e-6f)
    }

    @Test
    fun applyGyroDeltaPreservesRlvaDistanceLimitsAndCombinesWithTouchDrag() {
        val rig = CameraRig()
        rig.mode = CameraMode.ORBIT
        rig.distance = 12f
        rig.applyDistanceLimits(minMeters = 2.0f, maxMeters = 5.0f)
        assertEquals(5.0f, rig.distance, 1e-5f)

        // Simulate out-of-range distance before gyro delta to verify applyGyroDelta enforces clampDistance()
        rig.distance = 9.0f
        rig.applyGyroDelta(deltaYaw = 0.4f, deltaPitch = 0.1f)
        assertEquals("RLVa maxDistanceLimit must remain enforced", 5.0f, rig.distance, 1e-5f)

        rig.distance = 0.5f
        rig.applyGyroDelta(deltaYaw = -0.1f, deltaPitch = 0.05f)
        assertEquals("RLVa minDistanceLimit must remain enforced", 2.0f, rig.distance, 1e-5f)

        // Touch drag continues cleanly from the gyro-updated yaw without snapping back
        val yawAfterGyro = rig.yaw
        rig.handleTouchDrag(deltaXPx = -100f, deltaYPx = 0f)
        assertTrue("Touch drag must add to current gyro yaw", rig.yaw > yawAfterGyro + 0.5f)
        val yawAfterTouch = rig.yaw
        rig.applyGyroDelta(deltaYaw = 0.1f, deltaPitch = 0f)
        assertEquals("Subsequent gyro delta continues from touch-updated yaw", yawAfterTouch + 0.1f, rig.yaw, 1e-4f)
    }
}
