package app.linkpoint.viewer.ui

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.sqrt

class SphericalMathTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun normalizesYawAndClampsPitchAndFov() {
        assertEquals(0f, SphericalMath.normalizeYawDegrees(360f), 0.001f)
        assertEquals(350f, SphericalMath.normalizeYawDegrees(-10f), 0.001f)
        assertEquals(45f, SphericalMath.normalizeYawDegrees(765f), 0.001f)
        assertEquals(0f, SphericalMath.normalizeYawDegrees(Float.NaN), 0.001f)

        assertEquals(SphericalMath.MAX_PITCH_DEG, SphericalMath.clampPitchDegrees(120f), 0.001f)
        assertEquals(SphericalMath.MIN_PITCH_DEG, SphericalMath.clampPitchDegrees(-120f), 0.001f)

        assertEquals(SphericalMath.MIN_FOV_DEG, SphericalMath.clampFovDegrees(10f), 0.001f)
        assertEquals(SphericalMath.MAX_FOV_DEG, SphericalMath.clampFovDegrees(150f), 0.001f)
        assertEquals(SphericalMath.DEFAULT_FOV_DEG, SphericalMath.clampFovDegrees(Float.POSITIVE_INFINITY), 0.001f)
    }

    @Test
    fun extractsGpanoPoseHeadingDegreesFromElementAndAttributeXmp() {
        val elementXmp = """
            <x:xmpmeta xmlns:x="adobe:ns:meta/">
              <rdf:RDF xmlns:rdf="http://www.w3.org/1999/02/22-rdf-syntax-ns#">
                <rdf:Description xmlns:GPano="http://ns.google.com/photos/1.0/panorama/">
                  <GPano:ProjectionType>equirectangular</GPano:ProjectionType>
                  <GPano:PoseHeadingDegrees>135.5</GPano:PoseHeadingDegrees>
                </rdf:Description>
              </rdf:RDF>
            </x:xmpmeta>
        """.trimIndent()
        assertEquals(135.5f, SphericalMath.extractGpanoPoseHeadingDegrees(elementXmp)!!, 0.01f)
        assertEquals(135.5f, SphericalMath.extractGpanoPoseHeadingDegrees(elementXmp.toByteArray())!!, 0.01f)

        val attrXmp = """<rdf:Description GPano:PoseHeadingDegrees="-20" />"""
        assertEquals(340f, SphericalMath.extractGpanoPoseHeadingDegrees(attrXmp)!!, 0.01f)

        assertNull(SphericalMath.extractGpanoPoseHeadingDegrees("no xmp metadata here"))
        assertNull(SphericalMath.extractGpanoPoseHeadingDegrees(null as String?))
    }

    @Test
    fun formatsCompassHeadingPillLabels() {
        val north = SphericalMath.formatCompassHeading(4f)
        assertEquals("NW", north.leftCardinal)
        assertEquals("N 004°", north.centerLabel)
        assertEquals("NE", north.rightCardinal)

        val east = SphericalMath.formatCompassHeading(90f)
        assertEquals("NE", east.leftCardinal)
        assertEquals("E 090°", east.centerLabel)
        assertEquals("SE", east.rightCardinal)
    }

    @Test
    fun projectAndUnprojectRoundTripMatchesSphericalDirection() {
        val camYaw = 35f
        val camPitch = -10f
        val fov = 75f
        val aspect = 9f / 16f

        val targetYaw = 48f
        val targetPitch = -2f
        val projected = SphericalMath.projectSphericalToViewport(
            targetYawDeg = targetYaw,
            targetPitchDeg = targetPitch,
            cameraYawDeg = camYaw,
            cameraPitchDeg = camPitch,
            fovDeg = fov,
            aspectRatio = aspect,
        )
        assertTrue(projected.visible)
        assertTrue(projected.normX in 0f..1f)
        assertTrue(projected.normY in 0f..1f)

        val unprojected = SphericalMath.unprojectViewportToSpherical(
            normX = projected.normX,
            normY = projected.normY,
            cameraYawDeg = camYaw,
            cameraPitchDeg = camPitch,
            fovDeg = fov,
            aspectRatio = aspect,
        )
        assertEquals(targetYaw, unprojected.yawDeg, 0.5f)
        assertEquals(targetPitch, unprojected.pitchDeg, 0.5f)

        // Point directly behind camera must be culled
        val behind = SphericalMath.projectSphericalToViewport(
            targetYawDeg = camYaw + 180f,
            targetPitchDeg = 0f,
            cameraYawDeg = camYaw,
            cameraPitchDeg = camPitch,
            fovDeg = fov,
            aspectRatio = aspect,
        )
        assertFalse(behind.visible)
    }

    @Test
    fun buildsUnitInwardSphereMeshWithValidIndices() {
        val mesh = SphericalMath.buildInwardSphereMesh(stacks = 16, slices = 32)
        val vertexCount = (16 + 1) * (32 + 1)
        assertEquals(vertexCount * 3, mesh.positions.size)
        assertEquals(vertexCount * 2, mesh.texCoords.size)
        assertEquals(16 * 32 * 6, mesh.indices.size)

        // Every vertex lies on the unit sphere
        for (i in 0 until vertexCount) {
            val x = mesh.positions[i * 3]
            val y = mesh.positions[i * 3 + 1]
            val z = mesh.positions[i * 3 + 2]
            val len = sqrt(x * x + y * y + z * z)
            assertEquals(1f, len, 0.001f)
        }
        // Every index references a valid vertex
        for (idx in mesh.indices) {
            assertTrue(idx.toInt() in 0 until vertexCount)
        }
    }
}
