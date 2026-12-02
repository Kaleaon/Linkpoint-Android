package app.linkpoint.core.xr

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sqrt
import kotlin.math.tan

/**
 * The XR view/projection seam (design §9, session 274): head pose + IPD →
 * per-eye `lookAt` triples, runtime FOV → projection. Pure, no engine,
 * no native code, no device.
 */
class XrCameraRigTest {

    private fun assertVec(expected: DoubleArray, actual: DoubleArray, delta: Double = 1e-9) {
        assertEquals(3, actual.size)
        for (i in 0..2) assertEquals("component $i", expected[i], actual[i], delta)
    }

    @Test fun identityPoseSplitsEyesAlongRight() {
        val head = doubleArrayOf(0.0, 0.0, 0.0)
        val identity = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
        val left = XrCameraRig.eyeView(head, identity, XrCameraRig.XrEye.LEFT)
        val right = XrCameraRig.eyeView(head, identity, XrCameraRig.XrEye.RIGHT)
        // IPD 0.064 → half 0.032 along +Y (right), left eye −, right eye +.
        assertVec(doubleArrayOf(0.0, -0.032, 0.0), left.eye)
        assertVec(doubleArrayOf(0.0, 0.032, 0.0), right.eye)
        // Both look along +X, up +Z.
        assertVec(doubleArrayOf(1.0, -0.032, 0.0), left.target)
        assertVec(doubleArrayOf(1.0, 0.032, 0.0), right.target)
        assertVec(doubleArrayOf(0.0, 0.0, 1.0), left.up)
        assertVec(doubleArrayOf(0.0, 0.0, 1.0), right.up)
    }

    @Test fun ninetyDegreeYawTurnsForwardToPlusY() {
        // Rotation about Z by +90°: q = (0, 0, sin45, cos45).
        val s = sqrt(2.0) / 2.0
        val yaw90 = doubleArrayOf(0.0, 0.0, s, s)
        val head = doubleArrayOf(10.0, 20.0, 1.7)
        val left = XrCameraRig.eyeView(head, yaw90, XrCameraRig.XrEye.LEFT)
        val right = XrCameraRig.eyeView(head, yaw90, XrCameraRig.XrEye.RIGHT)
        // Forward +X → +Y; right +Y → −X; left eye is head − half·right.
        assertVec(doubleArrayOf(10.032, 20.0, 1.7), left.eye)
        assertVec(doubleArrayOf(9.968, 20.0, 1.7), right.eye)
        assertVec(doubleArrayOf(10.032, 21.0, 1.7), left.target)
        assertVec(doubleArrayOf(9.968, 21.0, 1.7), right.target)
        assertVec(doubleArrayOf(0.0, 0.0, 1.0), left.up)
    }

    @Test fun zeroIpdCollapsesBothEyesToHead() {
        val head = doubleArrayOf(1.0, 2.0, 3.0)
        val identity = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
        val left = XrCameraRig.eyeView(head, identity, XrCameraRig.XrEye.LEFT, ipdMeters = 0.0)
        val right = XrCameraRig.eyeView(head, identity, XrCameraRig.XrEye.RIGHT, ipdMeters = 0.0)
        assertVec(head, left.eye)
        assertVec(head, right.eye)
        assertEquals(left, right)
    }

    @Test fun nonUnitQuaternionRotatesLikeUnit() {
        // (0,0,0,2) is the identity scaled by 2 — normalisation recovers it.
        val head = doubleArrayOf(0.0, 0.0, 0.0)
        val scaled = XrCameraRig.eyeView(head, doubleArrayOf(0.0, 0.0, 0.0, 2.0), XrCameraRig.XrEye.LEFT)
        val unit = XrCameraRig.eyeView(head, doubleArrayOf(0.0, 0.0, 0.0, 1.0), XrCameraRig.XrEye.LEFT)
        assertEquals(scaled, unit)
        // Zero-norm quaternion is the identity, not a crash.
        val zero = XrCameraRig.eyeView(head, doubleArrayOf(0.0, 0.0, 0.0, 0.0), XrCameraRig.XrEye.LEFT)
        assertEquals(unit, zero)
    }

    @Test fun rotateVectorAgreesWithDirectionFromOnPlusX() {
        // The trunk's established +X rotation (Environment.directionFrom):
        // a 90° yaw takes +X to +Y.
        val s = sqrt(2.0) / 2.0
        val yaw90 = doubleArrayOf(0.0, 0.0, s, s)
        assertVec(
            doubleArrayOf(0.0, 1.0, 0.0),
            XrCameraRig.rotateVector(yaw90, doubleArrayOf(1.0, 0.0, 0.0)),
        )
        assertVec(
            doubleArrayOf(0.0, 0.0, 1.0),
            XrCameraRig.rotateVector(yaw90, doubleArrayOf(0.0, 0.0, 1.0)),
        )
    }

