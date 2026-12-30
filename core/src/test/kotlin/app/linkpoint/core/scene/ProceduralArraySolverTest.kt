package app.linkpoint.core.scene

import app.linkpoint.core.model.ParcelFlags
import app.linkpoint.core.model.ParcelInfo
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import kotlin.math.abs

class ProceduralArraySolverTest {
    private val origin = Vec3(128f, 128f, 25f)
    private val defaultScale = Vec3(0.5f, 0.5f, 3f)

    @Test
    fun linearMode_generatesSteppedPositionsAndIncrementalRotation() {
        val solution = ProceduralArraySolver.solve(
            origin = origin,
            baseRotation = Quat.IDENTITY,
            baseScale = defaultScale,
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.LINEAR,
                count = 4,
                linearStep = Vec3(2f, 0.5f, 0.25f),
                linearRotationStepDeg = Vec3(0f, 0f, 30f),
            ),
        )

        assertEquals(4, solution.primCount)
        assertNull(solution.guideCenter)
        assertVec3Near(Vec3(128f, 128f, 25f), solution.instances[0].position)
        assertVec3Near(Vec3(130f, 128.5f, 25.25f), solution.instances[1].position)
        assertVec3Near(Vec3(134f, 129.5f, 25.75f), solution.instances[3].position)

