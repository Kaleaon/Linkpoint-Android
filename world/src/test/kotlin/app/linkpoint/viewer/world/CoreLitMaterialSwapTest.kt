package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FilamentShadowType
import app.linkpoint.core.terrain.TerrainComposition
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotSame
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Behavioral unit tests for in-place core lit material swapping (`primLit`, `primLitMask`,
 * `terrain`), deferred safe retirement, terrain uniform replay + chunk rebinding, and
 * world / offline renderer cache invalidation across `DeviceTier` transitions.
 */
class CoreLitMaterialSwapTest {

    private class FakeMaterial(
        val name: String,
        var nativeHandle: Long,
        val defaultInstanceHandle: Long,
    ) {
        var destroyed: Boolean = false
    }

    private class FakeMaterialInstance(
        val material: FakeMaterial,
        var nativeHandle: Long,
    ) {
        var destroyed: Boolean = false
    }

    @Test
    fun `STANDARD to CONSTRAINED swap flips low-tier flag, loads _low bundles, retires prior handles, and reclaims once detached`() {
        var usesLowTier = Materials.usesLowTierLitMaterials(DeviceTier.STANDARD)
        var generation = 0
        var nextHandle = 100L
        var primLit = FakeMaterial(Materials.MATERIAL_PRIM_LIT, nextHandle++, nextHandle++)
        var primLitMask = FakeMaterial(Materials.MATERIAL_PRIM_LIT_MASK, nextHandle++, nextHandle++)
        var terrain = FakeMaterial(Materials.MATERIAL_TERRAIN, nextHandle++, nextHandle++)

        val retiredInstances: MutableSet<FakeMaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
        val retiredMaterials: MutableSet<FakeMaterial> = Collections.newSetFromMap(IdentityHashMap())
        val litCache = BoundedMaterialCache<String, FakeMaterialInstance>(maxEntries = 16) { _, mi ->
            val _ = retiredInstances.add(mi)
        }
        val litMaskedCache = BoundedMaterialCache<String, FakeMaterialInstance>(maxEntries = 16) { _, mi ->
            val _ = retiredInstances.add(mi)
        }

        val oldLitMi = litCache.getOrPut("opaque-face") { FakeMaterialInstance(primLit, nextHandle++) }
        val oldMaskMi = litMaskedCache.getOrPut("masked-face") { FakeMaterialInstance(primLitMask, nextHandle++) }
        val oldTerrainMi = FakeMaterialInstance(terrain, nextHandle++)

        val cancelledWarmups = mutableListOf<Set<String>>()
        val loadedNames = mutableListOf<String>()

        val previousPrimLit = primLit
        val previousPrimLitMask = primLitMask
        val previousTerrain = terrain

        val swapped = CoreLitMaterialSwapLogic.swapIfNeeded(
            currentUsesLowTier = usesLowTier,
            currentGeneration = generation,
            targetTier = DeviceTier.CONSTRAINED,
            currentPrimLit = primLit,
            currentPrimLitMask = primLitMask,
            currentTerrain = terrain,
            cancelWarmups = { cancelledWarmups += it },
            loadMaterial = { name ->
                loadedNames += name
                FakeMaterial(name, nextHandle++, nextHandle++)
            },
            evictLitCaches = {
                litCache.evictAll()
                litMaskedCache.evictAll()
            },
            retireMaterial = { mat ->
                val _ = retiredMaterials.add(mat)
            },
            onSwapped = { nextLow, nextGen, nextLit, nextMask, nextTerrain ->
                usesLowTier = nextLow
                generation = nextGen
                primLit = nextLit
                primLitMask = nextMask
                terrain = requireNotNull(nextTerrain)
            },
        )

        assertTrue("STANDARD -> CONSTRAINED must trigger a core lit swap", swapped)
        assertTrue("usesLowTierLitMaterials must become true", usesLowTier)
        assertEquals(1, generation)
        assertEquals(
            listOf(
                setOf(
                    Materials.MATERIAL_PRIM_LIT,
                    Materials.MATERIAL_PRIM_LIT_MASK,
                    Materials.MATERIAL_TERRAIN,
                ),
            ),
            cancelledWarmups,
        )
        assertEquals(
            listOf(
                Materials.MATERIAL_PRIM_LIT_LOW,
                Materials.MATERIAL_PRIM_LIT_MASK_LOW,
                Materials.MATERIAL_TERRAIN_LOW,
            ),
            loadedNames,
        )
        assertEquals(Materials.MATERIAL_PRIM_LIT_LOW, primLit.name)
        assertEquals(Materials.MATERIAL_PRIM_LIT_MASK_LOW, primLitMask.name)
        assertEquals(Materials.MATERIAL_TERRAIN_LOW, terrain.name)
        assertEquals(0, litCache.size)
        assertEquals(0, litMaskedCache.size)
        assertTrue("Previous lit instance must be retired", oldLitMi in retiredInstances)
        assertTrue("Previous lit-masked instance must be retired", oldMaskMi in retiredInstances)
        assertTrue("Previous primLit material must be retired", previousPrimLit in retiredMaterials)
        assertTrue("Previous primLitMask material must be retired", previousPrimLitMask in retiredMaterials)
        assertTrue("Previous terrain material must be retired", previousTerrain in retiredMaterials)

        // While renderables still bind old instances (and terrain still holds oldTerrainMi),
        // reclamation must destroy zero instances and zero materials.
        val activeHandlesBeforeRebind = setOf(oldLitMi.nativeHandle, oldMaskMi.nativeHandle, oldTerrainMi.nativeHandle)
        val reclaimedInstancesBefore = MaterialRetirementLogic.reclaimUnused(
            retired = retiredInstances,
            activeNativeObjects = activeHandlesBeforeRebind,
            nativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
            onDestroy = {
                it.destroyed = true
                true
            },
        )
        val reclaimedMaterialsBefore = MaterialRetirementLogic.reclaimUnusedMaterials(
            retiredMaterials = retiredMaterials,
            activeNativeObjects = activeHandlesBeforeRebind,
            liveAndRetiredInstances = retiredInstances + listOf(oldTerrainMi),
            materialNativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
            defaultInstanceNativeObjectOf = { it.defaultInstanceHandle },
            instanceNativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
            materialOfInstance = { it.material },
            onDestroy = {
                it.destroyed = true
                true
            },
        )
        assertEquals(0, reclaimedInstancesBefore)
        assertEquals(0, reclaimedMaterialsBefore)
        assertFalse(previousPrimLit.destroyed)
        assertFalse(previousPrimLitMask.destroyed)
        assertFalse(previousTerrain.destroyed)

        // After renderables rebind to low-tier instances and TerrainRenderer retires oldTerrainMi:
        val newLitMi = litCache.getOrPut("opaque-face") { FakeMaterialInstance(primLit, nextHandle++) }
        val newMaskMi = litMaskedCache.getOrPut("masked-face") { FakeMaterialInstance(primLitMask, nextHandle++) }
        val newTerrainMi = FakeMaterialInstance(terrain, nextHandle++)
        val _ = retiredInstances.add(oldTerrainMi)

        val activeHandlesAfterRebind = setOf(newLitMi.nativeHandle, newMaskMi.nativeHandle, newTerrainMi.nativeHandle)
        val reclaimedInstancesAfter = MaterialRetirementLogic.reclaimUnused(
            retired = retiredInstances,
            activeNativeObjects = activeHandlesAfterRebind,
            nativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
            onDestroy = {
                it.destroyed = true
                true
            },
        )
        val reclaimedMaterialsAfter = MaterialRetirementLogic.reclaimUnusedMaterials(
            retiredMaterials = retiredMaterials,
            activeNativeObjects = activeHandlesAfterRebind,
            liveAndRetiredInstances = litCache.values + litMaskedCache.values + retiredInstances + listOf(newTerrainMi),
            materialNativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
            defaultInstanceNativeObjectOf = { it.defaultInstanceHandle },
            instanceNativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
            materialOfInstance = { it.material },
            onDestroy = {
                it.destroyed = true
                true
            },
        )

        assertEquals(3, reclaimedInstancesAfter)
        assertEquals(3, reclaimedMaterialsAfter)
        assertTrue(retiredInstances.isEmpty())
        assertTrue(retiredMaterials.isEmpty())
        assertTrue(oldLitMi.destroyed)
        assertTrue(oldMaskMi.destroyed)
        assertTrue(oldTerrainMi.destroyed)
        assertTrue(previousPrimLit.destroyed)
        assertTrue(previousPrimLitMask.destroyed)
        assertTrue(previousTerrain.destroyed)
        assertFalse(primLit.destroyed)
        assertFalse(primLitMask.destroyed)
        assertFalse(terrain.destroyed)
    }

