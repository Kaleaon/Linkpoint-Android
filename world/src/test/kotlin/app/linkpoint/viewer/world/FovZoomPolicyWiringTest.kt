package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.env.Env
import app.linkpoint.core.scene.FovZoomPolicy
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SculptInfo
import app.linkpoint.core.scene.SculptKind
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import app.linkpoint.viewer.world.shared.SharedWorldPickingSupport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Behavioral tests verifying that `:world` mesh LOD helpers, ray-picking support, and water-prim
 * sync caching honor tiered [FovZoomPolicy.maxZoomMultiplier] caps without source scraping.
 */
class FovZoomPolicyWiringTest {

    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun resolveWorldMeshLodRespectsMaxFovZoomMultiplierAndPreferredLodOverride() {
        val telephotoFov = 15f
        val distance = 10f
        val radius = 1f
        val lodFactor = 1f

        val unrestrictedLod = resolveWorldMeshLod(
            distance = distance,
            radius = radius,
            lodFactor = lodFactor,
            fovDegrees = telephotoFov,
            maxFovZoomMultiplier = FovZoomPolicy.UNRESTRICTED.maxZoomMultiplier,
        )
        val hardShedLod = resolveWorldMeshLod(
            distance = distance,
            radius = radius,
            lodFactor = lodFactor,
            fovDegrees = telephotoFov,
            maxFovZoomMultiplier = FovZoomPolicy.HARD_LOAD_SHEDDING.maxZoomMultiplier,
        )

        assertEquals("high_lod", unrestrictedLod)
        assertEquals("medium_lod", hardShedLod)
        assertEquals(
            "lowest_lod",
            resolveWorldMeshLod(
                distance = distance,
                radius = radius,
                lodFactor = lodFactor,
                preferredLod = "lowest_lod",
                fovDegrees = telephotoFov,
                maxFovZoomMultiplier = FovZoomPolicy.UNRESTRICTED.maxZoomMultiplier,
            ),
        )
    }

    @Test
    fun sharedWorldPickingSupportForwardsMaxFovZoomMultiplierProviderIntoMeshLodSelection() {
        val scene = SceneStore()
        val meshAssetId = UUID.randomUUID()
        val meshObj = SimObject(
            localId = 101L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            position = Vec3(0f, 0f, 0f),
            scale = Vec3(1f, 1f, 1f),
            rotation = Quat.IDENTITY,
            sculpt = SculptInfo(assetId = meshAssetId, type = 0x05),
        )
        scene.putForTest(meshObj)

        var currentMaxZoom = FovZoomPolicy.UNRESTRICTED.maxZoomMultiplier
        val requestedLods = mutableListOf<String>()
        val pickingSupport = SharedWorldPickingSupport(
            scene = scene,
            sharedPool = SharedRenderResourcePool(),
            lodFactorProvider = { 1f },
            peekMesh = { _, _ -> null },
            requestMesh = {},
            requestSculpt = { false },
            peekSculpt = { null },
            requestMeshForLod = { _, lod -> requestedLods += lod },
            fovDegreesProvider = { 15f },
            maxFovZoomMultiplierProvider = { currentMaxZoom },
        )

        val _ = pickingSupport.cpuFacesForPick(meshObj, distance = 10f)
        currentMaxZoom = FovZoomPolicy.HARD_LOAD_SHEDDING.maxZoomMultiplier
        val _ = pickingSupport.cpuFacesForPick(meshObj, distance = 10f)

        assertEquals(2, requestedLods.size)
        assertEquals("high_lod", requestedLods[0])
        assertEquals("medium_lod", requestedLods[1])
    }

    @Test
    fun sharedWaterPrimSyncCacheInvalidatesMeshWaterEntryWhenMaxFovZoomMultiplierTightens() {
        val scene = SceneStore()
        val fullId = UUID.randomUUID()
        val meshAssetId = UUID.randomUUID()
        val waterObj = SimObject(
            localId = 202L,
            fullId = fullId,
            pcode = PCode.PRIM,
            position = Vec3(20f, 0f, 0f),
            scale = Vec3(2f, 2f, 1f),
            rotation = Quat.IDENTITY,
            sculpt = SculptInfo(assetId = meshAssetId, type = 0x05),
        )
        assertEquals(SculptKind.MESH, waterObj.sculpt?.kind)
        scene.putForTest(waterObj)

        val waterPrims = mapOf(fullId to WaterPrim.parseDescription(""))
        val unitBoxFaces = PrimVolume.build(waterObj.params).faces
        val cache = SharedWaterPrimSyncCache(includeDisplacers = true, computeUnderwater = false)
        var resolveCalls = 0

        val first = cache.reconcile(
            nowMs = 1_000L,
            waterPrims = waterPrims,
            scene = scene,
            structuralVersion = 1L,
            meshDecodeVersion = 1L,
            sculptDecodeVersion = 1L,
            eepWater = Env.DEFAULT_WATER,
            eye = Vec3(0f, 0f, 0f),
            drawDistanceMeters = 128f,
            lodFactor = 1f,
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaver = false,
            resolveAssetFaces = { _, _ ->
                resolveCalls++
                unitBoxFaces
            },
            force = true,
            fovDegrees = 15f,
            maxFovZoomMultiplier = FovZoomPolicy.UNRESTRICTED.maxZoomMultiplier,
        )
        assertTrue(first is SharedWaterPrimSyncCache.ReconcileResult.Updated)
        assertEquals(1, resolveCalls)

        // Same cap hits the fingerprint cache without re-resolving mesh faces.
        val second = cache.reconcile(
            nowMs = 2_000L,
            waterPrims = waterPrims,
            scene = scene,
            structuralVersion = 1L,
            meshDecodeVersion = 1L,
            sculptDecodeVersion = 1L,
            eepWater = Env.DEFAULT_WATER,
            eye = Vec3(0f, 0f, 0f),
            drawDistanceMeters = 128f,
            lodFactor = 1f,
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaver = false,
            resolveAssetFaces = { _, _ ->
                resolveCalls++
                unitBoxFaces
            },
            force = true,
            fovDegrees = 15f,
            maxFovZoomMultiplier = FovZoomPolicy.UNRESTRICTED.maxZoomMultiplier,
        )
        assertTrue(second is SharedWaterPrimSyncCache.ReconcileResult.Updated)
        assertEquals(1, resolveCalls)

        // Tightening maxFovZoomMultiplier changes the resolved mesh assetLod and forces a rebuild.
        val third = cache.reconcile(
            nowMs = 3_000L,
            waterPrims = waterPrims,
            scene = scene,
            structuralVersion = 1L,
            meshDecodeVersion = 1L,
            sculptDecodeVersion = 1L,
            eepWater = Env.DEFAULT_WATER,
            eye = Vec3(0f, 0f, 0f),
            drawDistanceMeters = 128f,
            lodFactor = 1f,
            deviceTier = DeviceTier.STANDARD,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            batterySaver = false,
            resolveAssetFaces = { _, _ ->
                resolveCalls++
                unitBoxFaces
            },
            force = true,
            fovDegrees = 15f,
            maxFovZoomMultiplier = FovZoomPolicy.HARD_LOAD_SHEDDING.maxZoomMultiplier,
        )
        assertTrue(third is SharedWaterPrimSyncCache.ReconcileResult.Updated)
        assertEquals(2, resolveCalls)
    }
}
