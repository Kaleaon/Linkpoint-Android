package app.linkpoint.core.scene

import app.linkpoint.core.model.PrimPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OfflineLandImpactEstimatorTest {

    @Test
    fun basicBoxEstimateIsDeterministicAndAdvisory() {
        val box = SimObject(
            localId = 1L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 1),
        )
        val first = OfflineLandImpactEstimator.estimatePrim(box)
        val second = OfflineLandImpactEstimator.estimatePrim(box)

        assertEquals(first, second)
        assertTrue(first.isAdvisory)
        assertEquals(1, first.primCount)
        assertEquals(0.5, first.downloadWeight, 1e-4)
        assertEquals(0.1, first.physicsWeight, 1e-4)
        assertEquals(0.5, first.serverWeight, 1e-4)
        assertEquals(1, first.landImpact)
    }

    @Test
    fun hollowedAndTwistedPrimsIncreasePhysicsAndDownloadWeights() {
        val plainBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x10, profileCurve = 1),
            scale = Vec3(1f, 1f, 1f),
        )
        val hollowedBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x10, profileCurve = 1, profileHollow = 0.6f),
            scale = Vec3(1f, 1f, 1f),
        )
        val twistedBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x10, profileCurve = 1, twist = 0.75f),
            scale = Vec3(1f, 1f, 1f),
        )

        assertTrue(hollowedBox.physicsWeight > plainBox.physicsWeight)
        assertTrue(hollowedBox.downloadWeight > plainBox.downloadWeight)
        assertTrue(twistedBox.physicsWeight > plainBox.physicsWeight)
        assertTrue(twistedBox.downloadWeight > plainBox.downloadWeight)
        assertTrue(hollowedBox.landImpact >= plainBox.landImpact)
        assertTrue(twistedBox.landImpact >= plainBox.landImpact)
    }

    @Test
    fun twistedTorusExceedsRawPrimCountAndDropsWhenSimplified() {
        val plainBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x10, profileCurve = 1),
            scale = Vec3(1f, 1f, 1f),
        )
        val plainTorus = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x20, profileCurve = 0),
            scale = Vec3(1f, 1f, 1f),
        )
        val twistedHollowTorus = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0,
                profileHollow = 0.5f,
                twist = 0.8f,
            ),
            scale = Vec3(1f, 1f, 1f),
        )

        assertTrue(plainTorus.physicsWeight > plainBox.physicsWeight)
        assertTrue(plainTorus.downloadWeight > plainBox.downloadWeight)
        assertTrue(twistedHollowTorus.physicsWeight > plainTorus.physicsWeight)
        assertFalse(twistedHollowTorus.usesMeshAccounting)
        assertEquals(1, twistedHollowTorus.landImpact)
        assertTrue(plainTorus.physicsWeight < twistedHollowTorus.physicsWeight)

        val meshAccountedTorus = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0,
                profileHollow = 0.5f,
                twist = 0.8f,
            ),
            scale = Vec3(1f, 1f, 1f),
            hasPbrMaterial = true,
        )
        assertTrue(meshAccountedTorus.usesMeshAccounting)
        assertTrue(meshAccountedTorus.landImpact > 1)
    }

    @Test
    fun largerScaleIncreasesDownloadWeight() {
        val smallBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(0.5f, 0.5f, 0.5f),
            hasPbrMaterial = true,
        )
        val largeBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(12f, 12f, 12f),
            hasPbrMaterial = true,
        )

        assertTrue(largeBox.downloadWeight > smallBox.downloadWeight)
        assertTrue(largeBox.landImpact > smallBox.landImpact)
    }

    @Test
    fun physicalFlagRaisesPhysicsAndServerWeightWhilePhantomAndFlexibleZeroPhysics() {
        val staticBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(0.5f, 0.5f, 0.5f),
            usePhysics = false,
        )
        val physicalBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(0.5f, 0.5f, 0.5f),
            usePhysics = true,
        )
        val phantomTorus = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x20, profileCurve = 0, twist = 0.8f),
            scale = Vec3(1f, 1f, 1f),
            isPhantom = true,
        )
        val flexibleBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(1f, 1f, 1f),
            isFlexible = true,
        )

        assertTrue(physicalBox.physicsWeight > staticBox.physicsWeight)
        assertEquals(1.0, physicalBox.serverWeight, 1e-4)
        assertEquals(0.5, staticBox.serverWeight, 1e-4)
        assertEquals(0.0, phantomTorus.physicsWeight, 1e-6)
        assertEquals(0.0, flexibleBox.physicsWeight, 1e-6)
        assertTrue(flexibleBox.downloadWeight > staticBox.downloadWeight)
    }

    @Test
    fun linksetAndStudioPlanAggregationSumsComponentWeights() {
        assertEquals(AdvisoryLandImpactEstimate.EMPTY, OfflineLandImpactEstimator.estimateLinkset(emptyList()))
        assertEquals(0, AdvisoryLandImpactEstimate.EMPTY.landImpact)

        val prim1 = SimObject(
            localId = 1001L,
            scale = Vec3(1f, 1f, 1f),
            params = PrimParams(pathCurve = 0x10, profileCurve = 1),
        )
        val prim2 = SimObject(
            localId = 1002L,
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(pathCurve = 0x20, profileCurve = 0, twist = 0.5f, profileHollow = 0.4f),
            updateFlags = 0x00000001L, // FLAGS_USE_PHYSICS
        )
        val e1 = OfflineLandImpactEstimator.estimatePrim(prim1)
        val e2 = OfflineLandImpactEstimator.estimatePrim(prim2)
        val linkset = OfflineLandImpactEstimator.estimateLinkset(listOf(prim1, prim2))

        assertEquals(2, linkset.primCount)
        assertEquals(e1.downloadWeight + e2.downloadWeight, linkset.downloadWeight, 1e-6)
        assertEquals(e1.physicsWeight + e2.physicsWeight, linkset.physicsWeight, 1e-6)
        assertEquals(e1.serverWeight + e2.serverWeight, linkset.serverWeight, 1e-6)

        val plan = StudioPlan(
            name = "Mixed",
            prims = listOf(
                StudioPlanPrim(name = "Box", preset = PrimPreset.BOX, params = prim1.params, scale = prim1.scale),
                StudioPlanPrim(
                    name = "Torus",
                    preset = PrimPreset.TORUS,
                    params = prim2.params,
                    scale = prim2.scale,
                    flags = StudioPlanFlags(usePhysics = true),
                ),
            ),
        )
        val planEstimate = OfflineLandImpactEstimator.estimateStudioPlan(plan)
        assertEquals(linkset.downloadWeight, planEstimate.downloadWeight, 1e-6)
        assertEquals(linkset.physicsWeight, planEstimate.physicsWeight, 1e-6)
        assertEquals(linkset.serverWeight, planEstimate.serverWeight, 1e-6)
        assertEquals(linkset.landImpact, planEstimate.landImpact)
    }

    @Test
    fun budgetEvaluationHandlesValidInvalidAndOverBudgetCases() {
        val estimate = AdvisoryLandImpactEstimate(
            primCount = 10,
            downloadWeight = 12.0,
            physicsWeight = 125.0,
            serverWeight = 5.0,
        )

        assertNull(OfflineLandImpactEstimator.evaluateBudget(estimate, null))
        assertNull(OfflineLandImpactEstimator.evaluateBudget(estimate, 0))
        assertNull(OfflineLandImpactEstimator.evaluateBudget(estimate, -50))

        val over = OfflineLandImpactEstimator.evaluateBudget(estimate, ParcelBudgetPreset.PARCEL_512.landImpactAllowance)!!
        assertEquals(117, over.targetBudget)
        assertEquals(125, over.estimatedLandImpact)
        assertTrue(over.isOverBudget)
        assertEquals(8, over.overBudgetBy)
        assertEquals(-8, over.remainingBudget)

        val under = OfflineLandImpactEstimator.evaluateBudget(estimate, ParcelBudgetPreset.PARCEL_1024.landImpactAllowance)!!
        assertEquals(234, under.targetBudget)
        assertFalse(under.isOverBudget)
        assertEquals(0, under.overBudgetBy)
        assertEquals(109, under.remainingBudget)
    }

    @Test
    fun nonFiniteInputsAreSanitizedSafely() {
        val bad = SimObject(
            localId = 99L,
            scale = Vec3(Float.NaN, Float.POSITIVE_INFINITY, -5f),
            params = PrimParams(
                profileHollow = Float.NaN,
                twist = Float.POSITIVE_INFINITY,
                taperX = Float.NEGATIVE_INFINITY,
            ),
        )
        val estimate = OfflineLandImpactEstimator.estimatePrim(bad)
        assertTrue(estimate.downloadWeight.isFinite() && estimate.downloadWeight >= 0.0)
        assertTrue(estimate.physicsWeight.isFinite() && estimate.physicsWeight >= 0.0)
        assertTrue(estimate.serverWeight.isFinite() && estimate.serverWeight >= 0.0)
        assertTrue(estimate.landImpact >= 1)
    }

    @Test
    fun estimating256PrimLinksetRemainsDeterministicAndFinite() {
        val objects = List(256) { idx ->
            SimObject(
                localId = 1000L + idx,
                scale = Vec3(1f + (idx % 4) * 0.5f, 1f, 1f),
                params = PrimParams(
                    pathCurve = if (idx % 3 == 0) 0x20 else 0x10,
                    profileCurve = idx % 6,
                    profileHollow = if (idx % 2 == 0) 0.35f else 0f,
                    twist = ((idx % 5) - 2) * 0.25f,
                ),
            )
        }
        val first = OfflineLandImpactEstimator.estimateLinkset(objects)
        val second = OfflineLandImpactEstimator.estimateLinkset(objects)

        assertEquals(first, second)
        assertEquals(256, first.primCount)
        assertTrue(first.downloadWeight.isFinite() && first.downloadWeight > 0.0)
        assertTrue(first.physicsWeight.isFinite() && first.physicsWeight > 0.0)
        assertEquals(128.0, first.serverWeight, 1e-4)
        assertEquals(256, first.landImpact)
        assertFalse(first.usesMeshAccounting)
    }

    @Test
    fun physicsShapeTypesAdjustPhysicsWeightAndMeshAccounting() {
        val complexParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.6f,
            twist = 0.85f,
            pathBegin = 0.1f,
            pathEnd = 0.8f,
        )
        val primShape = SimObject(
            localId = 10L,
            scale = Vec3(2f, 2f, 2f),
            params = complexParams,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_PRIM),
        )
        val convexHullShape = primShape.copy(
            localId = 11L,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )
        val noneShape = primShape.copy(
            localId = 12L,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE),
        )
        val unknownShape = primShape.copy(
            localId = 13L,
            physicsData = ObjectPhysicsData(physicsShapeType = 99),
        )

        val primEstimate = OfflineLandImpactEstimator.estimatePrim(primShape)
        val convexEstimate = OfflineLandImpactEstimator.estimatePrim(convexHullShape)
        val noneEstimate = OfflineLandImpactEstimator.estimatePrim(noneShape)
        val unknownEstimate = OfflineLandImpactEstimator.estimatePrim(unknownShape)

        assertEquals(0.0, noneEstimate.physicsWeight, 1e-6)
        assertTrue(noneEstimate.usesMeshAccounting)

        assertTrue(convexEstimate.physicsWeight > 0.0)
        assertTrue(convexEstimate.physicsWeight < primEstimate.physicsWeight)
        assertTrue(convexEstimate.usesMeshAccounting)

        // Convex hull ignores hollow, cut, and twist triangle penalties.
        val plainConvexBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(pathCurve = 0x10, profileCurve = 1),
            scale = Vec3(1f, 1f, 1f),
            physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
        )
        val hollowedTwistedCutConvexBox = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(
                pathCurve = 0x10,
                profileCurve = 1,
                profileHollow = 0.7f,
                twist = 0.9f,
                pathBegin = 0.2f,
                pathEnd = 0.8f,
            ),
            scale = Vec3(4f, 4f, 4f),
            physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL,
        )
        assertEquals(plainConvexBox.physicsWeight, hollowedTwistedCutConvexBox.physicsWeight, 1e-6)

        // Unknown physics shape types fall back to PHYSICS_SHAPE_PRIM.
        assertEquals(primEstimate, unknownEstimate)
        assertFalse(primEstimate.usesMeshAccounting)
    }

    @Test
    fun scriptCountsRaiseServerWeightAndClampNegatives() {
        val box = SimObject(
            localId = 20L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val unscripted = OfflineLandImpactEstimator.estimatePrim(box, scriptCount = 0)
        val negativeScripts = OfflineLandImpactEstimator.estimatePrim(box, scriptCount = -4)
        val oneScript = OfflineLandImpactEstimator.estimatePrim(box, scriptCount = 1)
        val threeScripts = OfflineLandImpactEstimator.estimatePrim(box, scriptCount = 3)
        val physicalWithTwoScripts = OfflineLandImpactEstimator.estimatePrim(
            box.copy(updateFlags = 0x00000001L),
            scriptCount = 2,
        )

        assertEquals(0.5, unscripted.serverWeight, 1e-6)
        assertEquals(unscripted.serverWeight, negativeScripts.serverWeight, 1e-6)
        assertEquals(1.0, oneScript.serverWeight, 1e-6)
        assertEquals(2.0, threeScripts.serverWeight, 1e-6)
        assertEquals(2.0, physicalWithTwoScripts.serverWeight, 1e-6)

        val secondBox = box.copy(
            localId = 21L,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )
        val linkset = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(box, secondBox),
            scriptCountsByLocalId = mapOf(20L to 4, 21L to 2),
        )
        assertEquals(4.0, linkset.serverWeight, 1e-6)
        assertTrue(linkset.usesMeshAccounting)
        assertEquals(4, linkset.landImpact)
    }

    @Test
    fun legacyVsMeshAccountingOptsEntireLinksetInOnAnyMeshFeature() {
        val legacyTorus = SimObject(
            localId = 30L,
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0,
                profileHollow = 0.6f,
                twist = 0.9f,
            ),
            materialIds = listOf(UUID(0L, 0L)),
        )
        val legacyBox = SimObject(
            localId = 31L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val pureLegacy = OfflineLandImpactEstimator.estimateLinkset(listOf(legacyTorus, legacyBox))
        assertFalse(pureLegacy.usesMeshAccounting)
        assertEquals(2.0, pureLegacy.effectiveWeight, 1e-6)
        assertEquals(2, pureLegacy.landImpact)
        assertTrue(pureLegacy.physicsWeight > 2.0)

        // Any single prim with CONVEX_HULL, NONE, sculpt, mesh, or non-zero PBR material opts in the whole linkset.
        val withConvexChild = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL)),
            ),
        )
        assertTrue(withConvexChild.usesMeshAccounting)
        assertTrue(withConvexChild.landImpact > 2)

        val withNoneChild = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE)),
            ),
        )
        assertTrue(withNoneChild.usesMeshAccounting)
        assertTrue(withNoneChild.landImpact > 2)

        val withSculptChild = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 1)),
            ),
        )
        assertTrue(withSculptChild.usesMeshAccounting)
        assertTrue(withSculptChild.landImpact > 2)

        val withMeshChild = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 5)),
            ),
        )
        assertTrue(withMeshChild.usesMeshAccounting)
        assertTrue(withMeshChild.landImpact > 2)

        val withPbrChild = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(materialIds = listOf(UUID(0L, 0L), UUID.randomUUID())),
            ),
        )
        assertTrue(withPbrChild.usesMeshAccounting)
        assertTrue(withPbrChild.landImpact > 2)
    }
}
