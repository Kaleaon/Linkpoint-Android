package app.linkpoint.viewer.world

import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * Behavioral unit tests for two-pass translucent materials (`prim_lit_blend_2pass`,
 * `prim_blend_2pass`), Battery Saver / `BudgetTier.CONSERVE` single-pass fallback,
 * blend shader path recognition, and mixed-face renderable splitting via
 * [WorldRenderOptimization.resolveSplitRenderablePlan] and
 * [WorldRenderOptimization.SplitRenderableLifecycle].
 */
class TwoPassBlendAndSplitRenderableTest {

    private fun materialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun expandedMat(name: String): String {
        val dir = materialsDir()
        val file = File(dir, name)
        assertTrue("$name missing under $dir", file.isFile)
        return MatFileParser.expandIncludes(file.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun `two-pass blend mat sources declare twoPassesTwoSides doubleSided true and preserve water fog`() {
        val litSrc = expandedMat("prim_lit_blend_2pass.mat")
        val litParsed = MatFileParser.parse(litSrc)
        assertEquals("prim_lit_blend_2pass", litParsed.name)
        assertEquals("lit", litParsed.shadingModel)
        assertEquals("transparent", litParsed.blending)
        assertEquals("twoPassesTwoSides", litParsed.transparency)
        assertTrue("prim_lit_blend_2pass must declare doubleSided : true", litParsed.doubleSided)
        assertEquals("add", litParsed.postLightingBlending)
        assertEquals("default", litParsed.reflections)
        assertTrue("prim_lit_blend_2pass must preserve specularAntiAliasing", litParsed.specularAntiAliasing)
        assertNull("prim_lit_blend_2pass must omit specularAmbientOcclusion", litParsed.specularAmbientOcclusion)
        assertFalse("prim_lit_blend_2pass must disable multiBounceAmbientOcclusion", litParsed.multiBounceAmbientOcclusion)
        assertTrue("prim_lit_blend_2pass must preserve uWaterFogColor", litSrc.contains("uWaterFogColor"))
        assertTrue("prim_lit_blend_2pass must preserve uWaterFogDensity", litSrc.contains("uWaterFogDensity"))

        val unlitSrc = expandedMat("prim_blend_2pass.mat")
        val unlitParsed = MatFileParser.parse(unlitSrc)
        assertEquals("prim_blend_2pass", unlitParsed.name)
        assertEquals("unlit", unlitParsed.shadingModel)
        assertEquals("transparent", unlitParsed.blending)
        assertEquals("twoPassesTwoSides", unlitParsed.transparency)
        assertTrue("prim_blend_2pass must declare doubleSided : true", unlitParsed.doubleSided)
        assertTrue("prim_blend_2pass must preserve uWaterFogColor", unlitSrc.contains("uWaterFogColor"))
        assertTrue("prim_blend_2pass must preserve uWaterFogDensity", unlitSrc.contains("uWaterFogDensity"))
    }

    @Test
    fun `two-pass material routing selects two-pass only for double-sided world blend faces when allowed`() {
        // Lit blend routing
        assertEquals(
            "prim_lit_blend_2pass",
            Materials.selectLitBlendMaterialName(doubleSided = true, allowTwoPassBlend = true),
        )
        assertEquals(
            "prim_lit_blend",
            Materials.selectLitBlendMaterialName(doubleSided = false, allowTwoPassBlend = true),
        )
        assertEquals(
            "prim_lit_blend",
            Materials.selectLitBlendMaterialName(doubleSided = true, allowTwoPassBlend = false),
        )

        // Unlit routing (opaque, masked, single-pass blend, two-pass blend, HUD)
        assertEquals(
            "prim_blend_2pass",
            Materials.selectUnlitMaterialName(blend = true, masked = false, doubleSided = true, hud = false, allowTwoPassBlend = true),
        )
        assertEquals(
            "prim_blend",
            Materials.selectUnlitMaterialName(blend = true, masked = false, doubleSided = false, hud = false, allowTwoPassBlend = true),
        )
        assertEquals(
            "prim_blend",
            Materials.selectUnlitMaterialName(blend = true, masked = false, doubleSided = true, hud = false, allowTwoPassBlend = false),
        )
        assertEquals(
            "prim_blend",
            Materials.selectUnlitMaterialName(blend = true, masked = false, doubleSided = true, hud = true, allowTwoPassBlend = true),
        )
        assertEquals(
            "prim_mask",
            Materials.selectUnlitMaterialName(blend = true, masked = true, doubleSided = true, hud = false, allowTwoPassBlend = true),
        )
        assertEquals(
            "prim",
            Materials.selectUnlitMaterialName(blend = false, masked = false, doubleSided = true, hud = false, allowTwoPassBlend = true),
        )
    }

    @Test
    fun `two-pass blend falls back to single-pass under Battery Saver or BudgetTier CONSERVE`() {
        assertTrue(
            WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertTrue(
            WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
            ),
        )
    }

    @Test
    fun `lit and two-pass blend are gated by RenderTierPolicy CONSTRAINED and ThermalPressure ELEVATED`() {
        // CONSTRAINED disables both lit blending and two-pass blending even in BALANCED/FULL budget tiers.
        assertFalse(
            WorldRenderOptimization.isLitBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                tierPolicy = RenderTierPolicy.CONSTRAINED,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isTwoPassBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                tierPolicy = RenderTierPolicy.CONSTRAINED,
                thermalPressure = ThermalPressure.NONE,
            ),
        )

        // STANDARD and HIGH_END keep lit and two-pass blending enabled under ThermalPressure.NONE.
        for (policy in listOf(RenderTierPolicy.STANDARD, RenderTierPolicy.HIGH_END)) {
            assertTrue(
                WorldRenderOptimization.isLitBlendAllowed(
                    batterySaverActive = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                    tierPolicy = policy,
                ),
            )
            assertTrue(
                WorldRenderOptimization.isTwoPassBlendAllowed(
                    batterySaverActive = false,
                    budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                    tierPolicy = policy,
                    thermalPressure = ThermalPressure.NONE,
                ),
            )
            // ThermalPressure.ELEVATED and THROTTLING disable two-pass blending while keeping lit blending allowed in BALANCED.
            for (pressure in listOf(ThermalPressure.ELEVATED, ThermalPressure.THROTTLING)) {
                assertFalse(
                    WorldRenderOptimization.isTwoPassBlendAllowed(
                        batterySaverActive = false,
                        budgetTier = AdaptiveFrameGovernor.BudgetTier.BALANCED,
                        tierPolicy = policy,
                        thermalPressure = pressure,
                    ),
                )
            }
        }

        // Battery Saver and CONSERVE still disable lit blending on STANDARD.
        assertFalse(
            WorldRenderOptimization.isLitBlendAllowed(
                batterySaverActive = true,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
                tierPolicy = RenderTierPolicy.STANDARD,
            ),
        )
        assertFalse(
            WorldRenderOptimization.isLitBlendAllowed(
                batterySaverActive = false,
                budgetTier = AdaptiveFrameGovernor.BudgetTier.CONSERVE,
                tierPolicy = RenderTierPolicy.STANDARD,
            ),
        )
    }

    @Test
    fun `material cache keys separate two-pass from single-pass double-sided instances`() {
        val face = FaceAppearance(
            textureId = UUID(0L, 0L),
            color = floatArrayOf(1f, 1f, 1f, 0.5f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
        )
        val unlit2Pass = UnlitMaterialKey.of(
            app = face,
            textureNative = 42L,
            blend = true,
            doubleSided = true,
            twoPassBlend = true,
            hud = false,
        )
        val unlit1PassDoubleSided = UnlitMaterialKey.of(
            app = face,
            textureNative = 42L,
            blend = true,
            doubleSided = true,
            twoPassBlend = false,
            hud = false,
        )
        val unlitHud = UnlitMaterialKey.of(
            app = face,
            textureNative = 42L,
            blend = true,
            doubleSided = true,
            twoPassBlend = true,
            hud = true,
        )
        assertTrue(unlit2Pass.twoPassBlend)
        assertFalse(unlit1PassDoubleSided.twoPassBlend)
        assertFalse("HUD must never request two-pass blend in cache key", unlitHud.twoPassBlend)
        assertNotEquals(unlit2Pass, unlit1PassDoubleSided)

        val doubleSidedPbr = ResolvedPbr(
            baseColor = floatArrayOf(1f, 1f, 1f, 0.5f),
            metallic = 0f,
            roughness = 0.5f,
            emissive = floatArrayOf(0f, 0f, 0f),
            alphaMode = AlphaMode.BLEND,
            alphaCutoff = 0.5f,
            doubleSided = true,
            textures = emptyMap(),
            transforms = emptyMap(),
        )
        val lit2Pass = LitMaterialKey.ofBlend(
            app = face,
            textureNative = 42L,
            resolved = doubleSidedPbr,
            khrBase = TextureTransform(),
            normalNative = 0L,
            khrNormal = TextureTransform(),
            mrNative = 0L,
            khrMr = TextureTransform(),
            emissiveNative = 0L,
            khrEmissive = TextureTransform(),
            emissiveMask = false,
            legacyNormalUv = false,
            twoPassBlend = true,
        )
        val lit1PassDoubleSided = LitMaterialKey.ofBlend(
            app = face,
            textureNative = 42L,
            resolved = doubleSidedPbr,
            khrBase = TextureTransform(),
            normalNative = 0L,
            khrNormal = TextureTransform(),
            mrNative = 0L,
            khrMr = TextureTransform(),
            emissiveNative = 0L,
            khrEmissive = TextureTransform(),
            emissiveMask = false,
            legacyNormalUv = false,
            twoPassBlend = false,
        )
        assertTrue(lit2Pass.twoPassBlend)
        assertFalse(lit1PassDoubleSided.twoPassBlend)
        assertNotEquals(lit2Pass, lit1PassDoubleSided)
    }

    @Test
    fun `two-pass shader paths are recognized as blend paths by optimization and camera-inside-alpha policies`() {
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS))
        assertFalse(WorldRenderOptimization.isBlendShaderPath("prim_lit"))
        assertFalse(WorldRenderOptimization.isBlendShaderPath("prim_lit_mask"))
        assertFalse(WorldRenderOptimization.isBlendShaderPath("prim"))

        // Blend tier transition triggers rebind for both two-pass paths.
        assertTrue(
            WorldRenderOptimization.shouldRebindForBlendTierChange(
                appliedLitBlendAllowed = true,
                allowLitBlend = false,
                appliedShaderPath = "prim_lit_blend_2pass",
            ),
        )
        assertTrue(
            WorldRenderOptimization.shouldRebindForBlendTierChange(
                appliedLitBlendAllowed = false,
                allowLitBlend = true,
                appliedShaderPath = "prim_blend_2pass",
            ),
        )

        val guard = WorldRenderOptimization.evaluateEarlyRefreshFaceGuard(
            highlightTransparent = true,
            staticHidden = false,
            faceAlpha = 1f,
            appliedShaderPath = "prim_lit_blend_2pass",
            appliedHighlightTransparent = false,
            appliedLitBlendAllowed = true,
            allowLitBlend = false,
        )
        assertTrue(guard.wantEarlyHighlight)
        assertTrue(guard.blendTierChanged)

        // Thermal transition flipping only allowTwoPassBlend triggers rebind on blend faces but skips prim_blend_highlight.
        assertTrue(
            WorldRenderOptimization.shouldRebindForBlendTierChange(
                appliedLitBlendAllowed = true,
                allowLitBlend = true,
                appliedShaderPath = "prim_lit_blend_2pass",
                appliedTwoPassBlendAllowed = true,
                allowTwoPassBlend = false,
            ),
        )
        assertTrue(
            WorldRenderOptimization.shouldRebindForBlendTierChange(
                appliedLitBlendAllowed = true,
                allowLitBlend = true,
                appliedShaderPath = "prim_lit_blend",
                appliedTwoPassBlendAllowed = false,
                allowTwoPassBlend = true,
            ),
        )
        assertFalse(
            WorldRenderOptimization.shouldRebindForBlendTierChange(
                appliedLitBlendAllowed = true,
                allowLitBlend = true,
                appliedShaderPath = "prim_blend_highlight",
                appliedTwoPassBlendAllowed = true,
                allowTwoPassBlend = false,
            ),
        )

        // CameraInsideAlphaPolicy recognizes two-pass blend paths identically to single-pass.
        val eye = Vec3(10f, 10f, 10f)
        val center = Vec3(10f, 10f, 10f)
        val half = Vec3(2f, 2f, 2f)
        assertTrue(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf("prim_lit_blend_2pass", "prim_blend_2pass"),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )
        assertFalse(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf("prim_lit", "prim_lit_blend_2pass"),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )
    }

