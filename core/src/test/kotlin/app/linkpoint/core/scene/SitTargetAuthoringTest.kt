package app.linkpoint.core.scene

import app.linkpoint.core.TestTimeoutRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import kotlin.math.abs

class SitTargetAuthoringTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun zeroVectorGuardSubstitutesMinimalZWhenEnabled() {
        val zero = SitTargetSolver.resolveEnabledOffset(Vec3.ZERO)
        assertTrue(zero.zeroVectorSubstituted)
        assertEquals(0f, zero.offset.x, 1e-6f)
        assertEquals(0f, zero.offset.y, 1e-6f)
        assertEquals(0.001f, zero.offset.z, 1e-6f)

        val nonZero = SitTargetSolver.resolveEnabledOffset(Vec3(0.1f, -0.08f, 0.42f))
        assertFalse(nonZero.zeroVectorSubstituted)
        assertEquals(0.1f, nonZero.offset.x, 1e-6f)
        assertEquals(-0.08f, nonZero.offset.y, 1e-6f)
        assertEquals(0.42f, nonZero.offset.z, 1e-6f)
    }

    @Test
    fun snapToTopPlacesSitTargetOnPrimTopFaceAndRejectsZero() {
        val chairSeat = SitTargetSolver.snapToTopOffset(Vec3(0.6f, 0.6f, 0.84f))
        assertEquals(0f, chairSeat.x, 1e-6f)
        assertEquals(0f, chairSeat.y, 1e-6f)
        assertEquals(0.42f, chairSeat.z, 1e-6f)

        val paperThin = SitTargetSolver.snapToTopOffset(Vec3(0.5f, 0.5f, 0f))
        assertEquals(0.001f, paperThin.z, 1e-6f)
    }

    @Test
    fun solveGhostInstanceAppliesSlPelvisOffsetAndHeightScale() {
        val seat = SitTargetSeatConfig(
            linkNumber = 1,
            primLocalId = 42L,
            enabled = true,
            offset = Vec3(0f, -0.08f, 0.42f),
            rollDeg = 0f,
            pitchDeg = 0f,
            yawDeg = 90f,
            posture = SitTargetPosture.CHAIR,
        )
        val primPos = Vec3(10f, 20f, 25f)

        val avgGhost = SitTargetSolver.solveGhostInstance(
            seat = seat,
            primWorldPosition = primPos,
            primWorldRotation = Quat.IDENTITY,
            height = SitTargetAvatarHeight.AVERAGE,
            isActive = true,
        )
        // Pelvis Z = prim.z + offset.z + 0.35 * (1.8 / 1.8)
        assertEquals(10f, avgGhost.worldPosition.x, 1e-4f)
        assertEquals(19.92f, avgGhost.worldPosition.y, 1e-4f)
        assertEquals(25f + 0.42f + SitTargetSolver.SL_SIT_TARGET_PELVIS_Z_OFFSET, avgGhost.worldPosition.z, 1e-4f)

        val shortGhost = SitTargetSolver.solveGhostInstance(
            seat = seat,
            primWorldPosition = primPos,
            primWorldRotation = Quat.IDENTITY,
            height = SitTargetAvatarHeight.SHORT,
            isActive = true,
        )
        val tallGhost = SitTargetSolver.solveGhostInstance(
            seat = seat,
            primWorldPosition = primPos,
            primWorldRotation = Quat.IDENTITY,
            height = SitTargetAvatarHeight.TALL,
            isActive = true,
        )
        assertTrue(shortGhost.worldPosition.z < avgGhost.worldPosition.z)
        assertTrue(avgGhost.worldPosition.z < tallGhost.worldPosition.z)
    }

    @Test
    fun buildPosedGhostAvatarFacesProducesPelvisCenteredGeometryForAllPosturesAndHeights() {
        for (posture in SitTargetPosture.entries) {
            var prevHeightSpan = 0f
            for (height in SitTargetAvatarHeight.entries) {
                val faces = SitTargetSolver.buildPosedGhostAvatarFaces(posture, height)
                assertTrue("Expected non-empty faces for $posture / $height", faces.isNotEmpty())
                var minZ = Float.POSITIVE_INFINITY
                var maxZ = Float.NEGATIVE_INFINITY
                var vertexCount = 0
                for (face in faces) {
                    vertexCount += face.vertexCount
                    var i = 0
                    while (i + 2 < face.positions.size) {
                        val x = face.positions[i]
                        val y = face.positions[i + 1]
                        val z = face.positions[i + 2]
                        assertTrue(x.isFinite() && y.isFinite() && z.isFinite())
                        if (z < minZ) minZ = z
                        if (z > maxZ) maxZ = z
                        i += 3
                    }
                }
                assertTrue("Expected humanoid vertices for $posture / $height", vertexCount > 100)
                // Pelvis is at local origin (0,0,0), so head extends above 0 and legs/feet extend below 0.
                assertTrue("Expected head above pelvis for $posture / $height (maxZ=$maxZ)", maxZ > 0.4f)
                assertTrue("Expected legs below pelvis for $posture / $height (minZ=$minZ)", minZ < -0.15f)
                val span = maxZ - minZ
                assertTrue(
                    "Expected taller avatar height $height ($span m) to exceed previous ($prevHeightSpan m)",
                    span > prevHeightSpan,
                )
                prevHeightSpan = span
            }
        }
    }

    @Test
    fun singlePrimLslGenerationHandlesEnabledZeroGuardClearedAndOptions() {
        val enabledZero = SitTargetLslGenerator.generateSinglePrim(
            seat = SitTargetSeatConfig(
                enabled = true,
                offset = Vec3.ZERO,
                yawDeg = 90f,
            ),
            options = SitTargetScriptOptions(
                setClickActionSit = true,
                sitText = "Lounge \"Here\"",
            ),
        )
        assertTrue(enabledZero.contains("llSitTarget(<0.0000, 0.0000, 0.0010>,"))
        assertTrue(enabledZero.contains("llSetClickAction(CLICK_ACTION_SIT);"))
        assertTrue(enabledZero.contains("llSetSitText(\"Lounge \\\"Here\\\"\");"))

        val cleared = SitTargetLslGenerator.generateSinglePrim(
            seat = SitTargetSeatConfig(enabled = false),
            options = SitTargetScriptOptions(setClickActionSit = true, sitText = ""),
        )
        assertTrue(cleared.contains("llSitTarget(ZERO_VECTOR, ZERO_ROTATION);"))
        assertFalse(cleared.contains("llSetClickAction"))
        assertFalse(cleared.contains("llSetSitText"))
    }

    @Test
    fun linksetLslGenerationEmitsConsolidatedRootScript() {
        val lsl = SitTargetLslGenerator.generateLinkset(
            seats = listOf(
                SitTargetSeatConfig(
                    linkNumber = 2,
                    primLocalId = 102L,
                    primName = "Left Cushion",
                    enabled = true,
                    offset = Vec3(0f, -0.5f, 0.35f),
                    yawDeg = 0f,
                ),
                SitTargetSeatConfig(
                    linkNumber = 3,
                    primLocalId = 103L,
                    primName = "Right Cushion",
                    enabled = true,
                    offset = Vec3(0f, 0.5f, 0.35f),
                    yawDeg = 180f,
                ),
                SitTargetSeatConfig(
                    linkNumber = 1,
                    primLocalId = 101L,
                    primName = "Sofa Frame",
                    enabled = false,
                ),
            ),
            options = SitTargetScriptOptions(setClickActionSit = true, sitText = "Sit on Sofa"),
        )
        assertTrue(lsl.contains("llLinkSitTarget(1, ZERO_VECTOR, ZERO_ROTATION); // Sofa Frame"))
        assertTrue(lsl.contains("llLinkSitTarget(2, <0.0000, -0.5000, 0.3500>, <0.00000, 0.00000, 0.00000, 1.00000>); // Left Cushion"))
        assertTrue(lsl.contains("llLinkSitTarget(3, <0.0000, 0.5000, 0.3500>, <0.00000, 0.00000, 1.00000, 0.00000>); // Right Cushion"))
        assertTrue(lsl.contains("llSetClickAction(CLICK_ACTION_SIT);"))
        assertTrue(lsl.contains("llSetSitText(\"Sit on Sofa\");"))
    }

    @Test
    fun eulerDegreesToQuatProducesNormalizedQuaternion() {
        val q = SitTargetSolver.eulerDegreesToQuat(rollDeg = 15f, pitchDeg = -10f, yawDeg = 90f)
        val lenSq = q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w
        assertTrue(abs(lenSq - 1f) < 1e-4f)
    }
}