    @Test
    fun `STANDARD to HIGH_END is a zero-cost no-op and CONSTRAINED to STANDARD swaps back cleanly`() {
        assertNull(
            "STANDARD -> HIGH_END must not cross low-tier boundary",
            CoreLitMaterialSwapLogic.planSwap(currentUsesLowTier = false, targetTier = DeviceTier.HIGH_END),
        )
        assertNull(
            "STANDARD -> STANDARD must not cross low-tier boundary",
            CoreLitMaterialSwapLogic.planSwap(currentUsesLowTier = false, targetTier = DeviceTier.STANDARD),
        )
        assertNull(
            "CONSTRAINED -> CONSTRAINED must not cross low-tier boundary",
            CoreLitMaterialSwapLogic.planSwap(currentUsesLowTier = true, targetTier = DeviceTier.CONSTRAINED),
        )

        var loadCalls = 0
        var evictCalls = 0
        val noOpSwapped = CoreLitMaterialSwapLogic.swapIfNeeded(
            currentUsesLowTier = false,
            currentGeneration = 0,
            targetTier = DeviceTier.HIGH_END,
            currentPrimLit = "prim_lit",
            currentPrimLitMask = "prim_lit_mask",
            currentTerrain = "terrain",
            cancelWarmups = { error("Must not cancel warmups on STANDARD -> HIGH_END") },
            loadMaterial = {
                loadCalls++
                it
            },
            evictLitCaches = { evictCalls++ },
            retireMaterial = { error("Must not retire materials on STANDARD -> HIGH_END") },
            onSwapped = { _, _, _, _, _ -> error("Must not invoke onSwapped on STANDARD -> HIGH_END") },
        )
        assertFalse(noOpSwapped)
        assertEquals(0, loadCalls)
        assertEquals(0, evictCalls)

        // Bidirectional upgrade: CONSTRAINED -> STANDARD loads full bundles and cancels _low warmups.
        val upgradePlan = CoreLitMaterialSwapLogic.planSwap(currentUsesLowTier = true, targetTier = DeviceTier.STANDARD)
        assertTrue(upgradePlan != null)
        assertFalse(upgradePlan!!.nextUsesLowTier)
        assertEquals(
            setOf(
                Materials.MATERIAL_PRIM_LIT_LOW,
                Materials.MATERIAL_PRIM_LIT_MASK_LOW,
                Materials.MATERIAL_TERRAIN_LOW,
            ),
            upgradePlan.outgoingMaterialNames,
        )
        assertEquals(Materials.MATERIAL_PRIM_LIT, upgradePlan.targetPrimLitName)
        assertEquals(Materials.MATERIAL_PRIM_LIT_MASK, upgradePlan.targetPrimLitMaskName)
        assertEquals(Materials.MATERIAL_TERRAIN, upgradePlan.targetTerrainName)
    }

