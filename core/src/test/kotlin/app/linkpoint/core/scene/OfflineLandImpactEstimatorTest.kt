package app.linkpoint.core.scene

import app.linkpoint.core.llsd.LlsdBinary
import app.linkpoint.core.model.PrimPreset
import app.linkpoint.core.model.TaskInventoryItem
import app.linkpoint.core.sim.LocalScenePrim
import app.linkpoint.core.sim.PfsAssetKind
import app.linkpoint.core.sim.PfsBundledAsset
import app.linkpoint.core.sim.PfsManifest
import app.linkpoint.core.sim.PrimforgeProject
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
        assertEquals(1.0, linkset.serverWeight, 1e-6)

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

        // Standalone prims cannot use PHYSICS_SHAPE_NONE; they fall back to convex hull physics weight.
        assertEquals(convexEstimate.physicsWeight, noneEstimate.physicsWeight, 1e-6)
        assertTrue(noneEstimate.physicsWeight > 0.0)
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
        assertEquals(1.25, threeScripts.serverWeight, 1e-6)
        assertEquals(1.0, physicalWithTwoScripts.serverWeight, 1e-6)

        val secondBox = box.copy(
            localId = 21L,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )
        val linkset = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(box, secondBox),
            scriptCountsByLocalId = mapOf(20L to 4, 21L to 2),
        )
        assertEquals(2.5, linkset.serverWeight, 1e-6)
        assertTrue(linkset.usesMeshAccounting)
        assertEquals(3, linkset.landImpact)

        // Negative script count on one prim must clamp to zero before summing across the linkset.
        val clampedLinkset = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(box, secondBox),
            scriptCountsByLocalId = mapOf(20L to -5, 21L to 4),
        )
        assertEquals(2.0, clampedLinkset.serverWeight, 1e-6)

        // Multi-prim physical linksets use 0.5 * primCount + 0.25 * totalScripts with a 1.0 active floor.
        val fourPhysicalPrims = List(4) { idx ->
            box.copy(localId = 30L + idx, updateFlags = 0x00000001L)
        }
        val physicalUnscripted = OfflineLandImpactEstimator.estimateLinkset(fourPhysicalPrims)
        assertEquals(2.0, physicalUnscripted.serverWeight, 1e-6)

        val physicalScripted = OfflineLandImpactEstimator.estimateLinkset(
            objects = fourPhysicalPrims,
            scriptCountsByLocalId = mapOf(30L to 2, 32L to 2),
        )
        assertEquals(3.0, physicalScripted.serverWeight, 1e-6)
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

        // Legacy sculpted prims (SculptKind.SCULPT, types 1-4) stay in legacy prim accounting on their own,
        // while still retaining their sculpt geometry download/physics weights.
        val sculptChild = legacyBox.copy(sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 1))
        val withSculptChild = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                sculptChild,
            ),
        )
        assertFalse(withSculptChild.usesMeshAccounting)
        assertEquals(2, withSculptChild.landImpact)
        assertTrue(withSculptChild.downloadWeight > pureLegacy.downloadWeight)
        assertTrue(withSculptChild.physicsWeight > pureLegacy.physicsWeight)

        // Linking a sculpted prim with a convex-hull (or mesh/material) prim opts the whole linkset into
        // mesh accounting and preserves the sculpt's geometry weight.
        val sculptWithConvexRoot = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus.copy(physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL)),
                sculptChild,
            ),
        )
        val plainWithConvexRoot = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus.copy(physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL)),
                legacyBox,
            ),
        )
        assertTrue(sculptWithConvexRoot.usesMeshAccounting)
        assertTrue(sculptWithConvexRoot.downloadWeight > plainWithConvexRoot.downloadWeight)
        assertTrue(sculptWithConvexRoot.physicsWeight > plainWithConvexRoot.physicsWeight)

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

        val withPbrOverrideChild = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(legacyTorus, legacyBox),
            hasPbrOverride = { it.localId == legacyBox.localId },
        )
        assertTrue(withPbrOverrideChild.usesMeshAccounting)
        assertTrue(withPbrOverrideChild.landImpact > 2)

        val singleOverridePrim = OfflineLandImpactEstimator.estimatePrim(
            prim = legacyTorus,
            hasPbrOverride = true,
        )
        assertTrue(singleOverridePrim.usesMeshAccounting)
        assertTrue(singleOverridePrim.landImpact > 1)

        // Legacy Blinn-Phong materials on TextureEntry (default or explicit face) opt the linkset into mesh
        // accounting, while sentinel FaceAppearance.NULL_ID does not.
        val nullFace = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            materialId = FaceAppearance.NULL_ID,
        )
        val legacyMaterialFace = nullFace.copy(materialId = UUID.randomUUID())

        val withNullLegacyMaterial = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(textures = TextureEntry(default = nullFace, faces = mapOf(0 to nullFace))),
            ),
        )
        assertFalse(withNullLegacyMaterial.usesMeshAccounting)
        assertEquals(2, withNullLegacyMaterial.landImpact)

        val withDefaultLegacyMaterial = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(textures = TextureEntry(default = legacyMaterialFace, faces = emptyMap())),
            ),
        )
        assertTrue(withDefaultLegacyMaterial.usesMeshAccounting)
        assertTrue(withDefaultLegacyMaterial.landImpact > 2)

        val withExplicitFaceLegacyMaterial = OfflineLandImpactEstimator.estimateLinkset(
            listOf(
                legacyTorus,
                legacyBox.copy(textures = TextureEntry(default = nullFace, faces = mapOf(1 to legacyMaterialFace))),
            ),
        )
        assertTrue(withExplicitFaceLegacyMaterial.usesMeshAccounting)
        assertTrue(withExplicitFaceLegacyMaterial.landImpact > 2)

        val withLegacyMaterialOverrideCallback = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(legacyTorus, legacyBox),
            hasLegacyMaterialOverride = { it.localId == legacyBox.localId },
        )
        assertTrue(withLegacyMaterialOverrideCallback.usesMeshAccounting)
        assertTrue(withLegacyMaterialOverrideCallback.landImpact > 2)
    }

    @Test
    fun estimateSceneIsolatesLinksetsByRootAndSumsPerLinksetLandImpact() {
        assertEquals(AdvisoryLandImpactEstimate.EMPTY, OfflineLandImpactEstimator.estimateScene(emptyList()))

        val legacyTorusRoot = SimObject(
            localId = 100L,
            parentId = 0L,
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0,
                profileHollow = 0.6f,
                twist = 0.9f,
            ),
        )
        val legacyChild = SimObject(
            localId = 101L,
            parentId = 100L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val pbrRoot = SimObject(
            localId = 200L,
            parentId = 0L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )

        val legacyLinkset = OfflineLandImpactEstimator.estimateLinkset(listOf(legacyTorusRoot, legacyChild))
        val pbrLinkset = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(pbrRoot),
            hasPbrOverride = { it.localId == pbrRoot.localId },
        )
        assertFalse(legacyLinkset.usesMeshAccounting)
        assertEquals(2, legacyLinkset.landImpact)
        assertTrue(pbrLinkset.usesMeshAccounting)
        assertEquals(1, pbrLinkset.landImpact)

        // Separate linksets: PBR override on pbrRoot must not opt legacyTorusRoot's linkset into mesh accounting.
        val sceneEstimate = OfflineLandImpactEstimator.estimateScene(
            objects = listOf(legacyTorusRoot, legacyChild, pbrRoot),
            hasPbrOverride = { it.localId == pbrRoot.localId },
        )
        assertEquals(3, sceneEstimate.primCount)
        assertTrue(sceneEstimate.usesMeshAccounting)
        assertEquals(legacyLinkset.landImpact + pbrLinkset.landImpact, sceneEstimate.landImpact)
        assertEquals(3, sceneEstimate.landImpact)
        assertEquals(legacyLinkset.downloadWeight + pbrLinkset.downloadWeight, sceneEstimate.downloadWeight, 1e-6)
        assertEquals(legacyLinkset.physicsWeight + pbrLinkset.physicsWeight, sceneEstimate.physicsWeight, 1e-6)
        assertEquals(legacyLinkset.serverWeight + pbrLinkset.serverWeight, sceneEstimate.serverWeight, 1e-6)

        // Linking pbrRoot into legacyTorusRoot's linkset opts the combined linkset into mesh accounting.
        val linkedPbrChild = pbrRoot.copy(parentId = legacyTorusRoot.localId)
        val singleLinksetScene = OfflineLandImpactEstimator.estimateScene(
            objects = listOf(legacyTorusRoot, legacyChild, linkedPbrChild),
            hasPbrOverride = { it.localId == linkedPbrChild.localId },
        )
        val expectedSingleLinkset = OfflineLandImpactEstimator.estimateLinkset(
            objects = listOf(legacyTorusRoot, legacyChild, linkedPbrChild),
            hasPbrOverride = { it.localId == linkedPbrChild.localId },
        )
        assertEquals(expectedSingleLinkset, singleLinksetScene)
        assertTrue(singleLinksetScene.landImpact > 3)
    }

    @Test
    fun estimateSceneHandlesOrphanedAndCyclicParentChainsSafely() {
        val orphanTorus = SimObject(
            localId = 300L,
            parentId = 9999L, // Missing parent
            scale = Vec3(2f, 2f, 2f),
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0,
                profileHollow = 0.6f,
                twist = 0.9f,
            ),
        )
        val selfCyclicBox = SimObject(
            localId = 301L,
            parentId = 301L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val cycleA = SimObject(
            localId = 302L,
            parentId = 303L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )
        val cycleB = SimObject(
            localId = 303L,
            parentId = 302L,
            scale = Vec3(0.5f, 0.5f, 0.5f),
            params = PrimParams(),
        )

        val estimate = OfflineLandImpactEstimator.estimateScene(
            objects = listOf(orphanTorus, selfCyclicBox, cycleA, cycleB),
            hasPbrOverride = { it.localId == selfCyclicBox.localId },
        )
        assertEquals(4, estimate.primCount)
        assertTrue(estimate.usesMeshAccounting)
        // Orphan legacy torus (1 LI) + self-cyclic PBR box (1 LI) + cyclic 2-prim legacy group (2 LI) = 4 LI.
        assertEquals(4, estimate.landImpact)
    }

    @Test
    fun studioPlanPrimInspectsSculptPhysicsAndPbrMaterialAccounting() {
        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.6f,
            twist = 0.9f,
        )
        val legacyPrim = StudioPlanPrim(
            name = "Legacy Torus",
            preset = PrimPreset.TORUS,
            params = torusParams,
            scale = Vec3(2f, 2f, 2f),
            materialIds = listOf(UUID(0L, 0L)),
        )
        val legacyEstimate = OfflineLandImpactEstimator.estimatePrim(legacyPrim)
        assertFalse(legacyEstimate.usesMeshAccounting)
        assertEquals(1, legacyEstimate.landImpact)

        val pbrPrim = legacyPrim.copy(materialIds = listOf(UUID.randomUUID()))
        val pbrEstimate = OfflineLandImpactEstimator.estimatePrim(pbrPrim)
        assertTrue(pbrEstimate.usesMeshAccounting)
        assertTrue(pbrEstimate.landImpact > 1)

        val convexPrim = legacyPrim.copy(
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )
        val convexEstimate = OfflineLandImpactEstimator.estimatePrim(convexPrim)
        assertTrue(convexEstimate.usesMeshAccounting)
        assertTrue(convexEstimate.physicsWeight < legacyEstimate.physicsWeight)

        val sculptPrim = legacyPrim.copy(
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 1),
        )
        val sculptEstimate = OfflineLandImpactEstimator.estimatePrim(sculptPrim)
        assertFalse(sculptEstimate.usesMeshAccounting)
        assertEquals(1, sculptEstimate.landImpact)
        assertTrue(sculptEstimate.downloadWeight > legacyEstimate.downloadWeight)

        val meshPrim = legacyPrim.copy(
            sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 5),
        )
        val meshEstimate = OfflineLandImpactEstimator.estimatePrim(meshPrim)
        assertTrue(meshEstimate.usesMeshAccounting)
        assertTrue(meshEstimate.downloadWeight > legacyEstimate.downloadWeight)

        val legacyMatFace = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            materialId = UUID.randomUUID(),
        )
        val legacyMaterialPrim = legacyPrim.copy(
            textures = TextureEntry(default = legacyMatFace, faces = emptyMap()),
        )
        val legacyMaterialEstimate = OfflineLandImpactEstimator.estimatePrim(legacyMaterialPrim)
        assertTrue(legacyMaterialEstimate.usesMeshAccounting)
        assertTrue(legacyMaterialEstimate.landImpact > 1)

        val mixedPlan = StudioPlan(
            name = "Mesh Plan",
            prims = listOf(
                legacyPrim,
                StudioPlanPrim(
                    name = "PBR Accent",
                    preset = PrimPreset.BOX,
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    materialIds = listOf(UUID.randomUUID()),
                ),
            ),
        )
        val planEstimate = OfflineLandImpactEstimator.estimateStudioPlan(mixedPlan)
        assertTrue(planEstimate.usesMeshAccounting)
        assertTrue(planEstimate.landImpact > 2)
        assertEquals(
            planEstimate,
            OfflineLandImpactEstimator.estimatePrimforgeProject(mixedPlan.toPrimforgeProject()),
        )
    }

    @Test
    fun estimatePrimforgeProjectIsolatesLinksetsAndMatchesEstimateScene() {
        val emptyProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "Empty"),
            prims = emptyList(),
        )
        assertEquals(
            AdvisoryLandImpactEstimate.EMPTY,
            OfflineLandImpactEstimator.estimatePrimforgeProject(emptyProject),
        )

        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.6f,
            twist = 0.9f,
        )
        val legacyTorusRoot = LocalScenePrim(
            localId = 100L,
            name = "Legacy Torus",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            parentId = 0L,
            params = torusParams,
        )
        val legacyChild = LocalScenePrim(
            localId = 101L,
            name = "Legacy Child",
            x = 1f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 100L,
            params = PrimParams(),
        )
        val pbrRoot = LocalScenePrim(
            localId = 200L,
            name = "PBR Accent",
            x = 3f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 0L,
            params = PrimParams(),
            faceMaterialOverrides = mapOf(0 to MaterialOverride(metallicFactor = 0.8f)),
        )

        val multiLinksetProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "MultiLinkset"),
            prims = listOf(legacyTorusRoot, legacyChild, pbrRoot),
        )
        val projectEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(multiLinksetProject)

        val simObjects = listOf(
            SimObject(
                localId = 100L,
                parentId = 0L,
                scale = Vec3(2f, 2f, 2f),
                params = torusParams,
            ),
            SimObject(
                localId = 101L,
                parentId = 100L,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
            SimObject(
                localId = 200L,
                parentId = 0L,
                scale = Vec3(0.5f, 0.5f, 0.5f),
                params = PrimParams(),
            ),
        )
        val sceneEstimate = OfflineLandImpactEstimator.estimateScene(
            objects = simObjects,
            hasPbrOverride = { it.localId == 200L },
        )

        assertEquals(sceneEstimate, projectEstimate)
        assertEquals(3, projectEstimate.primCount)
        assertTrue(projectEstimate.usesMeshAccounting)
        assertEquals(3, projectEstimate.aggregatedLandImpact)
        assertEquals(3, projectEstimate.landImpact)

        // Linking the PBR-overridden prim into the legacy torus linkset opts the combined linkset in.
        val singleLinksetProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "SingleLinkset"),
            prims = listOf(legacyTorusRoot, legacyChild, pbrRoot.copy(parentId = 100L)),
        )
        val singleProjectEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(singleLinksetProject)
        val singleSceneEstimate = OfflineLandImpactEstimator.estimateScene(
            objects = listOf(simObjects[0], simObjects[1], simObjects[2].copy(parentId = 100L)),
            hasPbrOverride = { it.localId == 200L },
        )
        assertEquals(singleSceneEstimate, singleProjectEstimate)
        assertNull(singleProjectEstimate.aggregatedLandImpact)
        assertTrue(singleProjectEstimate.usesMeshAccounting)
        assertTrue(singleProjectEstimate.landImpact > 3)
    }

    @Test
    fun estimatePrimforgeProjectCountsOnlyTaskInventoryScriptsAndHonorsFaceMaterialOverrides() {
        val parentUuid = UUID(0x10L, 0x20L)
        val scriptItem = { index: Int ->
            TaskInventoryItem(
                itemId = UUID(1L, index.toLong()),
                parentId = parentUuid,
                assetId = UUID(2L, index.toLong()),
                name = "script_$index.lsl",
                description = "",
                assetType = 10,
                invType = 10,
            )
        }
        val notecardItem = TaskInventoryItem(
            itemId = UUID(3L, 1L),
            parentId = parentUuid,
            assetId = UUID(4L, 1L),
            name = "readme",
            description = "",
            assetType = 7,
            invType = 7,
        )
        val textureItem = TaskInventoryItem(
            itemId = UUID(3L, 2L),
            parentId = parentUuid,
            assetId = UUID(4L, 2L),
            name = "albedo",
            description = "",
            assetType = 0,
            invType = 0,
        )

        val nonScriptPrim = LocalScenePrim(
            localId = 1L,
            name = "Unscripted",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            taskInventory = listOf(notecardItem, textureItem),
        )
        val nonScriptEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "NonScript"),
                prims = listOf(nonScriptPrim),
            ),
        )
        assertFalse(nonScriptEstimate.usesMeshAccounting)
        assertEquals(0.5, nonScriptEstimate.serverWeight, 1e-6)
        assertEquals(1, nonScriptEstimate.landImpact)

        // 3 scripts raise serverWeight to 1.25 (0.5 + 3 * 0.25), while non-script items do not contribute.
        val scriptedOverridePrim = nonScriptPrim.copy(
            taskInventory = listOf(scriptItem(1), notecardItem, scriptItem(2), textureItem, scriptItem(3)),
            faceMaterialOverrides = mapOf(0 to MaterialOverride(roughnessFactor = 0.4f)),
        )
        val scriptedProjectEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "ScriptedPbr"),
                prims = listOf(scriptedOverridePrim),
            ),
        )
        val expectedSceneEstimate = OfflineLandImpactEstimator.estimateScene(
            objects = listOf(
                SimObject(
                    localId = 1L,
                    scale = Vec3(0.5f, 0.5f, 0.5f),
                    params = PrimParams(),
                ),
            ),
            scriptCountsByLocalId = mapOf(1L to 3),
            hasPbrOverride = { true },
        )
        assertEquals(expectedSceneEstimate, scriptedProjectEstimate)
        assertTrue(scriptedProjectEstimate.usesMeshAccounting)
        assertEquals(1.25, scriptedProjectEstimate.serverWeight, 1e-6)
        assertEquals(1, scriptedProjectEstimate.landImpact)

        // Primforge faceLegacyMaterials and TextureEntry.materialId opt the linkset into mesh accounting,
        // while SculptKind.SCULPT alone stays in legacy accounting.
        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.6f,
            twist = 0.9f,
        )
        val complexLegacyTorus = nonScriptPrim.copy(
            localId = 10L,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            params = torusParams,
            taskInventory = emptyList(),
        )
        val sculptPrimforge = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "SculptOnly"),
                prims = listOf(
                    complexLegacyTorus.copy(sculpt = SculptInfo(assetId = UUID.randomUUID(), type = 1)),
                ),
            ),
        )
        assertFalse(sculptPrimforge.usesMeshAccounting)
        assertEquals(1, sculptPrimforge.landImpact)

        val faceLegacyMatPrimforge = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "FaceLegacyMat"),
                prims = listOf(
                    complexLegacyTorus.copy(
                        faceLegacyMaterials = mapOf(
                            0 to LegacyMaterial(
                                diffuseAlphaMode = LegacyAlphaMode.EMISSIVE,
                                specExp = 128,
                                envIntensity = 40,
                            ),
                        ),
                    ),
                ),
            ),
        )
        assertTrue(faceLegacyMatPrimforge.usesMeshAccounting)
        assertTrue(faceLegacyMatPrimforge.landImpact > 1)

        val texEntryLegacyMatPrimforge = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "TexEntryLegacyMat"),
                prims = listOf(
                    complexLegacyTorus.copy(
                        textures = TextureEntry(
                            default = FaceAppearance(
                                textureId = FaceAppearance.NULL_ID,
                                color = floatArrayOf(1f, 1f, 1f, 1f),
                                repeatU = 1f,
                                repeatV = 1f,
                                glow = 0f,
                                materialId = UUID.randomUUID(),
                            ),
                            faces = emptyMap(),
                        ),
                    ),
                ),
            ),
        )
        assertTrue(texEntryLegacyMatPrimforge.usesMeshAccounting)
        assertTrue(texEntryLegacyMatPrimforge.landImpact > 1)
    }

    @Test
    fun estimatePrimforgeProjectHandlesOrphanedCyclicAndDuplicateLocalIdsSafely() {
        val torusParams = PrimParams(
            pathCurve = 0x20,
            profileCurve = 0,
            profileHollow = 0.6f,
            twist = 0.9f,
        )
        val orphanTorus = LocalScenePrim(
            localId = 300L,
            name = "Orphan Torus",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 2f,
            sy = 2f,
            sz = 2f,
            parentId = 9999L,
            params = torusParams,
        )
        val selfCyclicPbrBox = LocalScenePrim(
            localId = 301L,
            name = "Self Cyclic",
            x = 2f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 301L,
            faceMaterialOverrides = mapOf(0 to MaterialOverride(metallicFactor = 1f)),
        )
        val cycleA = LocalScenePrim(
            localId = 302L,
            name = "Cycle A",
            x = 4f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 303L,
        )
        val cycleB = LocalScenePrim(
            localId = 303L,
            name = "Cycle B",
            x = 5f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 302L,
        )

        val cyclicEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "Cyclic"),
                prims = listOf(orphanTorus, selfCyclicPbrBox, cycleA, cycleB),
            ),
        )
        assertEquals(4, cyclicEstimate.primCount)
        assertTrue(cyclicEstimate.usesMeshAccounting)
        assertEquals(4, cyclicEstimate.landImpact)

        // Malformed project with duplicate localId entries must not drop prims from primCount.
        val dupRootA = LocalScenePrim(
            localId = 500L,
            name = "Dup A",
            x = 0f,
            y = 0f,
            z = 0f,
            sx = 0.5f,
            sy = 0.5f,
            sz = 0.5f,
            parentId = 0L,
        )
        val dupRootB = dupRootA.copy(name = "Dup B")
        val dupChild = dupRootA.copy(localId = 501L, name = "Child", parentId = 500L)
        val duplicateIdEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(
            PrimforgeProject(
                manifest = PfsManifest(projectName = "DuplicateIds"),
                prims = listOf(dupRootA, dupRootB, dupChild),
            ),
        )
        assertEquals(3, duplicateIdEstimate.primCount)
        assertEquals(3, duplicateIdEstimate.landImpact)
    }

    @Test
    fun estimatePrimDefaultsIsMeshToFalseForSculptedPrims() {
        val sculptEstimate = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(
                pathCurve = 0x20,
                profileCurve = 0,
                profileHollow = 0.6f,
                twist = 0.8f,
            ),
            scale = Vec3(2f, 2f, 2f),
            isSculptOrMesh = true,
        )
        assertFalse(sculptEstimate.usesMeshAccounting)
        assertFalse(sculptEstimate.hasUncertainMeshEstimate)
        assertEquals(1, sculptEstimate.landImpact)

        val explicitMeshEstimate = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(2f, 2f, 2f),
            isSculptOrMesh = true,
            isMesh = true,
        )
        assertTrue(explicitMeshEstimate.usesMeshAccounting)
        assertTrue(explicitMeshEstimate.hasUncertainMeshEstimate)
    }

    @Test
    fun linksetRootPhysicsShapeNoneFallsBackToConvexHullWhileChildStaysZero() {
        val boxParams = PrimParams(pathCurve = 0x10, profileCurve = 1)
        val rootNone = SimObject(
            localId = 100L,
            parentId = 0L,
            scale = Vec3(1f, 1f, 1f),
            params = boxParams,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE),
        )
        val rootConvex = rootNone.copy(
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_CONVEX_HULL),
        )
        val childNone = SimObject(
            localId = 101L,
            parentId = 100L,
            scale = Vec3(1f, 1f, 1f),
            params = boxParams,
            physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE),
        )
        val rootConvexEstimate = OfflineLandImpactEstimator.estimatePrim(rootConvex)
        val linksetWithNoneRootAndChild = OfflineLandImpactEstimator.estimateLinkset(listOf(rootNone, childNone))
        assertTrue(linksetWithNoneRootAndChild.physicsWeight > 0.0)
        // Root NONE falls back to convex hull weight; child NONE contributes 0.0.
        assertEquals(rootConvexEstimate.physicsWeight, linksetWithNoneRootAndChild.physicsWeight, 1e-6)

        val pfsProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "RootNoneLinkset"),
            prims = listOf(
                LocalScenePrim(
                    localId = 100L,
                    name = "Root",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 0L,
                    params = boxParams,
                    physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE),
                ),
                LocalScenePrim(
                    localId = 101L,
                    name = "Child",
                    x = 1f,
                    y = 0f,
                    z = 0f,
                    sx = 1f,
                    sy = 1f,
                    sz = 1f,
                    parentId = 100L,
                    params = boxParams,
                    physicsData = ObjectPhysicsData(physicsShapeType = ObjectPhysicsData.PHYSICS_SHAPE_NONE),
                ),
            ),
        )
        val pfsEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(pfsProject)
        assertEquals(rootConvexEstimate.physicsWeight, pfsEstimate.physicsWeight, 1e-6)
    }

    @Test
    fun meshEstimationScalesWithLlMeshHeaderLodAndPhysicsBlocks() {
        fun buildLlMeshHeaderBytes(
            highSize: Int,
            medSize: Int,
            lowSize: Int,
            lowestSize: Int,
            physicsConvexSize: Int? = null,
            physicsMeshSize: Int? = null,
        ): ByteArray {
            val map = LinkedHashMap<String, Any>()
            var offset = 0
            map["high_lod"] = mapOf("offset" to offset, "size" to highSize)
            offset += highSize
            map["medium_lod"] = mapOf("offset" to offset, "size" to medSize)
            offset += medSize
            map["low_lod"] = mapOf("offset" to offset, "size" to lowSize)
            offset += lowSize
            map["lowest_lod"] = mapOf("offset" to offset, "size" to lowestSize)
            offset += lowestSize
            if (physicsConvexSize != null) {
                map["physics_convex"] = mapOf("offset" to offset, "size" to physicsConvexSize)
                offset += physicsConvexSize
            }
            if (physicsMeshSize != null) {
                map["physics_mesh"] = mapOf("offset" to offset, "size" to physicsMeshSize)
            }
            return LlsdBinary.encode(map)
        }

        val simpleMeshId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa1")
        val complexMeshId = UUID.fromString("aaaaaaaa-aaaa-4aaa-8aaa-aaaaaaaaaaa2")
        val simpleBytes = buildLlMeshHeaderBytes(
            highSize = 320,
            medSize = 240,
            lowSize = 180,
            lowestSize = 120,
            physicsConvexSize = 200,
        )
        val complexBytes = buildLlMeshHeaderBytes(
            highSize = 60_000,
            medSize = 30_000,
            lowSize = 12_000,
            lowestSize = 5_000,
            physicsMeshSize = 24_000,
        )

        val simpleProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "SimpleMesh"),
            prims = listOf(
                LocalScenePrim(
                    localId = 1L,
                    name = "SimpleMesh",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 2f,
                    sy = 2f,
                    sz = 2f,
                    sculpt = SculptInfo(assetId = simpleMeshId, type = 5),
                ),
            ),
            assets = mapOf(
                simpleMeshId to PfsBundledAsset(
                    id = simpleMeshId,
                    extension = "llmesh",
                    bytes = simpleBytes,
                    kind = PfsAssetKind.MESH,
                ),
            ),
        )
        val complexProject = PrimforgeProject(
            manifest = PfsManifest(projectName = "ComplexMesh"),
            prims = listOf(
                LocalScenePrim(
                    localId = 2L,
                    name = "ComplexMesh",
                    x = 0f,
                    y = 0f,
                    z = 0f,
                    sx = 2f,
                    sy = 2f,
                    sz = 2f,
                    sculpt = SculptInfo(assetId = complexMeshId, type = 5),
                ),
            ),
            assets = mapOf(
                complexMeshId to PfsBundledAsset(
                    id = complexMeshId,
                    extension = "llmesh",
                    bytes = complexBytes,
                    kind = PfsAssetKind.MESH,
                ),
            ),
        )

        val simpleEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(simpleProject)
        val complexEstimate = OfflineLandImpactEstimator.estimatePrimforgeProject(complexProject)

        assertTrue(simpleEstimate.usesMeshAccounting)
        assertFalse(simpleEstimate.hasUncertainMeshEstimate)
        assertTrue(complexEstimate.usesMeshAccounting)
        assertFalse(complexEstimate.hasUncertainMeshEstimate)
        assertTrue(complexEstimate.downloadWeight > simpleEstimate.downloadWeight * 10.0)
        assertTrue(complexEstimate.physicsWeight > simpleEstimate.physicsWeight * 10.0)
        assertTrue(complexEstimate.landImpact > simpleEstimate.landImpact)
    }

    @Test
    fun meshEstimationScalesWithLocalMeshEntryTriangleCountsAndFlagsMissingGeometry() {
        val simpleEntry = LocalMeshEntry(
            id = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb1"),
            displayName = "SimpleCube",
            sourceFileName = "cube.dae",
            sourceBytes = byteArrayOf(1, 2, 3),
            decodedLods = emptyMap(),
            lodTriangleCounts = mapOf(
                MeshLodTier.HIGH to 12,
                MeshLodTier.MEDIUM to 12,
                MeshLodTier.LOW to 12,
                MeshLodTier.LOWEST to 12,
            ),
            uploadOptions = MeshUploadOptions(physicsShapeMode = MeshPhysicsShapeMode.CONVEX_HULL),
            createdAtMs = 1L,
        )
        val denseEntry = LocalMeshEntry(
            id = UUID.fromString("bbbbbbbb-bbbb-4bbb-8bbb-bbbbbbbbbbb2"),
            displayName = "DenseStatue",
            sourceFileName = "statue.dae",
            sourceBytes = byteArrayOf(4, 5, 6),
            decodedLods = emptyMap(),
            lodTriangleCounts = mapOf(
                MeshLodTier.HIGH to 16_000,
                MeshLodTier.MEDIUM to 8_000,
                MeshLodTier.LOW to 3_000,
                MeshLodTier.LOWEST to 1_000,
            ),
            uploadOptions = MeshUploadOptions(
                physicsSource = MeshPhysicsSource.MEDIUM,
                physicsShapeMode = MeshPhysicsShapeMode.TRIANGLE_MESH,
            ),
            createdAtMs = 2L,
        )

        val simpleEstimate = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(2f, 2f, 2f),
            isSculptOrMesh = true,
            isMesh = true,
            meshGeometry = MeshGeometryMetrics.fromLocalMeshEntry(simpleEntry),
        )
        val denseEstimate = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(2f, 2f, 2f),
            isSculptOrMesh = true,
            isMesh = true,
            meshGeometry = MeshGeometryMetrics.fromLocalMeshEntry(denseEntry),
        )

        assertFalse(simpleEstimate.hasUncertainMeshEstimate)
        assertFalse(denseEstimate.hasUncertainMeshEstimate)
        assertTrue(denseEstimate.downloadWeight > simpleEstimate.downloadWeight * 10.0)
        assertTrue(denseEstimate.physicsWeight > simpleEstimate.physicsWeight * 10.0)
        assertTrue(denseEstimate.landImpact > simpleEstimate.landImpact)

        // Missing local geometry triggers explicit uncertainty flag and conservative scale-bounded fallback.
        val smallUnknown = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(0.5f, 0.5f, 0.5f),
            isSculptOrMesh = true,
            isMesh = true,
            meshGeometry = null,
        )
        val largeUnknown = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(12f, 12f, 12f),
            isSculptOrMesh = true,
            isMesh = true,
            meshGeometry = null,
        )
        val maxScaleUnknown = OfflineLandImpactEstimator.estimatePrim(
            params = PrimParams(),
            scale = Vec3(64f, 64f, 64f),
            isSculptOrMesh = true,
            isMesh = true,
            meshGeometry = null,
        )
        assertTrue(smallUnknown.hasUncertainMeshEstimate)
        assertTrue(largeUnknown.hasUncertainMeshEstimate)
        assertTrue(largeUnknown.downloadWeight > smallUnknown.downloadWeight)
        assertTrue(largeUnknown.physicsWeight > smallUnknown.physicsWeight)
        assertTrue(maxScaleUnknown.downloadWeight <= 32.0)
        assertTrue(maxScaleUnknown.physicsWeight <= 8.0)
    }
}
