package app.linkpoint.viewer.world

import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.Vec3
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Collections
import java.util.IdentityHashMap

/**
 * Behavioral unit tests for static batch [MaterialInstance] clone lifecycle management across
 * texture binding / rebinding ([StaticBatchMaterialLifecycleLogic], [TextureBindingIndexLogic],
 * [TextureRebindLogic]), local reflection probe unbinding ([LocalBoxProbeBindingLogic],
 * [LocalBoxProbeBucketCoordinator]), and retired parent material reclamation
 * ([MaterialRetirementLogic]).
 */
class StaticBatchMaterialLifecycleTest {

    private class FakeTexture(val label: String)

    private class FakeMaterial(
        val name: String,
        var nativeHandle: Long,
        val defaultInstanceHandle: Long,
        val hasBoxProbeParams: Boolean = true,
    ) {
        var destroyed: Boolean = false
    }

    private class FakeMaterialInstance(
        val label: String,
        val material: FakeMaterial,
        var nativeHandle: Long,
    ) {
        val textures = LinkedHashMap<String, FakeTexture>()
        val floats = LinkedHashMap<String, Float>()
        var destroyed: Boolean = false

        fun duplicateAs(cloneLabel: String, cloneHandle: Long): FakeMaterialInstance = FakeMaterialInstance(cloneLabel, material, cloneHandle).also { dup ->
            dup.textures.putAll(this.textures)
            dup.floats.putAll(this.floats)
        }
    }

    private enum class TestCacheKind {
        UNLIT,
        LIT,
        STATIC_BATCH_LIT,
        STATIC_BATCH_UNLIT,
        ;

        val isStaticBatch: Boolean
            get() = this == STATIC_BATCH_LIT || this == STATIC_BATCH_UNLIT

        val isLitMaterial: Boolean
            get() = this != UNLIT && this != STATIC_BATCH_UNLIT
    }

    private data class TestSlot(
        val instance: FakeMaterialInstance,
        val cacheKind: TestCacheKind,
        val cacheKey: String?,
        val textureParam: String,
        val useFlagParam: String?,
    )

    private fun <T> identitySet(): MutableSet<T> = Collections.newSetFromMap(IdentityHashMap())

    @Test
    fun `duplicateAndRegister copies texture bindings and probe bucket, and onBeforeDestroyTexture rebinds clone on promotion and eviction without LRU eviction`() {
        val textureBindings = IdentityHashMap<FakeTexture, ArrayList<TestSlot>>()
        val instanceTextures = IdentityHashMap<FakeMaterialInstance, ArrayList<FakeTexture>>()
        val localBoxProbeBuckets = LocalBoxProbeBucketCoordinator<FakeMaterialInstance, FakeTexture>()
        val staticBatchLit = identitySet<FakeMaterialInstance>()
        val staticBatchUnlit = identitySet<FakeMaterialInstance>()
        val staticBatchUnlitBlend = identitySet<FakeMaterialInstance>()

        val white = FakeTexture("white")
        val previewBase = FakeTexture("base_preview")
        val fullBase = FakeTexture("base_full")
        val normalTex = FakeTexture("normal_rg8")
        val normalFullTex = FakeTexture("normal_full_rg8")

        val litMat = FakeMaterial("prim_lit", nativeHandle = 10L, defaultInstanceHandle = 11L)
        val template = FakeMaterialInstance("template_lit", litMat, nativeHandle = 100L)
        template.textures["uTexture"] = previewBase
        template.floats["uUseTexture"] = 1f
        template.textures["uNormalMap"] = normalTex
        template.floats["uUseNormalMap"] = 2f

        val lruCache = LinkedHashMap<String, FakeMaterialInstance>()
        lruCache["lit_key_1"] = template

        TextureBindingIndexLogic.addBinding(
            textureBindings,
            instanceTextures,
            previewBase,
            template,
            TestSlot(template, TestCacheKind.LIT, "lit_key_1", "uTexture", "uUseTexture"),
        )
        TextureBindingIndexLogic.addBinding(
            textureBindings,
            instanceTextures,
            normalTex,
            template,
            TestSlot(template, TestCacheKind.LIT, "lit_key_1", "uNormalMap", "uUseNormalMap"),
        )
        localBoxProbeBuckets.register(42L, template)

        var appliedLitProbeId = -1L
        val clone = StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
            template = template,
            isLit = true,
            hasWaterFog = false,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            duplicate = { it.duplicateAs("static_batch_clone", 200L) },
            enableInstanceColors = { it.floats["uUseInstanceColors"] = 1f },
            instanceOf = { it.instance },
            cloneSlot = { slot, target ->
                TestSlot(target, TestCacheKind.STATIC_BATCH_LIT, null, slot.textureParam, slot.useFlagParam)
            },
            onRegisteredLit = { _, probeId -> appliedLitProbeId = probeId },
            onRegisteredUnlit = { _, _ -> error("Lit clone should not invoke unlit callback") },
        )