    @Test
    fun `resolveSplitRenderablePlan partitions mixed-face objects and preserves priority ordering`() {
        // Verify FilamentRenderPolicy priority ordering invariant: opaque (4) < water (5) < transparent (6)
        assertTrue(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD < FilamentRenderPolicy.PRIORITY_WATER)
        assertTrue(FilamentRenderPolicy.PRIORITY_WATER < FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES)

        // All-opaque / masked -> single primary renderable
        val opaquePlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf("prim_lit", "prim_lit_mask", "prim"),
        )
        assertFalse(opaquePlan.isMixed)
        assertArrayEquals(intArrayOf(0, 1, 2), opaquePlan.primaryFaceIndices)
        assertArrayEquals(IntArray(0), opaquePlan.blendFaceIndices)
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, opaquePlan.primaryPriority)
        assertEquals(WaterRenderLayers.CASTER_LAYER_VALUES, opaquePlan.primaryWaterLayerMaskValues)
        assertNull(opaquePlan.blendPriority)
        assertNull(opaquePlan.blendWaterLayerMaskValues)

        // All-blend (including 2-pass) -> single primary renderable at transparent priority & non-caster layer
        val allBlendPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf("prim_lit_blend", "prim_lit_blend_2pass", "prim_blend_2pass"),
        )
        assertFalse(allBlendPlan.isMixed)
        assertArrayEquals(intArrayOf(0, 1, 2), allBlendPlan.primaryFaceIndices)
        assertArrayEquals(IntArray(0), allBlendPlan.blendFaceIndices)
        assertEquals(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES, allBlendPlan.primaryPriority)
        assertEquals(WaterRenderLayers.NON_CASTER_LAYER_VALUES, allBlendPlan.primaryWaterLayerMaskValues)
        assertNull(allBlendPlan.blendPriority)
        assertNull(allBlendPlan.blendWaterLayerMaskValues)

        // Mixed-face -> opaque primary + companion blend entity
        val mixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf("prim_lit", "prim_lit_blend_2pass", "prim_lit_mask", "prim_blend"),
        )
        assertTrue(mixedPlan.isMixed)
        assertArrayEquals(intArrayOf(0, 2), mixedPlan.primaryFaceIndices)
        assertArrayEquals(intArrayOf(1, 3), mixedPlan.blendFaceIndices)
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, mixedPlan.primaryPriority)
        assertEquals(WaterRenderLayers.CASTER_LAYER_VALUES, mixedPlan.primaryWaterLayerMaskValues)
        assertEquals(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES, mixedPlan.blendPriority)
        assertEquals(WaterRenderLayers.NON_CASTER_LAYER_VALUES, mixedPlan.blendWaterLayerMaskValues)

        // Mirror preserves mirror layer ownership (null water layer mask) on primary, while companion blend stays non-caster
        val mirrorMixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf("prim_mirror", "prim_lit_blend_2pass"),
            isMirror = true,
        )
        assertTrue(mirrorMixedPlan.isMixed)
        assertNull(mirrorMixedPlan.primaryWaterLayerMaskValues)
        assertEquals(WaterRenderLayers.NON_CASTER_LAYER_VALUES, mirrorMixedPlan.blendWaterLayerMaskValues)

        // HUD objects are never split and keep null water layer mask
        val hudMixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf("prim", "prim_blend"),
            hud = true,
        )
        assertFalse("HUD objects must not split into companion blend entities", hudMixedPlan.isMixed)
        assertArrayEquals(intArrayOf(0, 1), hudMixedPlan.primaryFaceIndices)
        assertArrayEquals(IntArray(0), hudMixedPlan.blendFaceIndices)
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, hudMixedPlan.primaryPriority)
        assertNull(hudMixedPlan.primaryWaterLayerMaskValues)
    }

    @Test
    fun `SplitRenderableLifecycle synchronizes companion entity across mixed transitions and cleans up without leaks`() {
        var nextEntityId = 100
        val liveEntities = linkedSetOf(1)
        val builtFaces = mutableMapOf<Int, IntArray>()
        val priorities = mutableMapOf<Int, Int>()
        val waterLayers = mutableMapOf<Int, Int?>()
        val inScene = mutableSetOf(1)
        val transformsApplied = mutableListOf<Int>()
        val bonesSynced = mutableListOf<Int>()
        var rebuildCount = 0

        val primaryEntity = 1
        var blendEntity = 0
        var primaryFaces = intArrayOf(0, 1)
        var blendFaces = IntArray(0)

        fun applySync(plan: WorldRenderOptimization.SplitRenderablePlan, hidden: Boolean = false): WorldRenderOptimization.SplitRenderableLifecycle.SyncResult {
            val result = WorldRenderOptimization.SplitRenderableLifecycle.syncDrawnSplit(
                primaryEntity = primaryEntity,
                currentBlendEntity = blendEntity,
                currentPrimaryFaceIndices = primaryFaces,
                currentBlendFaceIndices = blendFaces,
                plan = plan,
                hiddenInScene = hidden,
                createCompanionEntity = {
                    val created = nextEntityId++
                    liveEntities += created
                    created
                },
                destroyCompanionEntity = { entity ->
                    assertTrue("Companion entity $entity must be live before destroy", liveEntities.remove(entity))
                    builtFaces.remove(entity)
                    priorities.remove(entity)
                    waterLayers.remove(entity)
                    inScene.remove(entity)
                },
                rebuildRenderable = { entity, faceIndices, priority, waterLayerMaskValues, addToScene ->
                    rebuildCount++
                    builtFaces[entity] = faceIndices.copyOf()
                    priorities[entity] = priority
                    waterLayers[entity] = waterLayerMaskValues
                    if (addToScene) inScene += entity else inScene -= entity
                },
                updatePriorityAndLayer = { entity, priority, waterLayerMaskValues ->
                    priorities[entity] = priority
                    waterLayers[entity] = waterLayerMaskValues
                },
                applyCompanionTransform = { entity -> transformsApplied += entity },
                syncSkinningBones = { entity -> bonesSynced += entity },
            )
            blendEntity = result.blendEntity
            primaryFaces = result.primaryFaceIndices
            blendFaces = result.blendFaceIndices
            return result
        }

        // 1. Transition from all-opaque [0, 1] -> mixed [0] opaque + [1] blend
        val mixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit", "prim_lit_blend_2pass"))
        val r1 = applySync(mixedPlan)
        assertTrue(r1.rebuilt)
        assertEquals(100, blendEntity)
        assertEquals(setOf(1, 100), liveEntities)
        assertArrayEquals(intArrayOf(0), builtFaces[1])
        assertArrayEquals(intArrayOf(1), builtFaces[100])
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, priorities[1])
        assertEquals(FilamentRenderPolicy.PRIORITY_TRANSPARENT_AND_PARTICLES, priorities[100])
        assertEquals(WaterRenderLayers.CASTER_LAYER_VALUES, waterLayers[1])
        assertEquals(WaterRenderLayers.NON_CASTER_LAYER_VALUES, waterLayers[100])
        assertEquals(listOf(100), transformsApplied)
        assertEquals(listOf(1, 100), bonesSynced)
        assertEquals(setOf(1, 100), inScene)

        // 2. Steady-state rebind with unchanged partition does not rebuild or allocate a new entity
        val rebuildsBefore = rebuildCount
        val r2 = applySync(mixedPlan)
        assertFalse(r2.rebuilt)
        assertEquals(rebuildsBefore, rebuildCount)
        assertEquals(100, blendEntity)

        // 3. forEachEntity visits both primary and companion entities (for transforms/visibility/shadows/AABBs)
        val visited = mutableListOf<Int>()
        WorldRenderOptimization.SplitRenderableLifecycle.forEachEntity(primaryEntity, blendEntity) { visited += it }
        assertEquals(listOf(1, 100), visited)

        // 4. Transition back to all-opaque destroys companion entity cleanly
        val opaquePlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit", "prim_lit"))
        val r3 = applySync(opaquePlan)
        assertTrue(r3.rebuilt)
        assertEquals(0, blendEntity)
        assertEquals(setOf(1), liveEntities)
        assertArrayEquals(intArrayOf(0, 1), builtFaces[1])
        assertEquals(FilamentRenderPolicy.PRIORITY_OPAQUE_WORLD, priorities[1])
        assertEquals(WaterRenderLayers.CASTER_LAYER_VALUES, waterLayers[1])

        // 5. Re-split while hiddenInScene = true keeps both entities detached from scene, then teardown destroys both
        val r4 = applySync(mixedPlan, hidden = true)
        assertTrue(r4.rebuilt)
        assertEquals(101, blendEntity)
        assertTrue("Hidden split entities must stay detached from scene", inScene.isEmpty())

        WorldRenderOptimization.SplitRenderableLifecycle.destroyEntities(primaryEntity, blendEntity) { entity ->
            assertTrue("Entity $entity must be live on teardown", liveEntities.remove(entity))
        }
        assertTrue("All entities must be destroyed with zero leaks", liveEntities.isEmpty())
    }

    @Test
    fun `two-pass extended PBR blend mat sources declare twoPassesTwoSides doubleSided true and 9 samplers`() {
        for (name in listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        )) {
            val src = expandedMat("$name.mat")
            val parsed = MatFileParser.parse(src)
            assertEquals(name, parsed.name)
            assertEquals("lit", parsed.shadingModel)
            assertEquals("transparent", parsed.blending)
            assertEquals(false, parsed.depthWrite)
            assertEquals("twoPassesTwoSides", parsed.transparency)
            assertTrue("$name must declare doubleSided : true", parsed.doubleSided)
            assertEquals("add", parsed.postLightingBlending)
            assertEquals("default", parsed.reflections)
            assertTrue("$name must preserve specularAntiAliasing", parsed.specularAntiAliasing)
            assertEquals("$name must keep exact 9-sampler FL1 budget", 9, parsed.parameters.count { it.type.startsWith("sampler") })
            assertTrue("$name must preserve uWaterFogColor", src.contains("uWaterFogColor"))
            assertTrue("$name must preserve uWaterFogDensity", src.contains("uWaterFogDensity"))
        }
    }

    @Test
    fun `two-pass extended PBR blend variants are tier-gated, routed, and fall back to single-pass when unloaded`() {
        val twoPassExtNames = listOf(
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
        )
        for (name in twoPassExtNames) {
            assertTrue("$name must be recognized as a two-pass blend material", RenderTierPolicy.isTwoPassBlendMaterial(name))
            assertFalse("CONSTRAINED must disable $name", RenderTierPolicy.CONSTRAINED.isMaterialEnabled(name))
            assertTrue("STANDARD must enable $name", RenderTierPolicy.STANDARD.isMaterialEnabled(name))
            assertTrue("HIGH_END must enable $name", RenderTierPolicy.HIGH_END.isMaterialEnabled(name))
            assertTrue("$name must be recognized as a blend shader path", WorldRenderOptimization.isBlendShaderPath(name))
        }
        assertTrue(WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_BLEND_2PASS))
        assertTrue(WorldRenderOptimization.shouldForceSyncOnOptionalMaterialAttach(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_PROBE_BLEND_2PASS))

        // Routing: prim_lit_blend_2pass routes to matching two-pass extended variant when ready.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                extTwoPassMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
                extProjTwoPassMaterialReady = true,
            ),
        )

        // Fallback: when a two-pass extended variant is unloaded, cleanly fall back to single-pass extended blend.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                extTwoPassMaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeTwoPassMaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
                extProjTwoPassMaterialReady = false,
            ),
        )

        // When neither two-pass nor single-pass extended blend is ready, preserve base two-pass lit blend.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = false,
                extTwoPassMaterialReady = false,
            ),
        )

        // Split renderable and CameraInsideAlphaPolicy treat two-pass extended blend paths identically to blend paths.
        val mixedPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            shaderPaths = arrayOf(
                "prim_lit",
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            ),
        )
        assertTrue(mixedPlan.isMixed)
        assertArrayEquals(intArrayOf(0), mixedPlan.primaryFaceIndices)
        assertArrayEquals(intArrayOf(1, 2, 3), mixedPlan.blendFaceIndices)
        assertTrue(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_BLEND_2PASS,
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROBE_BLEND_2PASS,
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
                ),
                isAvatarOrAttachment = false,
                eye = Vec3(10f, 10f, 10f),
                center = Vec3(10f, 10f, 10f),
                halfExtents = Vec3(2f, 2f, 2f),
                worldRot = Quat.IDENTITY,
            ),
        )
    }

    @Test
    fun `DynamicBlendOrder reverses blendOrder ranks on 180-degree camera orbit matching GLES centroid math`() {
        // Matches RetainedGlesDrawCacheTieringTest: 90-degree Z rotation (local +X -> world +Y) translated to (10, 0, 0).
        val modelMatrix = floatArrayOf(
            0f, 1f, 0f, 0f,
            -1f, 0f, 0f, 0f,
            0f, 0f, 1f, 0f,
            10f, 0f, 0f, 1f,
        )
        // Face 0: local (+2, 0, 0) -> world (10, +2, 0) ("face_north")
        // Face 1: local (-2, 0, 0) -> world (10, -2, 0) ("face_south")
        val faceIndices = intArrayOf(0, 1)
        val localCenters = floatArrayOf(
            2f,
            0f,
            0f,
            -2f,
            0f,
            0f,
        )
        val scratch = DynamicBlendOrder.ScratchBuffers()
        val state = DynamicBlendOrder.ObjectSortState()
        val appliedRanks = intArrayOf(0, 1)

        // Verify squared distance matches computeGlesDrawItemDistSq formula.
        assertEquals(
            9f,
            WorldRenderOptimization.DynamicBlendOrder.computeFaceCentroidDistSq(modelMatrix, 10f, 5f, 0f, 2f, 0f, 0f),
            1e-4f,
        )
        assertEquals(
            49f,
            WorldRenderOptimization.DynamicBlendOrder.computeFaceCentroidDistSq(modelMatrix, 10f, 5f, 0f, -2f, 0f, 0f),
            1e-4f,
        )

        // Camera at (10, +5, 0): face 1 (south, distSq=49) is farthest -> rank 0; face 0 (north, distSq=9) is nearest -> rank 1.
        val initialChanges = mutableListOf<Pair<Int, Int>>()
        val initialUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = modelMatrix,
            camX = 10f,
            camY = 5f,
            camZ = 0f,
            camFwdX = 0f,
            camFwdY = -1f,
            camFwdZ = 0f,
            transformRevision = 1,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { primIdx, rank ->
            initialChanges += primIdx to rank
        }
        assertEquals(2, initialUpdated)
        assertArrayEquals(intArrayOf(1, 0), appliedRanks)
        assertEquals(listOf(0 to 1, 1 to 0), initialChanges)

        // Orbit camera 180 degrees to (10, -5, 0): face 0 (north, distSq=49) is now farthest -> rank 0; face 1 (south, distSq=9) -> rank 1.
        val orbitChanges = mutableListOf<Pair<Int, Int>>()
        val orbitUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = modelMatrix,
            camX = 10f,
            camY = -5f,
            camZ = 0f,
            camFwdX = 0f,
            camFwdY = 1f,
            camFwdZ = 0f,
            transformRevision = 1,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { primIdx, rank ->
            orbitChanges += primIdx to rank
        }
        assertEquals(2, orbitUpdated)
        assertArrayEquals(intArrayOf(0, 1), appliedRanks)
        assertEquals(listOf(0 to 0, 1 to 1), orbitChanges)
    }

    @Test
    fun `DynamicBlendOrder skips setBlendOrderAt when movement is below threshold or face order is unchanged`() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        // Three layered faces along X: face 0 at x=-2, face 1 at x=0, face 2 at x=+2.
        val faceIndices = intArrayOf(0, 1, 2)
        val localCenters = floatArrayOf(
            -2f, 0f, 0f,
            0f, 0f, 0f,
            2f, 0f, 0f,
        )
        val scratch = DynamicBlendOrder.ScratchBuffers()
        val state = DynamicBlendOrder.ObjectSortState()
        val appliedRanks = IntArray(3)
        WorldRenderOptimization.DynamicBlendOrder.computeInitialBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = 10f,
            camY = 0f,
            camZ = 0f,
            scratch = scratch,
            outRanks = appliedRanks,
        )
        // From camX=+10: face 0 (x=-2) is farthest (rank 0), face 1 (x=0) is middle (rank 1), face 2 (x=+2) is nearest (rank 2).
        assertArrayEquals(intArrayOf(0, 1, 2), appliedRanks)

        // First frame update at same camera position: ranks already match initial builder ranks -> 0 callbacks!
        var callbackCount = 0
        val firstUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = 10f,
            camY = 0f,
            camZ = 0f,
            camFwdX = -1f,
            camFwdY = 0f,
            camFwdZ = 0f,
            transformRevision = 0,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> callbackCount++ }
        assertEquals(0, firstUpdated)
        assertEquals(0, callbackCount)

        // Tiny sub-threshold camera jitter (0.001 m) -> skipped entirely before sorting.
        val jitterUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = 10.001f,
            camY = 0.001f,
            camZ = 0f,
            camFwdX = -1f,
            camFwdY = 0f,
            camFwdZ = 0f,
            transformRevision = 0,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> callbackCount++ }
        assertEquals(0, jitterUpdated)
        assertEquals(0, callbackCount)

        // Large camera move on the same side (camX=+20) -> re-sorts, but order [0, 1, 2] is unchanged -> 0 callbacks!
        val sameOrderUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = 20f,
            camY = 0f,
            camZ = 0f,
            camFwdX = -1f,
            camFwdY = 0f,
            camFwdZ = 0f,
            transformRevision = 0,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> callbackCount++ }
        assertEquals(0, sameOrderUpdated)
        assertEquals(0, callbackCount)
        assertArrayEquals(intArrayOf(0, 1, 2), appliedRanks)
    }

    @Test
    fun `DynamicBlendOrder hysteresis prevents rank oscillation near equidistant angles and flips cleanly past threshold`() {
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        // Face 0 at (-1, 0, 0), Face 1 at (+1, 0, 0). Bisector plane is X = 0.
        val faceIndices = intArrayOf(0, 1)
        val localCenters = floatArrayOf(
            -1f,
            0f,
            0f,
            1f,
            0f,
            0f,
        )
        val scratch = DynamicBlendOrder.ScratchBuffers()
        val state = DynamicBlendOrder.ObjectSortState()
        val appliedRanks = intArrayOf(0, 1)

        // Start clearly on +X side: cam=(2, 10, 0). Face 0 distSq=109 (farthest -> 0), Face 1 distSq=101 (nearest -> 1).
        val _ = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = 2f,
            camY = 10f,
            camZ = 0f,
            camFwdX = 0f,
            camFwdY = -1f,
            camFwdZ = 0f,
            transformRevision = 0,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> }
        assertArrayEquals(intArrayOf(0, 1), appliedRanks)

        // Cross the bisector by a tiny amount: cam=(-0.015, 10, 0).
        // Face 1 distSq = 101.0302, Face 0 distSq = 100.9702 (diff = 0.06 < 0.001 * 101.03 = 0.101 hysteresis margin).
        // Must hold previous order [0, 1] without flapping.
        var flipCallbacks = 0
        val nearBisectorUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = -0.015f,
            camY = 10f,
            camZ = 0f,
            camFwdX = 0f,
            camFwdY = -1f,
            camFwdZ = 0f,
            transformRevision = 0,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> flipCallbacks++ }
        assertEquals("Hysteresis must suppress rank flip within equidistant band", 0, nearBisectorUpdated)
        assertEquals(0, flipCallbacks)
        assertArrayEquals(intArrayOf(0, 1), appliedRanks)

        // Move clearly past the hysteresis band to cam=(-0.5, 10, 0): Face 1 distSq=102.25 vs Face 0 distSq=100.25 -> flips to [1, 0].
        val pastThresholdUpdated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = identity,
            camX = -0.5f,
            camY = 10f,
            camZ = 0f,
            camFwdX = 0f,
            camFwdY = -1f,
            camFwdZ = 0f,
            transformRevision = 0,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> flipCallbacks++ }
        assertEquals(2, pastThresholdUpdated)
        assertEquals(2, flipCallbacks)
        assertArrayEquals(intArrayOf(1, 0), appliedRanks)
    }

    @Test
    fun `DynamicBlendOrder resorts when object transform revision changes with stationary camera`() {
        val unrotated = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        // 180-degree Z rotation flips local +X to world -X.
        val rotated180 = floatArrayOf(
            -1f, 0f, 0f, 0f,
            0f, -1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val faceIndices = intArrayOf(0, 1)
        val localCenters = floatArrayOf(
            -1f,
            0f,
            0f,
            1f,
            0f,
            0f,
        )
        val scratch = DynamicBlendOrder.ScratchBuffers()
        val state = DynamicBlendOrder.ObjectSortState()
        val appliedRanks = intArrayOf(0, 1)

        // Stationary camera at (+10, 0, 0), revision 1 -> face 0 (-1) is farthest (0), face 1 (+1) is nearest (1).
        val _ = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = unrotated,
            camX = 10f,
            camY = 0f,
            camZ = 0f,
            camFwdX = -1f,
            camFwdY = 0f,
            camFwdZ = 0f,
            transformRevision = 1,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> }
        assertArrayEquals(intArrayOf(0, 1), appliedRanks)

        // Object rotates 180 degrees (revision increments to 2) while camera stays completely still.
        val updated = WorldRenderOptimization.DynamicBlendOrder.updateBlendOrders(
            faceIndices = faceIndices,
            faceLocalSortCenters = localCenters,
            modelMatrix = rotated180,
            camX = 10f,
            camY = 0f,
            camZ = 0f,
            camFwdX = -1f,
            camFwdY = 0f,
            camFwdZ = 0f,
            transformRevision = 2,
            state = state,
            appliedRanks = appliedRanks,
            scratch = scratch,
        ) { _, _ -> }
        assertEquals(2, updated)
        assertArrayEquals(intArrayOf(1, 0), appliedRanks)
    }

    @Test
    fun `DynamicBlendOrder target resolution exempts opaque, single-blend, and HUD objects and reinitializes on alpha transitions`() {
        val primaryEntity = 10
        val blendEntity = 20

        // All-opaque (even with 3 faces) -> target 0 (zero per-frame sorting overhead).
        val opaquePlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit", "prim_lit", "prim_lit_mask"))
        assertEquals(
            0,
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = primaryEntity,
                blendEntity = 0,
                primaryFaceIndices = opaquePlan.primaryFaceIndices,
                blendFaceIndices = opaquePlan.blendFaceIndices,
                plan = opaquePlan,
                hud = false,
            ),
        )

        // Single-face all-blend -> target 0 (zero per-frame sorting overhead).
        val singleBlendPlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit_blend"))
        assertEquals(
            0,
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = primaryEntity,
                blendEntity = 0,
                primaryFaceIndices = singleBlendPlan.primaryFaceIndices,
                blendFaceIndices = singleBlendPlan.blendFaceIndices,
                plan = singleBlendPlan,
                hud = false,
            ),
        )

        // Mixed object with only 1 blended face -> target 0 (zero per-frame sorting overhead).
        val mixedSingleBlendPlan = WorldRenderOptimization.resolveSplitRenderablePlan(arrayOf("prim_lit", "prim_lit_blend"))
        assertEquals(
            0,
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = primaryEntity,
                blendEntity = blendEntity,
                primaryFaceIndices = mixedSingleBlendPlan.primaryFaceIndices,
                blendFaceIndices = mixedSingleBlendPlan.blendFaceIndices,
                plan = mixedSingleBlendPlan,
                hud = false,
            ),
        )

        // HUD object with 3 blended faces -> exempt (target 0).
        val hudPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            arrayOf("prim_blend", "prim_blend", "prim_blend"),
            hud = true,
        )
        assertEquals(
            0,
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = primaryEntity,
                blendEntity = 0,
                primaryFaceIndices = hudPlan.primaryFaceIndices,
                blendFaceIndices = hudPlan.blendFaceIndices,
                plan = hudPlan,
                hud = true,
            ),
        )

        // Material alpha transition: mixed object gains a second blended face -> companion blendEntity becomes target.
        val mixedMultiBlendPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            arrayOf("prim_lit", "prim_lit_blend", "prim_lit_blend_2pass"),
        )
        assertEquals(
            blendEntity,
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = primaryEntity,
                blendEntity = blendEntity,
                primaryFaceIndices = mixedMultiBlendPlan.primaryFaceIndices,
                blendFaceIndices = mixedMultiBlendPlan.blendFaceIndices,
                plan = mixedMultiBlendPlan,
                hud = false,
            ),
        )
        assertArrayEquals(
            intArrayOf(1, 2),
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetFaceIndices(
                primaryFaceIndices = mixedMultiBlendPlan.primaryFaceIndices,
                blendFaceIndices = mixedMultiBlendPlan.blendFaceIndices,
                plan = mixedMultiBlendPlan,
                hud = false,
            ),
        )

        // Compute initial blend orders after material alpha transition on faces [1, 2] with face 2 farther than face 1.
        val identity = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            0f, 0f, 0f, 1f,
        )
        val centers = floatArrayOf(
            0f, 0f, 0f, // face 0 (opaque)
            2f, 0f, 0f, // face 1 (nearer to camX=+10)
            -2f, 0f, 0f, // face 2 (farther from camX=+10)
        )
        val scratch = DynamicBlendOrder.ScratchBuffers()
        val initialRanks = IntArray(2)
        WorldRenderOptimization.DynamicBlendOrder.computeInitialBlendOrders(
            faceIndices = mixedMultiBlendPlan.blendFaceIndices,
            faceLocalSortCenters = centers,
            modelMatrix = identity,
            camX = 10f,
            camY = 0f,
            camZ = 0f,
            scratch = scratch,
            outRanks = initialRanks,
        )
        // primIdx 0 = face 1 (nearer -> rank 1), primIdx 1 = face 2 (farther -> rank 0).
        assertArrayEquals(intArrayOf(1, 0), initialRanks)

        // Material alpha transition: remaining opaque face also becomes blended -> all-blend primaryEntity becomes target.
        val allBlendPlan = WorldRenderOptimization.resolveSplitRenderablePlan(
            arrayOf("prim_lit_blend", "prim_lit_blend", "prim_lit_blend_2pass"),
        )
        assertEquals(
            primaryEntity,
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetEntity(
                primaryEntity = primaryEntity,
                blendEntity = 0,
                primaryFaceIndices = allBlendPlan.primaryFaceIndices,
                blendFaceIndices = allBlendPlan.blendFaceIndices,
                plan = allBlendPlan,
                hud = false,
            ),
        )
        assertArrayEquals(
            intArrayOf(0, 1, 2),
            WorldRenderOptimization.DynamicBlendOrder.resolveTargetFaceIndices(
                primaryFaceIndices = allBlendPlan.primaryFaceIndices,
                blendFaceIndices = allBlendPlan.blendFaceIndices,
                plan = allBlendPlan,
                hud = false,
            ),
        )
    }
}
