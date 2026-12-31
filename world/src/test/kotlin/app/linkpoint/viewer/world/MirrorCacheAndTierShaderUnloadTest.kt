package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.PlanarMirrorBindingState
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap

class MirrorCacheAndTierShaderUnloadTest {

    private class FakeMaterial(
        val name: String,
        var nativeHandle: Long,
        val defaultInstanceHandle: Long,
    )

    private class FakeMaterialInstance(
        val material: FakeMaterial,
        var nativeHandle: Long,
        var boundMirrorTexture: String? = null,
        var mirrorUseFlag: Float = 0f,
    )

    @Test
    fun `MaterialCacheCaps and clampCacheCaps enforce tier-scoped maxMirror caps`() {
        val constrained = Materials.cacheCapsFor(DeviceTier.CONSTRAINED)
        assertEquals(0, constrained.maxMirror)
        assertEquals(RenderTierPolicy.CONSTRAINED_MAX_MIRROR_INSTANCES, constrained.maxMirror)

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val caps = Materials.cacheCapsFor(tier)
            assertEquals(RenderTierPolicy.STANDARD_MAX_MIRROR_INSTANCES, caps.maxMirror)
            assertTrue(caps.maxMirror > 0)
        }

        val clampedConstrained = Materials.clampCacheCaps(
            deviceTier = DeviceTier.CONSTRAINED,
            maxUnlit = 512,
            maxLit = 512,
            maxLitMasked = 256,
            maxLitBlend = 256,
            maxMirror = 64,
        )
        assertEquals(0, clampedConstrained.maxMirror)

        val clampedStandard = Materials.clampCacheCaps(
            deviceTier = DeviceTier.STANDARD,
            maxUnlit = 512,
            maxLit = 512,
            maxLitMasked = 256,
            maxLitBlend = 256,
            maxMirror = 128,
        )
        assertEquals(RenderTierPolicy.STANDARD_MAX_MIRROR_INSTANCES, clampedStandard.maxMirror)