        assertEquals(1f, clone.floats["uUseInstanceColors"])
        assertTrue(clone in staticBatchLit)
        assertEquals(42L, appliedLitProbeId)
        assertEquals(42L, localBoxProbeBuckets.probeIdFor(clone))
        assertEquals(2, textureBindings[previewBase]?.size)
        assertEquals(2, textureBindings[normalTex]?.size)
        assertEquals(2, instanceTextures[clone]?.size)

        // 1) Texture promotion: previewBase -> fullBase (requires shader sRGB decode -> flag 2f)
        val retiredFromLru = mutableListOf<FakeMaterialInstance>()
        val promoSlots = TextureBindingIndexLogic.removeTexture(textureBindings, instanceTextures, previewBase) { it.instance }
        val promoRebound = TextureRebindLogic.rebindSlots(
            slots = promoSlots,
            hasReplacement = true,
            instanceOf = { it.instance },
            isInstanceAlive = { !it.destroyed && it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.textures[slot.textureParam] = fullBase
                val flag = TextureRebindLogic.resolveRebindUseFlag(
                    hasReplacement = true,
                    isLitMaterial = slot.cacheKind.isLitMaterial,
                    useFlagParam = slot.useFlagParam,
                    replacementRequiresShaderSrgbDecode = true,
                )
                if (flag != null && slot.useFlagParam != null) {
                    slot.instance.floats[slot.useFlagParam] = flag
                }
            },
            trackReplacement = { slot ->
                TextureBindingIndexLogic.addBinding(textureBindings, instanceTextures, fullBase, slot.instance, slot)
            },
            retireSlot = { slot ->
                if (!slot.cacheKind.isStaticBatch && slot.cacheKey != null) {
                    if (lruCache.remove(slot.cacheKey) === slot.instance) {
                        val _ = retiredFromLru.add(slot.instance)
                    }
                }
            },
        )

        assertEquals(2, promoRebound)
        assertSame(fullBase, clone.textures["uTexture"])
        assertEquals(2f, clone.floats["uUseTexture"])
        assertEquals("Only template should be evicted from LRU cache, never the static batch clone", listOf(template), retiredFromLru)
        assertTrue("Clone must remain in staticBatchLit after texture promotion", clone in staticBatchLit)
        assertEquals("Replacement texture must be re-tracked for both template and clone", 2, textureBindings[fullBase]?.size)
        assertTrue(instanceTextures[clone]?.any { it === fullBase } == true)

        // 2) Normal map replacement with RG8 flag
        val normalSlots = TextureBindingIndexLogic.removeTexture(textureBindings, instanceTextures, normalTex) { it.instance }
        val _ = TextureRebindLogic.rebindSlots(
            slots = normalSlots,
            hasReplacement = true,
            instanceOf = { it.instance },
            isInstanceAlive = { !it.destroyed && it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.textures[slot.textureParam] = normalFullTex
                val flag = TextureRebindLogic.resolveRebindUseFlag(
                    hasReplacement = true,
                    isLitMaterial = slot.cacheKind.isLitMaterial,
                    useFlagParam = slot.useFlagParam,
                    replacementRequiresShaderSrgbDecode = false,
                    replacementIsRg8 = true,
                )
                if (flag != null && slot.useFlagParam != null) {
                    slot.instance.floats[slot.useFlagParam] = flag
                }
            },
            trackReplacement = { slot ->
                TextureBindingIndexLogic.addBinding(textureBindings, instanceTextures, normalFullTex, slot.instance, slot)
            },
            retireSlot = {},
        )
        assertSame(normalFullTex, clone.textures["uNormalMap"])
        assertEquals(2f, clone.floats["uUseNormalMap"])