    @Test fun flatEyeViewsAreIdenticalLeftAndRight() {
        val eye = doubleArrayOf(5.0, 6.0, 7.0)
        val target = doubleArrayOf(5.0, 6.0, 6.0)
        val up = doubleArrayOf(0.0, 0.0, 1.0)
        val (left, right) = XrCameraRig.flatEyeViews(eye, target, up)
        assertEquals(left, right)
        assertVec(eye, left.eye)
        assertVec(target, left.target)
        assertVec(up, left.up)
    }

    @Test fun symmetricProjectionMapsNearToMinusOneFarToPlusOne() {
        // 90° vertical, aspect 1, near 0.1, far 100.
        val m = XrCameraRig.symmetricProjection(PI / 2.0, 1.0, 0.1, 100.0)
        assertEquals(1.0, m[0], 1e-9)
        assertEquals(1.0, m[5], 1e-9)
        assertEquals(0.0, m[2], 1e-9)
        assertEquals(0.0, m[6], 1e-9)
        assertEquals(-1.0, XrCameraRig.project(m, 0.0, 0.0, -0.1)[2], 1e-9)
        assertEquals(1.0, XrCameraRig.project(m, 0.0, 0.0, -100.0)[2], 1e-9)
        // Centre ray stays centred in x/y at any depth; NDC z is NOT 0 at
        // mid-depth — perspective depth is nonlinear (z = −1 → 0.8018…
        // here, from −(f+n)/(f−n)·(−1) − 2fn/(f−n)).
        val centre = XrCameraRig.project(m, 0.0, 0.0, -1.0)
        assertEquals(0.0, centre[0], 1e-9)
        assertEquals(0.0, centre[1], 1e-9)
        assertEquals(0.8018018018018018, centre[2], 1e-9)
        // The 60° flat-world shape: tan(30°) on a unit near plane.
        val flat = XrCameraRig.symmetricProjection(Math.toRadians(60.0), 16.0 / 9.0, 0.1, 1000.0)
        assertEquals(1.0 / tan(Math.toRadians(30.0)) / (16.0 / 9.0), flat[0], 1e-9)
        assertEquals(1.0 / tan(Math.toRadians(30.0)), flat[5], 1e-9)
    }

    @Test fun asymmetricFovMapsFrustumEdgesToNdcEdges() {
        // angleLeft −30°, angleRight +20°, up/down ±45°, near 0.1.
        val fov = XrCameraRig.XrFov(
            angleLeft = Math.toRadians(-30.0),
            angleRight = Math.toRadians(20.0),
            angleUp = Math.toRadians(45.0),
            angleDown = Math.toRadians(-45.0),
        )
        val m = XrCameraRig.fovToProjection(fov, 0.1, 100.0)
        assertTrue("asymmetric frustum shifts the centre", m[2] != 0.0)
        // Left plane at near → NDC x −1; right plane → +1; top → +1; bottom → −1.
        val near = 0.1
        assertEquals(-1.0, XrCameraRig.project(m, near * tan(Math.toRadians(-30.0)), 0.0, -near)[0], 1e-9)
        assertEquals(1.0, XrCameraRig.project(m, near * tan(Math.toRadians(20.0)), 0.0, -near)[0], 1e-9)
        assertEquals(1.0, XrCameraRig.project(m, 0.0, near * tan(Math.toRadians(45.0)), -near)[1], 1e-9)
        assertEquals(-1.0, XrCameraRig.project(m, 0.0, near * tan(Math.toRadians(-45.0)), -near)[1], 1e-9)
    }

    @Test fun invalidInputsThrow() {
        val head = doubleArrayOf(0.0, 0.0, 0.0)
        val identity = doubleArrayOf(0.0, 0.0, 0.0, 1.0)
        assertThrows(IllegalArgumentException::class.java) {
            XrCameraRig.eyeView(head, identity, XrCameraRig.XrEye.LEFT, ipdMeters = -0.01)
        }
        assertThrows(IllegalArgumentException::class.java) {
            XrCameraRig.eyeView(doubleArrayOf(0.0, 0.0), identity, XrCameraRig.XrEye.LEFT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            XrCameraRig.eyeView(head, doubleArrayOf(0.0, 0.0, 0.0), XrCameraRig.XrEye.LEFT)
        }
        assertThrows(IllegalArgumentException::class.java) {
            XrCameraRig.eyeView(doubleArrayOf(0.0, Double.NaN, 0.0), identity, XrCameraRig.XrEye.LEFT)
        }
        val fov = XrCameraRig.XrFov(-0.5, 0.5, 0.5, -0.5)
        assertThrows(IllegalArgumentException::class.java) { XrCameraRig.fovToProjection(fov, 0.0, 100.0) }
        assertThrows(IllegalArgumentException::class.java) { XrCameraRig.fovToProjection(fov, 0.1, 0.1) }
        assertThrows(IllegalArgumentException::class.java) {
            XrCameraRig.fovToProjection(XrCameraRig.XrFov(0.5, -0.5, 0.5, -0.5), 0.1, 100.0)
        }
        assertThrows(IllegalArgumentException::class.java) {
            XrCameraRig.symmetricProjection(0.0, 1.0, 0.1, 100.0)
        }
    }
}