        val loweredStandard = Materials.clampCacheCaps(
            deviceTier = DeviceTier.STANDARD,
            maxUnlit = 512,
            maxLit = 512,
            maxLitMasked = 256,
            maxLitBlend = 256,
            maxMirror = 8,
        )
        assertEquals(8, loweredStandard.maxMirror)
    }

    @Test
    fun `bounded mirror cache enforces cap, trims half or all entries, and unbinds mirror texture on eviction`() {
        val mirrorMat = FakeMaterial(RenderTierPolicy.MATERIAL_PRIM_MIRROR, nativeHandle = 100L, defaultInstanceHandle = 101L)
        val retiredInstances: MutableSet<FakeMaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
        val mirrorBindingState = PlanarMirrorBindingState<String>()
        val unboundMirrors = mutableListOf<Long>()
        val mirrorCaps = MirrorBindingLogic.MirrorParamCaps(
            hasUseMirrorMap = true,
            hasMirrorMatrix = true,
            hasMirrorMap = true,
            hasMirrorStrength = true,
        )
        val identityMatrix = FloatArray(16) { if (it % 5 == 0) 1f else 0f }
        val _ = mirrorBindingState.update(
            texture = "mirror-rt-tex",
            mirrorMatrix = identityMatrix,
            activeMirrorLocalId = 1L,
            strength = 1f,
        )

        val mirrorCache = BoundedMaterialCache<Long, FakeMaterialInstance>(maxEntries = 4) { mirrorLocalId, mi ->
            MirrorBindingLogic.applyMirrorParams(
                mirrorTexture = null,
                fallbackTexture = "white",
                mirrorMatrix = null,
                strength = mirrorBindingState.currentStrength,
                caps = mirrorCaps,
                setFloat = { name, v -> if (name == MirrorBindingLogic.PARAM_USE_MIRROR_MAP) mi.mirrorUseFlag = v },
                setMat4 = { _, _ -> },
                setTexture = { name, tex -> if (name == MirrorBindingLogic.PARAM_MIRROR_MAP) mi.boundMirrorTexture = tex },
            )
            unboundMirrors += mirrorLocalId
            retiredInstances.add(mi)
            mirrorBindingState.onMirrorRetired(mirrorLocalId)
        }

        // Insert 5 mirrors into a cap-4 cache -> oldest (id 1L, which was active) must be evicted & unbound.
        for (id in 1L..5L) {
            val _ = mirrorCache.getOrPut(id) {
                FakeMaterialInstance(
                    material = mirrorMat,
                    nativeHandle = 1000L + id,
                    boundMirrorTexture = if (id == 1L) "mirror-rt-tex" else "white",
                    mirrorUseFlag = if (id == 1L) 1f else 0f,
                )
            }
        }

        assertEquals(4, mirrorCache.size)
        assertNull(mirrorCache[1L])
        assertEquals(listOf(1L), unboundMirrors)
        assertEquals(1, retiredInstances.size)
        val evicted1 = retiredInstances.single()
        assertEquals("white", evicted1.boundMirrorTexture)
        assertEquals(0f, evicted1.mirrorUseFlag)
        assertFalse(mirrorBindingState.hasBoundMirror)
        assertNull(mirrorBindingState.activeMirrorLocalId)

        // Normal trim (aggressive = false) evicts oldest down to maxEntries / 2 = 2.
        mirrorCache.evictOldestTo(mirrorCache.maxEntries / 2)
        assertEquals(2, mirrorCache.size)
        assertEquals(3, retiredInstances.size)
        assertEquals(listOf(1L, 2L, 3L), unboundMirrors)

        // Aggressive trim (aggressive = true) evicts all remaining entries.
        mirrorCache.evictAll()
        assertEquals(0, mirrorCache.size)
        assertEquals(5, retiredInstances.size)
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), unboundMirrors)
        assertTrue(retiredInstances.all { it.boundMirrorTexture == "white" && it.mirrorUseFlag == 0f })
    }

    @Test
    fun `downgrade from STANDARD to CONSTRAINED retires mirror, two-pass, and lit-blend instances and routes mirrors to prim_lit`() {
        val primMat = FakeMaterial("prim", 1L, 2L)
        val primBlend2PassMat = FakeMaterial(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS, 3L, 4L)
        val primLitBlendMat = FakeMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND, 5L, 6L)
        val primLitBlend2PassMat = FakeMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_BLEND_2PASS, 7L, 8L)
        val primMirrorMat = FakeMaterial(RenderTierPolicy.MATERIAL_PRIM_MIRROR, 9L, 10L)

        val retired = mutableListOf<FakeMaterialInstance>()
        val standardCaps = Materials.cacheCapsFor(DeviceTier.STANDARD)
        val unlitCache = BoundedMaterialCache<UnlitMaterialKey, FakeMaterialInstance>(standardCaps.maxUnlit) { _, mi ->
            retired += mi
        }
        val litBlendCache = BoundedMaterialCache<LitMaterialKey, FakeMaterialInstance>(standardCaps.maxLitBlend) { _, mi ->
            retired += mi
        }
        val mirrorCache = BoundedMaterialCache<Long, FakeMaterialInstance>(standardCaps.maxMirror) { _, mi ->
            retired += mi
        }

        val app = FaceAppearance(
            textureId = FaceAppearance.NULL_ID,
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val idTransform = TextureTransform()
        val opaqueKey = UnlitMaterialKey.of(app, textureNative = 0L, blend = false, doubleSided = false, twoPassBlend = false)
        val twoPassUnlitKey = UnlitMaterialKey.of(app, textureNative = 0L, blend = true, doubleSided = true, twoPassBlend = true)
        val litBlendKey = LitMaterialKey.ofBlend(
            app = app,
            textureNative = 0L,
            resolved = LitMaterial.LEGACY_PRIM_PBR,
            khrBase = idTransform,
            normalNative = 0L,
            khrNormal = idTransform,
            mrNative = 0L,
            khrMr = idTransform,
            emissiveNative = 0L,
            khrEmissive = idTransform,
            twoPassBlend = false,
        )
        val litBlend2PassKey = LitMaterialKey.ofBlend(
            app = app,
            textureNative = 0L,
            resolved = LitMaterial.LEGACY_PRIM_PBR,
            khrBase = idTransform,
            normalNative = 0L,
            khrNormal = idTransform,
            mrNative = 0L,
            khrMr = idTransform,
            emissiveNative = 0L,
            khrEmissive = idTransform,
            twoPassBlend = true,
        )

        val opaqueMi = unlitCache.getOrPut(opaqueKey) { FakeMaterialInstance(primMat, 201L) }
        val twoPassUnlitMi = unlitCache.getOrPut(twoPassUnlitKey) { FakeMaterialInstance(primBlend2PassMat, 202L) }
        val litBlendMi = litBlendCache.getOrPut(litBlendKey) { FakeMaterialInstance(primLitBlendMat, 203L) }
        val litBlend2PassMi = litBlendCache.getOrPut(litBlend2PassKey) { FakeMaterialInstance(primLitBlend2PassMat, 204L) }
        val mirrorMi = mirrorCache.getOrPut(42L) { FakeMaterialInstance(primMirrorMat, 205L) }

        // On STANDARD with prim_mirror loaded, mirror prims route to prim_mirror.
        assertTrue(Materials.shouldUsePlanarMirror(DeviceTier.STANDARD, hasPrimMirror = true))

        // Downgrade to CONSTRAINED: resize caches + evict two-pass unlit blend entries.
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val constrainedCaps = Materials.cacheCapsFor(DeviceTier.CONSTRAINED)
        unlitCache.resize(constrainedCaps.maxUnlit)
        litBlendCache.resize(constrainedCaps.maxLitBlend)
        mirrorCache.resize(constrainedCaps.maxMirror)
        if (!constrainedPolicy.isMaterialEnabled(RenderTierPolicy.MATERIAL_PRIM_BLEND_2PASS)) {
            val _ = unlitCache.evictWhere { it.twoPassBlend }
        }

        // Opaque prim instance stays cached; disabled material instances are all retired.
        assertEquals(1, unlitCache.size)
        assertEquals(opaqueMi, unlitCache[opaqueKey])
        assertEquals(0, litBlendCache.size)
        assertEquals(0, mirrorCache.size)
        assertTrue(twoPassUnlitMi in retired)
        assertTrue(litBlendMi in retired)
        assertTrue(litBlend2PassMi in retired)
        assertTrue(mirrorMi in retired)
        assertFalse(opaqueMi in retired)

        // On CONSTRAINED, mirror routing falls back to faceLit / "prim_lit" even if a handle were present.
        assertFalse(Materials.shouldUsePlanarMirror(DeviceTier.CONSTRAINED, hasPrimMirror = true))
        assertFalse(Materials.shouldUsePlanarMirror(DeviceTier.STANDARD, hasPrimMirror = false))
    }

    @Test
    fun `each disabled optional Material handle stays alive while referenced and is destroyed once zero references remain`() {
        val totalDisableable = Materials.TIER_DISABLEABLE_MATERIAL_NAMES.size
        assertEquals(20, totalDisableable)
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        for (name in Materials.TIER_DISABLEABLE_MATERIAL_NAMES) {
            assertFalse("$name must be disabled on CONSTRAINED", constrainedPolicy.isMaterialEnabled(name))
        }
        // Guardrail: beacon, weather_precip, avatar_silhouette remain enabled on CONSTRAINED.
        assertTrue(constrainedPolicy.isMaterialEnabled("beacon"))
        assertTrue(constrainedPolicy.isMaterialEnabled("weather_precip"))
        assertTrue(constrainedPolicy.isMaterialEnabled("avatar_silhouette"))

        val retiredMaterials: MutableSet<FakeMaterial> = Collections.newSetFromMap(IdentityHashMap())
        val retiredInstances: MutableSet<FakeMaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
        val matByName = HashMap<String, FakeMaterial>()
        val instanceByName = HashMap<String, FakeMaterialInstance>()

        Materials.TIER_DISABLEABLE_MATERIAL_NAMES.forEachIndexed { idx, name ->
            val mat = FakeMaterial(
                name = name,
                nativeHandle = 5000L + idx,
                defaultInstanceHandle = 6000L + idx,
            )
            matByName[name] = mat
            retiredMaterials.add(mat)
            if (name != RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER) {
                val mi = FakeMaterialInstance(mat, nativeHandle = 7000L + idx)
                instanceByName[name] = mi
                retiredInstances.add(mi)
            }
        }

        // probe_ggx_prefilter tests defaultInstance active-binding guard (quadEntity).
        val probeMat = matByName.getValue(RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER)
        val activeHandles = HashSet<Long>().apply {
            add(probeMat.defaultInstanceHandle)
            for (mi in instanceByName.values) add(mi.nativeHandle)
        }

        val destroyedMaterials = mutableListOf<String>()
        fun runReclaimPass(): Int {
            val _ = MaterialRetirementLogic.reclaimUnused(
                retired = retiredInstances,
                activeNativeObjects = activeHandles,
                nativeObjectOf = { it.nativeHandle },
                onDestroy = { mi ->
                    mi.nativeHandle = 0L
                    true
                },
            )
            return MaterialRetirementLogic.reclaimUnusedMaterials(
                retiredMaterials = retiredMaterials,
                activeNativeObjects = activeHandles,
                liveAndRetiredInstances = retiredInstances,
                materialNativeObjectOf = { it.nativeHandle },
                defaultInstanceNativeObjectOf = { it.defaultInstanceHandle },
                instanceNativeObjectOf = { it.nativeHandle },
                materialOfInstance = { it.material },
                onDestroy = { mat ->
                    mat.nativeHandle = 0L
                    destroyedMaterials += mat.name
                    true
                },
            )
        }

        // Pass 1: every tier-disableable material still has either an active MaterialInstance or an active defaultInstance.
        assertEquals(0, runReclaimPass())
        assertEquals(totalDisableable, retiredMaterials.size)
        assertTrue(destroyedMaterials.isEmpty())

        // Pass 2: detach 4 materials (aurora_sky, god_rays, water_lit, probe_ggx_prefilter) -> only those 4 destroy.
        val singleOwnerNames = listOf(
            RenderTierPolicy.MATERIAL_AURORA_SKY,
            RenderTierPolicy.MATERIAL_GOD_RAYS,
            RenderTierPolicy.MATERIAL_WATER_LIT,
            RenderTierPolicy.MATERIAL_PROBE_GGX_PREFILTER,
        )
        for (name in singleOwnerNames) {
            instanceByName[name]?.let { activeHandles.remove(it.nativeHandle) }
        }
        activeHandles.remove(probeMat.defaultInstanceHandle)

        val remainingAfterSingleOwners = totalDisableable - singleOwnerNames.size
        assertEquals(singleOwnerNames.size, runReclaimPass())
        assertEquals(remainingAfterSingleOwners, retiredMaterials.size)
        assertEquals(singleOwnerNames.toSet(), destroyedMaterials.toSet())

        // Pass 3: detach the remaining shared-cache materials -> all tier-disableable materials are now destroyed.
        activeHandles.clear()
        assertEquals(remainingAfterSingleOwners, runReclaimPass())
        assertEquals(0, retiredMaterials.size)
        assertEquals(0, retiredInstances.size)
        assertEquals(Materials.TIER_DISABLEABLE_MATERIAL_NAMES.toSet(), destroyedMaterials.toSet())
    }

    @Test
    fun `CONSTRAINED downgrade resolves all disabled instanced tint materials including extended PBR and FL2 variants and reclaims them once unreferenced`() {
        val constrainedPolicy = RenderTierPolicy.forTier(DeviceTier.CONSTRAINED)
        val disabledNames = Materials.TIER_DISABLEABLE_MATERIAL_NAMES
            .filterNot(constrainedPolicy::isMaterialEnabled)
            .toSet()

        val disabledInstancedNames = resolveDisabledInstancedTintMaterialNames(disabledNames)
        val expectedInstancedNames = setOf(
            Materials.MATERIAL_PRIM_BLEND_2PASS_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_BLEND_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_BLEND_2PASS_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
            MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_INSTANCED,
            Materials.MATERIAL_PRIM_LIT_EXT_PROBE_MASK_INSTANCED,
        )
        assertEquals(13, disabledInstancedNames.size)
        assertEquals(expectedInstancedNames, disabledInstancedNames)

        // Non-downgraded tiers disable nothing, and individual extended PBR base names include their projector, FL2, and FL3 instanced variants.
        assertTrue(resolveDisabledInstancedTintMaterialNames(emptySet()).isEmpty())
        assertEquals(
            setOf(
                Materials.MATERIAL_PRIM_LIT_EXT_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_PROJ_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL3_INSTANCED,
            ),
            resolveDisabledInstancedTintMaterialNames(setOf(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT)),
        )
        assertEquals(
            setOf(
                Materials.MATERIAL_PRIM_LIT_EXT_MASK_INSTANCED,
                Materials.MATERIAL_PRIM_LIT_EXT_PROJ_MASK_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
                MATERIAL_PRIM_LIT_EXT_FL3_MASK_INSTANCED,
            ),
            resolveDisabledInstancedTintMaterialNames(setOf(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_MASK)),
        )

        val retiredMaterials: MutableSet<FakeMaterial> = Collections.newSetFromMap(IdentityHashMap())
        val retiredInstances: MutableSet<FakeMaterialInstance> = Collections.newSetFromMap(IdentityHashMap())
        val activeHandles = HashSet<Long>()

        disabledInstancedNames.forEachIndexed { idx, name ->
            val mat = FakeMaterial(
                name = name,
                nativeHandle = 8000L + idx,
                defaultInstanceHandle = 8100L + idx,
            )
            val mi = FakeMaterialInstance(mat, nativeHandle = 8200L + idx)
            val _ = retiredMaterials.add(mat)
            val _ = retiredInstances.add(mi)
            val _ = activeHandles.add(mi.nativeHandle)
        }

        val destroyedMaterials = mutableListOf<String>()
        fun runReclaimPass(): Int {
            val _ = MaterialRetirementLogic.reclaimUnused(
                retired = retiredInstances,
                activeNativeObjects = activeHandles,
                nativeObjectOf = { it.nativeHandle },
                onDestroy = { mi ->
                    mi.nativeHandle = 0L
                    true
                },
            )
            return MaterialRetirementLogic.reclaimUnusedMaterials(
                retiredMaterials = retiredMaterials,
                activeNativeObjects = activeHandles,
                liveAndRetiredInstances = retiredInstances,
                materialNativeObjectOf = { it.nativeHandle },
                defaultInstanceNativeObjectOf = { it.defaultInstanceHandle },
                instanceNativeObjectOf = { it.nativeHandle },
                materialOfInstance = { it.material },
                onDestroy = { mat ->
                    mat.nativeHandle = 0L
                    destroyedMaterials += mat.name
                    true
                },
            )
        }

        // While instanced MaterialInstances remain bound on the downgrade frame, none of the disabled Materials are destroyed.
        assertEquals(0, runReclaimPass())
        assertEquals(expectedInstancedNames.size, retiredMaterials.size)
        assertTrue(destroyedMaterials.isEmpty())

        // Once zero live or retired MaterialInstances reference them, all disabled Materials are destroyed.
        activeHandles.clear()
        assertEquals(expectedInstancedNames.size, runReclaimPass())
        assertEquals(0, retiredMaterials.size)
        assertEquals(0, retiredInstances.size)
        assertEquals(expectedInstancedNames, destroyedMaterials.toSet())
    }

    @Test
    fun `MaterialVariantWarmupCoordinator cancelMaterials cancels only disabled warmups and preserves future warmups`() {
        val coordinator = MaterialVariantWarmupCoordinator()
        val pendingCallbacks = LinkedHashMap<String, Runnable>()
        val cancelledNames = mutableListOf<String>()
        val completedEvents = mutableListOf<Pair<Int, Int>>()

        for (name in listOf("prim_lit", "beacon", RenderTierPolicy.MATERIAL_PRIM_MIRROR, RenderTierPolicy.MATERIAL_AURORA_SKY)) {
            assertTrue(
                coordinator.schedule(
                    name = name,
                    variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(name),
                    cancelAction = { runnable ->
                        val removedKey = pendingCallbacks.entries.firstOrNull { it.value === runnable }?.key
                        if (removedKey != null) cancelledNames += removedKey
                    },
                    enqueueCompile = { _, callback -> pendingCallbacks[name] = callback },
                    onCompleted = { done, total -> completedEvents += done to total },
                ),
            )
        }

        val cancelledCount = coordinator.cancelMaterials(
            setOf(RenderTierPolicy.MATERIAL_PRIM_MIRROR, RenderTierPolicy.MATERIAL_AURORA_SKY),
        )
        assertEquals(2, cancelledCount)
        assertEquals(setOf(RenderTierPolicy.MATERIAL_PRIM_MIRROR, RenderTierPolicy.MATERIAL_AURORA_SKY), cancelledNames.toSet())
        assertFalse(coordinator.isCancelled)

        // Late-firing callbacks for cancelled materials must be ignored.
        pendingCallbacks.getValue(RenderTierPolicy.MATERIAL_PRIM_MIRROR).run()
        pendingCallbacks.getValue(RenderTierPolicy.MATERIAL_AURORA_SKY).run()
        assertEquals(0, coordinator.completedCount)

        // Enabled materials still complete normally.
        pendingCallbacks.getValue("prim_lit").run()
        pendingCallbacks.getValue("beacon").run()
        assertEquals(2, coordinator.completedCount)

        // After upgrade back to STANDARD, scheduling warmup for a previously cancelled material still works.
        var rewarmedCallback: Runnable? = null
        assertTrue(
            coordinator.schedule(
                name = RenderTierPolicy.MATERIAL_PRIM_MIRROR,
                variantMask = MaterialVariantWarmupCoordinator.variantMaskFor(RenderTierPolicy.MATERIAL_PRIM_MIRROR),
                enqueueCompile = { _, cb -> rewarmedCallback = cb },
            ),
        )
        rewarmedCallback!!.run()
        assertEquals(3, coordinator.completedCount)
    }

    @Test
    fun `single-owner optional material state transitions cleanly across STANDARD to CONSTRAINED to STANDARD`() {
        // 1. WaterShadowSwitchState (used by WaterMaterialDriver across region water and WaterPrimRenderer):
        val regionWaterState = WaterShadowSwitchState(hasLitMaterial = true)
        val primWaterState = WaterShadowSwitchState(hasLitMaterial = true)

        // STANDARD: shadows enabled -> water_lit active.
        val regionEnable = regionWaterState.updateShadowPreference(requestedShadows = true, isUnderwater = false)
        val primEnable = primWaterState.updateShadowPreference(requestedShadows = true, isUnderwater = false)
        assertTrue(regionEnable.changed && regionEnable.useLitWater && regionEnable.receiveShadows)
        assertTrue(primEnable.changed && primEnable.useLitWater && primEnable.receiveShadows)

        // Downgrade to CONSTRAINED: water_lit detached -> falls back to unlit water.mat with receiveShadows = false.
        val regionDetach = regionWaterState.updateLitMaterialAvailability(hasLitMaterial = false, isUnderwater = false)
        val primDetach = primWaterState.updateLitMaterialAvailability(hasLitMaterial = false, isUnderwater = false)
        assertTrue(regionDetach.changed)
        assertFalse(regionDetach.useLitWater)
        assertFalse(regionDetach.receiveShadows)
        assertTrue(primDetach.changed)
        assertFalse(primDetach.useLitWater)
        assertFalse(primDetach.receiveShadows)

        // Upgrade back to STANDARD: water_lit reattached -> automatically restores lit water with shadows.
        val regionReattach = regionWaterState.updateLitMaterialAvailability(hasLitMaterial = true, isUnderwater = false)
        val primReattach = primWaterState.updateLitMaterialAvailability(hasLitMaterial = true, isUnderwater = false)
        assertTrue(regionReattach.changed && regionReattach.useLitWater && regionReattach.receiveShadows)
        assertTrue(primReattach.changed && primReattach.useLitWater && primReattach.receiveShadows)

        // 2. Missing-materials upgrade delta after all 8 optional shaders are unloaded on CONSTRAINED:
        val remainingLoadedOnConstrained = setOf("beacon", "weather_precip", "avatar_silhouette")
        val missingOnUpgrade = RenderTierPolicy.forTier(DeviceTier.STANDARD).missingEnabledMaterials(
            candidateNames = Materials.TIER_STAGEABLE_MATERIAL_NAMES,
            loadedNames = remainingLoadedOnConstrained,
        )
        assertEquals(Materials.TIER_DISABLEABLE_MATERIAL_NAMES.toSet(), missingOnUpgrade.toSet())
    }
}