    @Test
    fun `TerrainMaterialOwnership replacement and uniform replay preserve cached PBR arrays, composition, triplanar, and caustics`() {
        val oldLit = FakeMaterialInstance(FakeMaterial(Materials.MATERIAL_TERRAIN, 1L, 2L), 10L)
        val newLit = FakeMaterialInstance(FakeMaterial(Materials.MATERIAL_TERRAIN_LOW, 3L, 4L), 20L)
        val ownership = TerrainMaterialOwnership(
            useLitMaterial = true,
            litInstance = oldLit,
            createUnlitInstance = { error("Lit mode must not create unlit instance") },
        )
        assertSame(oldLit, ownership.chunkInstance)

        val pbrState = TerrainPbrLayerState().apply {
            detailApplied[0] = true
            detailApplied[2] = true
            normalApplied[1] = true
            mrApplied[3] = true
            emissiveApplied[0] = true
            appliedOcclusionUse[2] = 1f
            appliedFallbacks[0] = floatArrayOf(0.2f, 0.3f, 0.4f)
            appliedBaseColorFactors[1] = floatArrayOf(0.8f, 0.7f, 0.6f)
            appliedEmissiveFactors[0] = floatArrayOf(0.1f, 0.2f, 0.3f)
            appliedRoughness[0] = 0.65f
            appliedMetallic[3] = 0.25f
            appliedNormalScale[1] = 1.5f
            appliedOcclusionStrength[2] = 0.85f
            appliedBaseTransforms[0] = TerrainAffineTransform(2f, 0f, 0f, 2f, 0.25f, 0.5f)
            appliedNormalTransforms[1] = TerrainAffineTransform(1f, 0.1f, -0.1f, 1f, 0.1f, 0.2f)
            appliedMrTransforms[2] = TerrainAffineTransform(3f, 0f, 0f, 3f, 0.3f, 0.4f)
            appliedOcclusionTransforms[3] = TerrainAffineTransform(0.5f, 0f, 0f, 0.5f, 0.6f, 0.7f)
            appliedEmissiveTransforms[0] = TerrainAffineTransform(4f, 0f, 0f, 4f, 0.8f, 0.9f)
        }

        val boundSamplers = mutableMapOf<String, String>()
        val floatParams = mutableMapOf<String, Float>()
        val float2Params = mutableMapOf<String, FloatArray>()
        val float3Params = mutableMapOf<String, FloatArray>()
        val float4Params = mutableMapOf<String, FloatArray>()

        replayTerrainLitUniforms(
            pbrState = pbrState,
            supportsSrgb8A8 = true,
            compositionTexture = "comp-tex",
            defaultCompositionTexture = "white-tex",
            detailArray = "detail-array",
            defaultDetailArray = "default-detail",
            normalArray = "normal-array",
            defaultNormalArray = "default-normal",
            mrArray = null,
            defaultMrArray = "default-mr",
            emissiveArray = "emissive-array",
            defaultEmissiveArray = "default-emissive",
            isTextureAlive = { true },
            triplanarEnabled = true,
            triplanarFadeStartMeters = 96f,
            triplanarFadeEndMeters = 144f,
            causticsStrength = 0.42f,
            causticsTimeSeconds = 12.5f,
            causticsColorR = 0.2f,
            causticsColorG = 0.6f,
            causticsColorB = 0.9f,
            bindComposition = { tex -> boundSamplers["uComposition"] = tex },
            bindArraySampler = { name, tex -> boundSamplers[name] = tex },
            setFloat = { name, v -> floatParams[name] = v },
            setFloat2 = { name, x, y -> float2Params[name] = floatArrayOf(x, y) },
            setFloat3 = { name, x, y, z -> float3Params[name] = floatArrayOf(x, y, z) },
            setFloat4 = { name, x, y, z, w -> float4Params[name] = floatArrayOf(x, y, z, w) },
        )

        assertEquals("comp-tex", boundSamplers["uComposition"])
        assertEquals("detail-array", boundSamplers["uDetailArray"])
        assertEquals("normal-array", boundSamplers["uNormalArray"])
        assertEquals("default-mr", boundSamplers["uMrArray"])
        assertEquals("emissive-array", boundSamplers["uEmissiveArray"])
        assertEquals(1f, floatParams["uUseTriplanar"]!!, 1e-6f)
        assertArrayEquals(floatArrayOf(96f, 144f), float2Params["uTriplanarFadeParams"], 1e-6f)
        assertEquals(0f to 0f, sanitizeTerrainTriplanarFade(enabled = false, fadeStartMeters = 96f, fadeEndMeters = 144f))
        assertEquals(
            DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS to DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
            sanitizeTerrainTriplanarFade(enabled = true, fadeStartMeters = 0f, fadeEndMeters = 0f),
        )
        assertEquals(100f to 101f, sanitizeTerrainTriplanarFade(enabled = true, fadeStartMeters = 100f, fadeEndMeters = 50f))
        assertEquals(
            DEFAULT_TERRAIN_TRIPLANAR_FADE_START_METERS to DEFAULT_TERRAIN_TRIPLANAR_FADE_END_METERS,
            sanitizeTerrainTriplanarFade(enabled = true, fadeStartMeters = Float.NaN, fadeEndMeters = Float.NaN),
        )
        assertEquals(256f / TerrainComposition.DETAIL_TILE_METRES, floatParams["uTileScale"]!!, 1e-6f)
        assertEquals(0.42f, floatParams["uUnderwaterCausticsStrength"]!!, 1e-6f)
        assertEquals(12.5f, floatParams["uUnderwaterCausticsTime"]!!, 1e-6f)
        assertArrayEquals(floatArrayOf(0.2f, 0.6f, 0.9f), float3Params["uUnderwaterCausticsColor"], 1e-6f)

        // Verify live sentinel (-1f) replays cleanly for unfrozen getUserTime() caustics.
        val liveFloatParams = LinkedHashMap<String, Float>()
        replayTerrainLitUniforms(
            pbrState = pbrState,
            supportsSrgb8A8 = true,
            compositionTexture = "comp-tex",
            defaultCompositionTexture = "white-tex",
            detailArray = "detail-array",
            defaultDetailArray = "default-detail",
            normalArray = "normal-array",
            defaultNormalArray = "default-normal",
            mrArray = null,
            defaultMrArray = "default-mr",
            emissiveArray = "emissive-array",
            defaultEmissiveArray = "default-emissive",
            isTextureAlive = { true },
            triplanarEnabled = true,
            triplanarFadeStartMeters = 96f,
            triplanarFadeEndMeters = 144f,
            causticsStrength = 0.65f,
            causticsTimeSeconds = UnderwaterCausticsStateCache.LIVE_TIME_SENTINEL,
            causticsColorR = 0.2f,
            causticsColorG = 0.6f,
            causticsColorB = 0.9f,
            bindComposition = {},
            bindArraySampler = { _, _ -> },
            setFloat = { name, v -> liveFloatParams[name] = v },
            setFloat2 = { _, _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { _, _, _, _, _ -> },
        )
        assertEquals(
            UnderwaterCausticsStateCache.LIVE_TIME_SENTINEL,
            liveFloatParams["uUnderwaterCausticsTime"]!!,
            1e-6f,
        )
        assertArrayEquals(floatArrayOf(0.2f, 0.3f, 0.4f), float3Params["uFallback0"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.8f, 0.7f, 0.6f), float3Params["uBaseColorFactor1"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.1f, 0.2f, 0.3f), float3Params["uEmissiveFactor0"], 1e-6f)
        assertArrayEquals(floatArrayOf(1f, 0f, 1f, 0f), float4Params["uDetailUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 1f, 0f, 0f), float4Params["uNormalUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0f, 1f), float4Params["uMrUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 1f, 0f), float4Params["uOcclusionUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(1f, 0f, 0f, 0f), float4Params["uEmissiveUse"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.65f, TERRAIN_LEGACY_ROUGHNESS, TERRAIN_LEGACY_ROUGHNESS, TERRAIN_LEGACY_ROUGHNESS), float4Params["uRoughnessFactors"], 1e-6f)
        assertArrayEquals(floatArrayOf(TERRAIN_LEGACY_METALLIC, TERRAIN_LEGACY_METALLIC, TERRAIN_LEGACY_METALLIC, 0.25f), float4Params["uMetallicFactors"], 1e-6f)
        assertArrayEquals(floatArrayOf(1f, 1.5f, 1f, 1f), float4Params["uNormalScales"], 1e-6f)
        assertArrayEquals(floatArrayOf(0f, 0f, 0.85f, 0f), float4Params["uOcclusionStrengths"], 1e-6f)
        assertArrayEquals(floatArrayOf(2f, 0f, 0f, 2f), float4Params["uBaseXform0"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.25f, 0.5f, 0f, 0f), float4Params["uBaseOffset01"], 1e-6f)
        assertArrayEquals(floatArrayOf(0.8f, 0.9f, 0f, 0f), float4Params["uEmissiveOffset01"], 1e-6f)

        // Swap ownership and verify chunkInstance updates and previous instance is returned for retirement.
        val returnedPrevious = ownership.replaceLitInstance(newLit)
        assertSame(oldLit, returnedPrevious)
        assertSame(newLit, ownership.litInstance)
        assertSame(newLit, ownership.chunkInstance)

        // Verify unlit mode keeps dedicated unlit chunkInstance stable when litInstance is replaced.
        val unlitDedicated = FakeMaterialInstance(FakeMaterial("prim", 5L, 6L), 30L)
        val unlitOwnership = TerrainMaterialOwnership(
            useLitMaterial = false,
            litInstance = oldLit,
            createUnlitInstance = { unlitDedicated },
        )
        val prevUnlitLit = unlitOwnership.replaceLitInstance(newLit)
        assertSame(oldLit, prevUnlitLit)
        assertSame(newLit, unlitOwnership.litInstance)
        assertSame(unlitDedicated, unlitOwnership.chunkInstance)
        assertNotSame(unlitOwnership.litInstance, unlitOwnership.chunkInstance)
    }

    @Test
    fun `WorldRenderer, jelly-doll, SSR, and offline renderer invalidation respond to coreLitMaterialGeneration increments`() {
        // Core lit shader paths must rebind when generation increments.
        for (litPath in listOf("prim_lit", "prim_lit_mask", "prim_lit_jelly", "prim_lit_fallback", "uninitialized")) {
            assertTrue(
                "$litPath must rebind when coreLitMaterialGeneration changes",
                WorldRenderOptimization.shouldRebindForCoreLitMaterialGenerationChange(
                    appliedCoreLitGeneration = 0,
                    currentCoreLitGeneration = 1,
                    appliedShaderPath = litPath,
                ),
            )
            assertFalse(
                "$litPath must skip when coreLitMaterialGeneration is unchanged",
                WorldRenderOptimization.shouldRebindForCoreLitMaterialGenerationChange(
                    appliedCoreLitGeneration = 1,
                    currentCoreLitGeneration = 1,
                    appliedShaderPath = litPath,
                ),
            )
        }

        // Unlit/hidden/mirror/blend shader paths do not bind primLit/primLitMask directly.
        for (otherPath in listOf("prim", "prim_mask", "prim_blend", "prim_blend_highlight", "hidden", "prim_mirror")) {
            assertFalse(
                "$otherPath must not force core-lit rebind",
                WorldRenderOptimization.shouldRebindForCoreLitMaterialGenerationChange(
                    appliedCoreLitGeneration = 0,
                    currentCoreLitGeneration = 1,
                    appliedShaderPath = otherPath,
                ),
            )
        }

        // Already-jelly-dolled avatar rebinds when forceRebind = true (coreLitMaterialGeneration changed).
        val pbrFp = intArrayOf(-2, -2)
        var jellyBindCalls = 0
        val skippedSteady = AvatarSilhouetteLifecycle.transitionToJellyDoll(
            appliedJellyDoll = true,
            hasLoadingSilhouetteMaterial = false,
            pbrFp = pbrFp,
            forceRebind = false,
            bindAllJellyDollFaces = { jellyBindCalls++ },
            destroySilhouetteResources = {},
        )
        assertFalse(skippedSteady)
        assertEquals(0, jellyBindCalls)

        val reboundOnSwap = AvatarSilhouetteLifecycle.transitionToJellyDoll(
            appliedJellyDoll = true,
            hasLoadingSilhouetteMaterial = false,
            pbrFp = pbrFp,
            forceRebind = true,
            bindAllJellyDollFaces = { jellyBindCalls++ },
            destroySilhouetteResources = {},
        )
        assertTrue(reboundOnSwap)
        assertEquals(1, jellyBindCalls)

        // View SSR, PCSS/VSM shadows, and motionVectors must disable as soon as usesLowTierLitMaterials flips to true.
        assertTrue(
            WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
                profileSsrEnabled = true,
                usesLowTierLitMaterials = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.resolveEffectiveViewSsrEnabled(
                profileSsrEnabled = true,
                usesLowTierLitMaterials = true,
            ),
        )
        assertEquals(
            FilamentShadowType.PCSS,
            WorldRenderOptimization.resolveEffectiveViewShadowType(
                planShadowType = FilamentShadowType.PCSS,
                shadowsSupported = true,
                usesLowTierLitMaterials = false,
            ),
        )
        assertEquals(
            FilamentShadowType.PCF,
            WorldRenderOptimization.resolveEffectiveViewShadowType(
                planShadowType = FilamentShadowType.PCSS,
                shadowsSupported = true,
                usesLowTierLitMaterials = true,
            ),
        )
        assertTrue(
            WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabled(
                taaMotionVectorsEnabled = true,
                usesLowTierLitMaterials = false,
            ),
        )
        assertFalse(
            WorldRenderOptimization.resolveEffectiveViewMotionVectorsEnabled(
                taaMotionVectorsEnabled = true,
                usesLowTierLitMaterials = true,
            ),
        )

        // Offline build studio and dressing room dirty check responds to generation increments.
        assertTrue(
            WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                appliedCoreLitGeneration = 0,
                currentCoreLitGeneration = 1,
            ),
        )
        assertFalse(
            WorldRenderOptimization.shouldMarkOfflineSceneDirtyForCoreLitSwap(
                appliedCoreLitGeneration = 1,
                currentCoreLitGeneration = 1,
            ),
        )
    }

    @Test
    fun `STUDIO swap with includeTerrain false swaps only primLit and primLitMask and loads zero terrain bundles`() {
        val downgradePlan = CoreLitMaterialSwapLogic.planSwap(
            currentUsesLowTier = false,
            targetTier = DeviceTier.CONSTRAINED,
            includeTerrain = false,
        )
        assertTrue(downgradePlan != null)
        assertTrue(downgradePlan!!.nextUsesLowTier)
        assertEquals(
            setOf(Materials.MATERIAL_PRIM_LIT, Materials.MATERIAL_PRIM_LIT_MASK),
            downgradePlan.outgoingMaterialNames,
        )
        assertEquals(Materials.MATERIAL_PRIM_LIT_LOW, downgradePlan.targetPrimLitName)
        assertEquals(Materials.MATERIAL_PRIM_LIT_MASK_LOW, downgradePlan.targetPrimLitMaskName)
        assertNull(downgradePlan.targetTerrainName)

        var usesLowTier = false
        var generation = 0
        var nextHandle = 500L
        var primLit = FakeMaterial(Materials.MATERIAL_PRIM_LIT, nextHandle++, nextHandle++)
        var primLitMask = FakeMaterial(Materials.MATERIAL_PRIM_LIT_MASK, nextHandle++, nextHandle++)
        val previousPrimLit = primLit
        val previousPrimLitMask = primLitMask

        val cancelledWarmups = mutableListOf<Set<String>>()
        val loadedNames = mutableListOf<String>()
        val retiredMaterials = mutableListOf<FakeMaterial>()
        var observedNextTerrain: FakeMaterial? = FakeMaterial("sentinel", 0L, 0L)

        val swappedDown = CoreLitMaterialSwapLogic.swapIfNeeded(
            currentUsesLowTier = usesLowTier,
            currentGeneration = generation,
            targetTier = DeviceTier.CONSTRAINED,
            currentPrimLit = primLit,
            currentPrimLitMask = primLitMask,
            currentTerrain = null,
            includeTerrain = false,
            cancelWarmups = { cancelledWarmups += it },
            loadMaterial = { name ->
                loadedNames += name
                FakeMaterial(name, nextHandle++, nextHandle++)
            },
            evictLitCaches = {},
            retireMaterial = { retiredMaterials += it },
            onSwapped = { nextLow, nextGen, nextLit, nextMask, nextTerrain ->
                usesLowTier = nextLow
                generation = nextGen
                primLit = nextLit
                primLitMask = nextMask
                observedNextTerrain = nextTerrain
            },
        )

        assertTrue(swappedDown)
        assertTrue(usesLowTier)
        assertEquals(1, generation)
        assertNull(observedNextTerrain)
        assertEquals(
            listOf(setOf(Materials.MATERIAL_PRIM_LIT, Materials.MATERIAL_PRIM_LIT_MASK)),
            cancelledWarmups,
        )
        assertEquals(
            listOf(Materials.MATERIAL_PRIM_LIT_LOW, Materials.MATERIAL_PRIM_LIT_MASK_LOW),
            loadedNames,
        )
        assertFalse(Materials.MATERIAL_TERRAIN in loadedNames)
        assertFalse(Materials.MATERIAL_TERRAIN_LOW in loadedNames)
        assertEquals(listOf(previousPrimLit, previousPrimLitMask), retiredMaterials)

        // Upgrade back CONSTRAINED -> STANDARD without terrain.
        cancelledWarmups.clear()
        loadedNames.clear()
        retiredMaterials.clear()
        val lowPrimLit = primLit
        val lowPrimLitMask = primLitMask

        val swappedUp = CoreLitMaterialSwapLogic.swapIfNeeded(
            currentUsesLowTier = usesLowTier,
            currentGeneration = generation,
            targetTier = DeviceTier.STANDARD,
            currentPrimLit = primLit,
            currentPrimLitMask = primLitMask,
            currentTerrain = null,
            includeTerrain = false,
            cancelWarmups = { cancelledWarmups += it },
            loadMaterial = { name ->
                loadedNames += name
                FakeMaterial(name, nextHandle++, nextHandle++)
            },
            evictLitCaches = {},
            retireMaterial = { retiredMaterials += it },
            onSwapped = { nextLow, nextGen, nextLit, nextMask, nextTerrain ->
                usesLowTier = nextLow
                generation = nextGen
                primLit = nextLit
                primLitMask = nextMask
                observedNextTerrain = nextTerrain
            },
        )

        assertTrue(swappedUp)
        assertFalse(usesLowTier)
        assertEquals(2, generation)
        assertNull(observedNextTerrain)
        assertEquals(
            listOf(setOf(Materials.MATERIAL_PRIM_LIT_LOW, Materials.MATERIAL_PRIM_LIT_MASK_LOW)),
            cancelledWarmups,
        )
        assertEquals(
            listOf(Materials.MATERIAL_PRIM_LIT, Materials.MATERIAL_PRIM_LIT_MASK),
            loadedNames,
        )
        assertEquals(listOf(lowPrimLit, lowPrimLitMask), retiredMaterials)
    }
}