        // Index 3 rotated 90 degrees around Z: +X rotates to +Y.
        val rotatedX = solution.instances[3].rotation.rotate(Vec3(1f, 0f, 0f))
        assertVec3Near(Vec3(0f, 1f, 0f), rotatedX, eps = 1e-3f)
    }

    @Test
    fun gridMode_generatesColumnsByRowsInDeterministicOrder() {
        val solution = ProceduralArraySolver.solve(
            origin = origin,
            baseRotation = Quat.IDENTITY,
            baseScale = defaultScale,
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.GRID,
                gridColumns = 3,
                gridRows = 2,
                gridSpacingX = 2f,
                gridSpacingY = 3f,
            ),
        )

        assertEquals(6, solution.primCount)
        assertVec3Near(Vec3(128f, 128f, 25f), solution.instances[0].position)
        assertVec3Near(Vec3(132f, 128f, 25f), solution.instances[2].position)
        assertVec3Near(Vec3(128f, 131f, 25f), solution.instances[3].position)
        assertVec3Near(Vec3(132f, 131f, 25f), solution.instances[5].position)
    }

    @Test
    fun radialFullRing360_spacesEvenlyWithoutOverlappingEndpoints() {
        val solution = ProceduralArraySolver.solve(
            origin = origin,
            baseRotation = Quat.IDENTITY,
            baseScale = defaultScale,
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.RADIAL,
                count = 12,
                radius = 6f,
                arcAngleDeg = 360f,
                faceCenter = true,
            ),
        )

        assertEquals(12, solution.primCount)
        assertNotNull(solution.guideCenter)
        assertVec3Near(origin, solution.guideCenter!!)
        // Index 0 at +X (0 deg), index 3 at +Y (90 deg), index 6 at -X (180 deg), index 9 at -Y (270 deg).
        assertVec3Near(Vec3(134f, 128f, 25f), solution.instances[0].position)
        assertVec3Near(Vec3(128f, 134f, 25f), solution.instances[3].position)
        assertVec3Near(Vec3(122f, 128f, 25f), solution.instances[6].position)
        assertVec3Near(Vec3(128f, 122f, 25f), solution.instances[9].position)

        // First and last prims must NOT overlap (last is at 330 deg).
        val distFirstToLast = (solution.instances.first().position - solution.instances.last().position).length()
        assertTrue("Expected distinct endpoints on 360 deg ring, got $distFirstToLast", distFirstToLast > 3f)

        // Diameter of 6m radius ring with 12 even prims is 12m.
        assertEquals(12f, solution.maxSpanMeters, 1e-3f)
    }

    @Test
    fun radialPartialArc_spansExactEndpoints() {
        val solution = ProceduralArraySolver.solve(
            origin = origin,
            baseRotation = Quat.IDENTITY,
            baseScale = defaultScale,
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.RADIAL,
                count = 3,
                radius = 5f,
                arcAngleDeg = 180f,
                faceCenter = true,
            ),
        )

        assertEquals(3, solution.primCount)
        assertVec3Near(Vec3(133f, 128f, 25f), solution.instances[0].position)
        assertVec3Near(Vec3(128f, 133f, 25f), solution.instances[1].position)
        assertVec3Near(Vec3(123f, 128f, 25f), solution.instances[2].position)
    }

    @Test
    fun spiralStaircase_supportsNegativeRiseAndTreadRotation() {
        val solution = ProceduralArraySolver.solve(
            origin = Vec3(100f, 100f, 40f),
            baseRotation = Quat.IDENTITY,
            baseScale = Vec3(1.5f, 0.4f, 0.15f),
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.SPIRAL_STAIRCASE,
                count = 5,
                radius = 2f,
                spiralStepRise = -0.3f,
                spiralStepAngleDeg = 45f,
            ),
        )

        assertEquals(5, solution.primCount)
        assertVec3Near(Vec3(102f, 100f, 40f), solution.instances[0].position)
        // Index 2 is at 90 deg, z = 40 - 0.6 = 39.4.
        assertVec3Near(Vec3(100f, 102f, 39.4f), solution.instances[2].position)
        // Index 4 is at 180 deg, z = 40 - 1.2 = 38.8.
        assertVec3Near(Vec3(98f, 100f, 38.8f), solution.instances[4].position)

        // Tread 2 rotated 90 deg around Z.
        val treadDir = solution.instances[2].rotation.rotate(Vec3(1f, 0f, 0f))
        assertVec3Near(Vec3(0f, 1f, 0f), treadDir, eps = 1e-3f)
    }

    @Test
    fun archMode_oddCountAlignsKeystoneAtApexWithLevelRotation() {
        val solution = ProceduralArraySolver.solve(
            origin = origin,
            baseRotation = Quat.IDENTITY,
            baseScale = Vec3(0.6f, 0.6f, 0.4f),
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.ARCH,
                count = 9,
                radius = 4f,
                arcAngleDeg = 180f,
            ),
        )

        assertEquals(9, solution.primCount)
        // Index 0 = left springer (-4, 0, 0), index 4 = keystone (0, 0, +4), index 8 = right springer (+4, 0, 0).
        assertVec3Near(Vec3(124f, 128f, 25f), solution.instances[0].position)
        assertVec3Near(Vec3(128f, 128f, 29f), solution.instances[4].position)
        assertVec3Near(Vec3(132f, 128f, 25f), solution.instances[8].position)

        // Keystone local +Z points straight up (+Z).
        val keystoneUp = solution.instances[4].rotation.rotate(Vec3(0f, 0f, 1f))
        assertVec3Near(Vec3(0f, 0f, 1f), keystoneUp, eps = 1e-3f)

        // Right springer local +Z points radially outward (+X).
        val rightOut = solution.instances[8].rotation.rotate(Vec3(0f, 0f, 1f))
        assertVec3Near(Vec3(1f, 0f, 0f), rightOut, eps = 1e-3f)
    }

    @Test
    fun countOne_producesDeterministicSingleInstanceAcrossAllModes() {
        for (mode in ProceduralArrayMode.entries) {
            val solution = ProceduralArraySolver.solve(
                origin = origin,
                baseRotation = Quat.IDENTITY,
                baseScale = defaultScale,
                config = ProceduralArrayConfig(
                    mode = mode,
                    count = 1,
                    gridColumns = 1,
                    gridRows = 1,
                    radius = 5f,
                    arcAngleDeg = 180f,
                ),
            )
            assertEquals("Expected 1 prim for mode $mode", 1, solution.primCount)
            assertEquals(0f, solution.maxSpanMeters, 1e-5f)
        }
    }

    @Test
    fun preflight_enforcesLinksetLimitsRlvaConnectionAndParcelCapacity() {
        val oversizedSolution = ProceduralArraySolver.solve(
            origin = origin,
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.LINEAR,
                count = LinksetRules.MAX_LINKSET_PRIMS + 1,
                linearStep = Vec3(0.05f, 0f, 0f),
            ),
        )
        val linkLimitPreflight = ProceduralArraySolver.evaluatePreflight(
            solution = oversizedSolution,
            autoLink = true,
            isLiveSession = false,
            isConnected = true,
        )
        assertFalse(linkLimitPreflight.canGenerate)
        assertTrue(linkLimitPreflight.blockers.any { it is ProceduralArrayPreflightBlocker.LinksetPrimLimitExceeded })

        val wideSolution = ProceduralArraySolver.solve(
            origin = origin,
            config = ProceduralArrayConfig(
                mode = ProceduralArrayMode.RADIAL,
                count = 8,
                radius = 30f, // 60m diameter > 54m link distance
                arcAngleDeg = 360f,
            ),
        )
        val spanPreflight = ProceduralArraySolver.evaluatePreflight(
            solution = wideSolution,
            autoLink = true,
            isLiveSession = false,
            isConnected = true,
        )
        assertTrue(spanPreflight.canGenerate)
        assertTrue(spanPreflight.exceedsLinkDistance)
        assertFalse(spanPreflight.effectiveAutoLink)

        val smallSolution = ProceduralArraySolver.solve(
            origin = origin,
            config = ProceduralArrayConfig(mode = ProceduralArrayMode.RADIAL, count = 12, radius = 6f),
        )
        val parcel = ParcelInfo(
            localId = 1,
            name = "Test Parcel",
            description = "",
            areaSqm = 512,
            ownerId = null,
            maxPrims = 100,
            totalPrims = 95, // only 5 remaining
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
        )
        val liveBlocked = ProceduralArraySolver.evaluatePreflight(
            solution = smallSolution,
            autoLink = true,
            isLiveSession = true,
            isConnected = true,
            rlvaAllowsRez = false,
            sourceObjectModifiable = false,
            parcel = parcel,
            selfId = UUID.randomUUID(),
        )
        assertFalse(liveBlocked.canGenerate)
        assertTrue(liveBlocked.blockers.any { it is ProceduralArrayPreflightBlocker.RlvaRezRestricted })
        assertTrue(liveBlocked.blockers.any { it is ProceduralArrayPreflightBlocker.SourceObjectLockedOrNoModify })
        assertTrue(liveBlocked.blockers.any { it is ProceduralArrayPreflightBlocker.InsufficientParcelCapacity })
        assertEquals(5, liveBlocked.remainingParcelPrims)

        val disconnected = ProceduralArraySolver.evaluatePreflight(
            solution = smallSolution,
            autoLink = true,
            isLiveSession = true,
            isConnected = false,
        )
        assertFalse(disconnected.canGenerate)
        assertTrue(disconnected.blockers.any { it is ProceduralArrayPreflightBlocker.NotConnected })
    }

    @Test
    fun preflight_usesSimWidePoolAndBonusPrimCapacity() {
        val solution = ProceduralArraySolver.solve(
            origin = origin,
            config = ProceduralArrayConfig(mode = ProceduralArrayMode.LINEAR, count = 12, linearStep = Vec3(1f, 0f, 0f)),
        )
        val pooledParcel = ParcelInfo(
            localId = 2,
            name = "Pooled Parcel",
            description = "",
            areaSqm = 512,
            ownerId = null,
            maxPrims = 100,
            totalPrims = 120, // exceeds base maxPrims
            musicUrl = "",
            mediaUrl = "",
            parcelFlags = ParcelFlags.CREATE_OBJECTS,
            simWideMaxPrims = 400,
            simWideTotalPrims = 350, // 50 remaining in sim-wide pool
        )
        val pooledPreflight = ProceduralArraySolver.evaluatePreflight(
            solution = solution,
            autoLink = true,
            isLiveSession = true,
            isConnected = true,
            parcel = pooledParcel,
            selfId = UUID.randomUUID(),
        )
        assertTrue(pooledPreflight.canGenerate)
        assertEquals(50, pooledPreflight.remainingParcelPrims)

        val bonusParcel = pooledParcel.copy(
            simWideMaxPrims = null,
            simWideTotalPrims = null,
            parcelPrimBonus = 2.0f, // 200 effective max - 120 = 80 remaining
        )
        val bonusPreflight = ProceduralArraySolver.evaluatePreflight(
            solution = solution,
            autoLink = true,
            isLiveSession = true,
            isConnected = true,
            parcel = bonusParcel,
            selfId = UUID.randomUUID(),
        )
        assertTrue(bonusPreflight.canGenerate)
        assertEquals(80, bonusPreflight.remainingParcelPrims)
    }

    private fun assertVec3Near(expected: Vec3, actual: Vec3, eps: Float = 1e-2f) {
        assertTrue(
            "Expected $expected but got $actual (eps=$eps)",
            abs(expected.x - actual.x) <= eps &&
                abs(expected.y - actual.y) <= eps &&
                abs(expected.z - actual.z) <= eps,
        )
    }
}