        // 3) Texture eviction: fullBase -> null (rebinds clone to white placeholder and uUseTexture = 0f)
        val evictSlots = TextureBindingIndexLogic.removeTexture(textureBindings, instanceTextures, fullBase) { it.instance }
        val evictRebound = TextureRebindLogic.rebindSlots(
            slots = evictSlots,
            hasReplacement = false,
            instanceOf = { it.instance },
            isInstanceAlive = { !it.destroyed && it.nativeHandle != 0L },
            rebindSlot = { slot ->
                slot.instance.textures[slot.textureParam] = white
                val flag = TextureRebindLogic.resolveRebindUseFlag(
                    hasReplacement = false,
                    isLitMaterial = slot.cacheKind.isLitMaterial,
                    useFlagParam = slot.useFlagParam,
                    replacementRequiresShaderSrgbDecode = false,
                )
                if (flag != null && slot.useFlagParam != null) {
                    slot.instance.floats[slot.useFlagParam] = flag
                }
            },
            trackReplacement = { error("Eviction must not re-track placeholder") },
            retireSlot = { slot ->
                if (!slot.cacheKind.isStaticBatch && slot.cacheKey != null) {
                    val _ = lruCache.remove(slot.cacheKey)
                }
            },
        )

        assertEquals(2, evictRebound)
        assertSame(white, clone.textures["uTexture"])
        assertEquals(0f, clone.floats["uUseTexture"])
        assertFalse(textureBindings.containsKey(fullBase))
        assertEquals("Only normalFullTex should remain tracked for clone", 1, instanceTextures[clone]?.size)
        assertSame(normalFullTex, instanceTextures[clone]?.single())
    }

    @Test
    fun `unregisterStaticBatchInstance removes clone from textureBindings, instanceTextures, localBoxProbeBuckets, and static batch sets`() {
        val textureBindings = IdentityHashMap<FakeTexture, ArrayList<TestSlot>>()
        val instanceTextures = IdentityHashMap<FakeMaterialInstance, ArrayList<FakeTexture>>()
        val localBoxProbeBuckets = LocalBoxProbeBucketCoordinator<FakeMaterialInstance, FakeTexture>()
        val staticBatchLit = identitySet<FakeMaterialInstance>()
        val staticBatchUnlit = identitySet<FakeMaterialInstance>()
        val staticBatchUnlitBlend = identitySet<FakeMaterialInstance>()

        val sharedTex = FakeTexture("shared_albedo")
        val litMat = FakeMaterial("prim_lit", nativeHandle = 10L, defaultInstanceHandle = 11L)
        val unlitBlendMat = FakeMaterial("prim_blend", nativeHandle = 20L, defaultInstanceHandle = 21L)

        val litTemplate = FakeMaterialInstance("lit_template", litMat, nativeHandle = 100L)
        val unlitTemplate = FakeMaterialInstance("unlit_template", unlitBlendMat, nativeHandle = 101L)

        // Bind sharedTex to two slots on litTemplate and one slot on unlitTemplate.
        TextureBindingIndexLogic.addBinding(
            textureBindings,
            instanceTextures,
            sharedTex,
            litTemplate,
            TestSlot(litTemplate, TestCacheKind.LIT, "lit_k", "uTexture", "uUseTexture"),
        )
        TextureBindingIndexLogic.addBinding(
            textureBindings,
            instanceTextures,
            sharedTex,
            litTemplate,
            TestSlot(litTemplate, TestCacheKind.LIT, "lit_k", "uEmissiveMap", "uUseEmissiveMap"),
        )
        TextureBindingIndexLogic.addBinding(
            textureBindings,
            instanceTextures,
            sharedTex,
            unlitTemplate,
            TestSlot(unlitTemplate, TestCacheKind.UNLIT, "unlit_k", "uTexture", "uUseTexture"),
        )
        localBoxProbeBuckets.register(7L, litTemplate)

        val litClone = StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
            template = litTemplate,
            isLit = true,
            hasWaterFog = false,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            duplicate = { it.duplicateAs("lit_clone", 200L) },
            enableInstanceColors = { it.floats["uUseInstanceColors"] = 1f },
            instanceOf = { it.instance },
            cloneSlot = { slot, target ->
                TestSlot(target, TestCacheKind.STATIC_BATCH_LIT, null, slot.textureParam, slot.useFlagParam)
            },
            onRegisteredLit = { _, _ -> },
            onRegisteredUnlit = { _, _ -> },
        )

        var unlitWaterFogRegistered = false
        val unlitClone = StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
            template = unlitTemplate,
            isLit = false,
            hasWaterFog = true,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            duplicate = { it.duplicateAs("unlit_clone", 201L) },
            enableInstanceColors = { it.floats["uUseInstanceColors"] = 1f },
            instanceOf = { it.instance },
            cloneSlot = { slot, target ->
                TestSlot(target, TestCacheKind.STATIC_BATCH_UNLIT, null, slot.textureParam, slot.useFlagParam)
            },
            onRegisteredLit = { _, _ -> },
            onRegisteredUnlit = { _, waterFog -> unlitWaterFogRegistered = waterFog },
        )

        assertTrue(unlitWaterFogRegistered)
        assertEquals(6, textureBindings[sharedTex]?.size)
        assertEquals(2, localBoxProbeBuckets.bucketSize(7L))
        assertTrue(litClone in staticBatchLit)
        assertTrue(unlitClone in staticBatchUnlit)
        assertTrue(unlitClone in staticBatchUnlitBlend)

        val shadowScopeRetired = mutableListOf<FakeMaterialInstance>()
        StaticBatchMaterialLifecycleLogic.unregister(
            instance = litClone,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            instanceOf = { it.instance },
            onUnregistered = { val _ = shadowScopeRetired.add(it) },
        )
        StaticBatchMaterialLifecycleLogic.unregister(
            instance = unlitClone,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            instanceOf = { it.instance },
            onUnregistered = { val _ = shadowScopeRetired.add(it) },
        )

        assertFalse(litClone in staticBatchLit)
        assertFalse(unlitClone in staticBatchUnlit)
        assertFalse(unlitClone in staticBatchUnlitBlend)
        assertNull(instanceTextures[litClone])
        assertNull(instanceTextures[unlitClone])
        assertNull(localBoxProbeBuckets.probeIdFor(litClone))
        assertEquals("Template probe bucket membership must remain intact", 1, localBoxProbeBuckets.bucketSize(7L))
        assertEquals("Template texture bindings must remain intact", 3, textureBindings[sharedTex]?.size)
        assertTrue(textureBindings[sharedTex]!!.none { it.instance === litClone || it.instance === unlitClone })
        assertEquals(listOf(litClone, unlitClone), shadowScopeRetired)
    }

    @Test
    fun `unbindLocalBoxProbeToWhiteCubemap and unbindLocalBoxProbeIfRetiring reset uLocalProbeMap and uLocalProbeWeight on staticBatchLitInstances`() {
        val whiteCubemap = FakeTexture("white_cubemap")
        val probeCubemap = FakeTexture("local_probe_cubemap")
        val litMat = FakeMaterial("prim_lit", nativeHandle = 10L, defaultInstanceHandle = 11L, hasBoxProbeParams = true)

        val cachedLit = FakeMaterialInstance("cached_lit", litMat, nativeHandle = 100L)
        val staticBatchBucketed = FakeMaterialInstance("static_batch_bucketed", litMat, nativeHandle = 200L)
        val staticBatchUnbucketed = FakeMaterialInstance("static_batch_unbucketed", litMat, nativeHandle = 201L)
        val staticBatchLitInstances = identitySet<FakeMaterialInstance>().apply {
            val _ = add(staticBatchBucketed)
            val _ = add(staticBatchUnbucketed)
        }

        val caps = LocalBoxProbeBindingLogic.BoxProbeParamCaps.resolve { true }
        val uniforms = LocalBoxProbeBindingLogic.BoxProbeUniforms.fromTransform(
            center = Vec3(10f, 20f, 5f),
            rotation = Quat(0f, 0f, 0f, 1f),
            halfExtents = Vec3(8f, 8f, 4f),
            maxMipLevel = 4f,
            iblIntensity = 1f,
            weight = 0.85f,
        )

        // --- Case 1: unbindLocalBoxProbeToWhiteCubemap (unbindAllInstancesToFallback) ---
        cachedLit.textures[LocalBoxProbeBindingLogic.PARAM_MAP] = probeCubemap
        cachedLit.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT] = 0.85f
        staticBatchBucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP] = probeCubemap
        staticBatchBucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT] = 0.85f
        staticBatchUnbucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP] = probeCubemap
        staticBatchUnbucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT] = 0.85f

        val unboundAll = LocalBoxProbeBindingLogic.unbindAllInstancesToFallback(
            activeInstances = sequence {
                yield(cachedLit)
                yieldAll(staticBatchLitInstances)
            }.asIterable(),
            retiredInstances = emptyList(),
            fallbackCubemap = whiteCubemap,
            isInstanceAlive = { !it.destroyed && it.nativeHandle != 0L },
            capsFor = { caps },
            setFloat = { mi, name, value -> mi.floats[name] = value },
            setCubemap = { mi, name, tex -> mi.textures[name] = tex },
        )

        assertEquals(3, unboundAll)
        assertSame(whiteCubemap, staticBatchBucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, staticBatchBucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT])
        assertSame(whiteCubemap, staticBatchUnbucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, staticBatchUnbucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT])

        // --- Case 2: unbindLocalBoxProbeIfRetiring (unbindRetiringProbeInstances) ---
        val buckets = LocalBoxProbeBucketCoordinator<FakeMaterialInstance, FakeTexture>()
        buckets.register(99L, cachedLit)
        buckets.register(99L, staticBatchBucketed)
        val _ = buckets.updateProbe(
            probeLocalId = 99L,
            texture = probeCubemap,
            uniforms = uniforms,
            isInstanceAlive = { !it.destroyed && it.nativeHandle != 0L },
            applyToInstance = { mi, tex, uni, _ ->
                mi.textures[LocalBoxProbeBindingLogic.PARAM_MAP] = tex ?: whiteCubemap
                mi.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT] = uni?.weight ?: 0f
            },
        )
        // Simulate unbucketed static batch clone still holding probeCubemap
        staticBatchUnbucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP] = probeCubemap
        staticBatchUnbucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT] = 0.85f

        val unboundRetiring = LocalBoxProbeBindingLogic.unbindRetiringProbeInstances(
            retiringTextures = listOf(probeCubemap),
            bucketCoordinator = buckets,
            forEachRetired = { action ->
                for (mi in staticBatchLitInstances) {
                    action(mi)
                }
            },
            fallbackCubemap = whiteCubemap,
            isInstanceAlive = { !it.destroyed && it.nativeHandle != 0L },
            capsFor = { caps },
            setFloat = { mi, name, value -> mi.floats[name] = value },
            setCubemap = { mi, name, tex -> mi.textures[name] = tex },
        )

        assertTrue(unboundRetiring >= 3)
        assertSame(whiteCubemap, cachedLit.textures[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, cachedLit.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT])
        assertSame(whiteCubemap, staticBatchBucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, staticBatchBucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT])
        assertSame(whiteCubemap, staticBatchUnbucketed.textures[LocalBoxProbeBindingLogic.PARAM_MAP])
        assertEquals(0f, staticBatchUnbucketed.floats[LocalBoxProbeBindingLogic.PARAM_WEIGHT])
    }

    @Test
    fun `reclaimUnusedRetired keeps retired parent Material alive while static batch lit or unlit clone exists and reclaims after unregistration`() {
        val retiredLitMat = FakeMaterial("prim_lit_old", nativeHandle = 10L, defaultInstanceHandle = 11L)
        val retiredUnlitBlendMat = FakeMaterial("prim_blend_2pass_old", nativeHandle = 20L, defaultInstanceHandle = 21L)
        val retiredMaterials = identitySet<FakeMaterial>().apply {
            val _ = add(retiredLitMat)
            val _ = add(retiredUnlitBlendMat)
        }

        val textureBindings = IdentityHashMap<FakeTexture, ArrayList<TestSlot>>()
        val instanceTextures = IdentityHashMap<FakeMaterialInstance, ArrayList<FakeTexture>>()
        val localBoxProbeBuckets = LocalBoxProbeBucketCoordinator<FakeMaterialInstance, FakeTexture>()
        val staticBatchLit = identitySet<FakeMaterialInstance>()
        val staticBatchUnlit = identitySet<FakeMaterialInstance>()
        val staticBatchUnlitBlend = identitySet<FakeMaterialInstance>()

        val litTemplate = FakeMaterialInstance("lit_template", retiredLitMat, nativeHandle = 100L)
        val unlitTemplate = FakeMaterialInstance("unlit_template", retiredUnlitBlendMat, nativeHandle = 101L)

        val litClone = StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
            template = litTemplate,
            isLit = true,
            hasWaterFog = false,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            duplicate = { it.duplicateAs("lit_clone", 200L) },
            enableInstanceColors = { it.floats["uUseInstanceColors"] = 1f },
            instanceOf = { it.instance },
            cloneSlot = { slot, target -> slot.copy(instance = target, cacheKind = TestCacheKind.STATIC_BATCH_LIT, cacheKey = null) },
            onRegisteredLit = { _, _ -> },
            onRegisteredUnlit = { _, _ -> },
        )
        val unlitClone = StaticBatchMaterialLifecycleLogic.duplicateAndRegister(
            template = unlitTemplate,
            isLit = false,
            hasWaterFog = true,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            duplicate = { it.duplicateAs("unlit_clone", 201L) },
            enableInstanceColors = { it.floats["uUseInstanceColors"] = 1f },
            instanceOf = { it.instance },
            cloneSlot = { slot, target -> slot.copy(instance = target, cacheKind = TestCacheKind.STATIC_BATCH_UNLIT, cacheKey = null) },
            onRegisteredLit = { _, _ -> },
            onRegisteredUnlit = { _, _ -> },
        )

        // Templates have already been evicted and destroyed; only the static batch clones remain live.
        litTemplate.destroyed = true
        unlitTemplate.destroyed = true

        fun runMaterialReclamation(activeNativeObjects: Set<Long>): Int {
            val allKnownInstances = ArrayList<FakeMaterialInstance>(staticBatchLit.size + staticBatchUnlit.size)
            val _ = allKnownInstances.addAll(staticBatchLit)
            val _ = allKnownInstances.addAll(staticBatchUnlit)
            return MaterialRetirementLogic.reclaimUnusedMaterials(
                retiredMaterials = retiredMaterials,
                activeNativeObjects = activeNativeObjects,
                liveAndRetiredInstances = allKnownInstances,
                materialNativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
                defaultInstanceNativeObjectOf = { it.defaultInstanceHandle },
                instanceNativeObjectOf = { if (it.destroyed) 0L else it.nativeHandle },
                materialOfInstance = { it.material },
                onDestroy = { mat ->
                    mat.destroyed = true
                    true
                },
            )
        }

        // Pass 1: Both clones are live -> neither retired parent material may be destroyed.
        val reclaimedPass1 = runMaterialReclamation(setOf(litClone.nativeHandle, unlitClone.nativeHandle))
        assertEquals(0, reclaimedPass1)
        assertFalse("Retired lit parent material must stay alive while lit clone is registered", retiredLitMat.destroyed)
        assertFalse("Retired unlit parent material must stay alive while unlit clone is registered", retiredUnlitBlendMat.destroyed)
        assertEquals(2, retiredMaterials.size)

        // Pass 2: Unregister and destroy lit clone only -> only retiredLitMat is reclaimed.
        StaticBatchMaterialLifecycleLogic.unregister(
            instance = litClone,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            instanceOf = { it.instance },
        )
        litClone.destroyed = true

        val reclaimedPass2 = runMaterialReclamation(setOf(unlitClone.nativeHandle))
        assertEquals(1, reclaimedPass2)
        assertTrue("Retired lit parent material must be reclaimed once lit clone is unregistered", retiredLitMat.destroyed)
        assertFalse("Retired unlit parent material must still stay alive", retiredUnlitBlendMat.destroyed)

        // Pass 3: Unregister and destroy unlit clone -> retiredUnlitBlendMat is reclaimed.
        StaticBatchMaterialLifecycleLogic.unregister(
            instance = unlitClone,
            textureBindings = textureBindings,
            instanceTextures = instanceTextures,
            localBoxProbeBuckets = localBoxProbeBuckets,
            staticBatchLitInstances = staticBatchLit,
            staticBatchUnlitInstances = staticBatchUnlit,
            staticBatchUnlitBlendInstances = staticBatchUnlitBlend,
            instanceOf = { it.instance },
        )
        unlitClone.destroyed = true

        val reclaimedPass3 = runMaterialReclamation(emptySet())
        assertEquals(1, reclaimedPass3)
        assertTrue("Retired unlit parent material must be reclaimed once unlit clone is unregistered", retiredUnlitBlendMat.destroyed)
        assertTrue(retiredMaterials.isEmpty())
    }
}
