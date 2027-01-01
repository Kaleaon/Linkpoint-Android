package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.scene.DisplacerCut
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MeshFace
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.PrimParams
import app.linkpoint.core.scene.PrimVolume
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SceneStore
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterPrim
import app.linkpoint.core.scene.WaterPrimRender
import app.linkpoint.core.scene.WaterPrimSettings
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderCatalogTestFixtures
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesWaterPassStateTracker
import app.linkpoint.viewer.world.gles.GlesWaterPassUniformSink
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.GlesWaterUniformPolicy
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.SharedWaterPrimSyncCache
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin behavioral JVM unit tests covering GLES underwater optics, water prim volume
 * tracking, volumetric lighting forwarding, and analytic displacer cut filtering/packing.
 */
class GlesUnderwaterOpticsAndDisplacerTest {
    private fun fakeUpload(face: MeshFace, isEs3: Boolean, @Suppress("UNUSED_PARAMETER") pool: NativeBufferPool?): GlesMeshBuffer = GlesMeshBuffer(
        vbo = 11,
        ibo = 12,
        indexCount = face.indices.size,
        indexType = if (isEs3 && face.vertexCount > 65535) 0x1405 else 0x1403,
        vertexCount = face.vertexCount,
        faceIndex = face.faceIndex,
        isRigged = false,
        boundsCenter = Vec3(0f, 0f, 0f),
        boundsHalfExtents = Vec3(1f, 1f, 1f),
        vao = if (isEs3) 13 else 0,
    )

    private fun textureEntry(r: Float, g: Float, b: Float, a: Float): TextureEntry = TextureEntry(
        default = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(r, g, b, a), 1f, 1f, 0f),
        faces = emptyMap(),
    )

    private fun makeBoxObject(
        localId: Long,
        id: UUID,
        pos: Vec3,
        scale: Vec3,
        rgba: FloatArray = floatArrayOf(0.15f, 0.45f, 0.72f, 0.65f),
    ): SimObject = SimObject(
        localId = localId,
        fullId = id,
        pcode = PCode.PRIM,
        position = pos,
        rotation = Quat(0f, 0f, 0f, 1f),
        scale = scale,
        params = PrimParams(),
        textures = textureEntry(rgba[0], rgba[1], rgba[2], rgba[3]),
    )

    private fun makeBoxEntry(
        id: UUID,
        pos: Vec3,
        scale: Vec3,
        settings: WaterPrimSettings,
        underwater: Boolean,
    ): GlesWaterPrimRenderer.Entry {
        val obj = makeBoxObject(100L, id, pos, scale)
        val mesh = PrimVolume.build(obj.params)
        val plan =
            WaterPrimRender.planFor(obj, settings, mesh, Env.DEFAULT_WATER, pos, obj.rotation)
                as WaterPrimRender.Plan.Water
        val geometry = WaterPrimRender.surfaceFootprint(plan, mesh, pos, obj.rotation, scale)
        val walls = WaterPrimRender.wallGeometry(plan, mesh, pos, obj.rotation, scale)
        return GlesWaterPrimRenderer.Entry(plan, geometry, obj.rotation, walls, underwater)
    }

    private fun makeDisplacerCut(
        minX: Float,
        minY: Float,
        maxX: Float,
        maxY: Float,
        zMin: Float,
        zMax: Float,
        cut: DisplacerCut,
        wakeStrength: Float = 4f,
    ): WaterPrimRender.DisplacerCutGeometry = WaterPrimRender.DisplacerCutGeometry(
        rect = floatArrayOf(minX, minY, maxX, maxY),
        zMin = zMin,
        zMax = zMax,
        cut = cut,
        wakeStrength = wakeStrength,
    )

    @Test
    fun waterShaderDeclaresUnderwaterOpticsAndDisplacerCutsOnBothEs3AndEs2WithZeroExtraSamplers() {
        val requiredBase = GlesShaderCatalogTestFixtures.requiredUniforms(GlesShaderProgramId.WATER)
        for (uniform in listOf(
            "uUnderwaterParams",
            "uUnderwaterOptics",
            "uDisplacerCount",
            "uDisplacerRect0",
            "uDisplacerRect1",
            "uDisplacerRect2",
            "uDisplacerRect3",
            "uDisplacerWakes",
        )) {
            assertTrue("WATER fixture must require $uniform", uniform in requiredBase)
        }

        val samplerRegex = Regex("""uniform\s+(?:(?:highp|mediump|lowp)\s+)?sampler(?:2D(?:Shadow)?|Cube)\s+\w+\s*;""")
        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES 3.0" else "ES 2.0"
            val fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = useEs3).fragmentSource

            val samplerCount = samplerRegex.findAll(fs).count()
            val expectedSamplers = if (useEs3) 7 else 3
            assertEquals("$label water shader must not add extra texture samplers", expectedSamplers, samplerCount)

            assertTrue("$label must declare uUnderwaterParams", fs.contains("uniform vec4 uUnderwaterParams;"))
            assertTrue("$label must declare uUnderwaterOptics", fs.contains("uniform vec4 uUnderwaterOptics;"))
            assertTrue("$label must declare uDisplacerCount", fs.contains("uniform float uDisplacerCount;"))
            assertTrue("$label must declare uDisplacerRect0", fs.contains("vec4 uDisplacerRect0;"))
            assertTrue("$label must declare uDisplacerRect3", fs.contains("vec4 uDisplacerRect3;"))
            assertTrue("$label must declare uDisplacerWakes", fs.contains("uniform vec4 uDisplacerWakes;"))

            // Displacer cut check must be gated by uDisplacerCount and discard before normal-map fetches.
            val displacerIdx = fs.indexOf("if (uDisplacerCount > 0.5)")
            val normalMapIdx = fs.indexOf("if (uUseNormalMap > 0.5)")
            assertTrue("$label must gate displacer cuts on uDisplacerCount > 0.5", displacerIdx >= 0)
            assertTrue("$label must evaluate displacer cuts before normal-map fetches", displacerIdx < normalMapIdx)
            assertTrue("$label must support 4 displacer slots", fs.contains("uDisplacerCount > 3.5"))
            assertTrue("$label must perturb surface normal by wakeSlope", fs.contains("n = normalize(vec3(n.xy + wakeSlope, n.z));"))

            // Underwater optical branch must implement fog, volumetric scattering, Snell's window, TIR, and meniscus.
            assertTrue("$label must gate underwater branch on uUnderwaterParams.x > 0.5", fs.contains("if (uUnderwaterParams.x > 0.5)"))
            assertTrue("$label must compute volumetric sun scattering", fs.contains("if (uUnderwaterParams.z > 0.5)"))
            assertTrue("$label must compute Snell's window critical cone", fs.contains("smoothstep(0.58, 0.74, upCos)"))
            assertTrue("$label must compute TIR tint outside Snell's window", fs.contains("vec3 tirColor = uwColor * 0.68 + uwFogBase * 0.18;"))
            assertTrue("$label must compute waterline meniscus rim", fs.contains("if (uUnderwaterOptics.x > 0.001)"))
            assertFalse(
                "$label must not flip normal via camera Z alone for above-water shading",
                fs.contains("if (uCameraPos.z < uWaterHeight) n = -n;"),
            )
        }
    }

    @Test
    fun waterPrimRendererTracksUnderwaterVolumeVolumetricLightingAndU0Override() {
        val renderer = GlesWaterPrimRenderer(uploadFace = ::fakeUpload, destroyBuffer = {})
        val poolId = UUID.randomUUID()
        val aquariumNoUwId = UUID.randomUUID()

        val volumetricSettings = WaterPrim.parseDescription("V1 u0.4")
        val noUnderwaterSettings = WaterPrim.parseDescription("U0 V1")

        // Camera inside both volumes: volumetric prim activates underwater + volumetric; U0 prim suppresses underwater.
        val entryVolumetricInside = makeBoxEntry(
            id = poolId,
            pos = Vec3(100f, 100f, 30f),
            scale = Vec3(10f, 10f, 4f),
            settings = volumetricSettings,
            underwater = true,
        )
        val entryNoUwInside = makeBoxEntry(
            id = aquariumNoUwId,
            pos = Vec3(130f, 100f, 30f),
            scale = Vec3(6f, 6f, 4f),
            settings = noUnderwaterSettings,
            underwater = true,
        )
        renderer.sync(listOf(entryVolumetricInside, entryNoUwInside), isEs3 = true)

        val byId = renderer.activePrims.associateBy { it.objectId }
        val pool = byId.getValue(poolId)
        assertTrue("Camera inside pool volume must activate underwater flag", pool.underwater)
        assertTrue("V1 must forward volumetricLighting=true", pool.volumetricLighting)
        assertEquals(0.4f, pool.fogModifier, 1e-5f)

        val aquarium = byId.getValue(aquariumNoUwId)
        assertFalse("U0 must suppress underwater flag even when camera is inside volume", aquarium.underwater)
        assertTrue("V1 must still forward volumetricLighting=true", aquarium.volumetricLighting)

        // Exiting the pool volume flips underwater back to false without rebuilding buffers.
        val entryVolumetricOutside = entryVolumetricInside.copy(underwater = false)
        renderer.sync(listOf(entryVolumetricOutside), isEs3 = true)
        assertFalse("Camera outside pool volume must clear underwater flag", renderer.activePrims.single().underwater)
    }

    @Test
    fun elevatedWaterPrimRendersAboveWaterWhenCameraIsBelowSurfaceLevelButOutsideFootprint() {
        val cache = SharedWaterPrimSyncCache(includeDisplacers = true, computeUnderwater = true)
        val renderer = GlesWaterPrimRenderer(uploadFace = ::fakeUpload, destroyBuffer = {})
        val store = SceneStore()
        val aquariumId = UUID.randomUUID()

        // Elevated aquarium centered at (128, 128, 40) with scale (8, 8, 4) -> surface at z = 42, footprint x,y in [124, 132].
        val aquariumObj = makeBoxObject(
            localId = 501L,
            id = aquariumId,
            pos = Vec3(128f, 128f, 40f),
            scale = Vec3(8f, 8f, 4f),
        )
        store.putForTest(aquariumObj)
        val waterPrims = mapOf(aquariumId to WaterPrim.parseDescription("V1"))

        // Camera stands at z = 39 (below waterLevel=42) but at x = 110 (outside horizontal footprint).
        val outsideResult = cache.reconcile(
            nowMs = 1000L,
            waterPrims = waterPrims,
            scene = store,
            structuralVersion = 1L,
            meshDecodeVersion = 0L,
            sculptDecodeVersion = 0L,
            eepWater = Env.DEFAULT_WATER,
            eye = Vec3(110f, 128f, 39f),
            drawDistanceMeters = 128f,
            lodFactor = 1f,
            deviceTier = DeviceTier.HIGH_END,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaver = false,
            resolveAssetFaces = { _, _ -> null },
            force = true,
        ) as SharedWaterPrimSyncCache.ReconcileResult.Updated

        renderer.sync(
            entries = outsideResult.waterEntries.map {
                GlesWaterPrimRenderer.Entry(it.plan, it.geometry, it.rotation, it.walls, it.underwater)
            },
            isEs3 = true,
            displacers = outsideResult.displacers,
        )
        val outsidePrim = renderer.activePrims.single()
        assertFalse("Standing below elevated aquarium level but outside footprint must remain above-water", outsidePrim.underwater)

        val outsideUniforms = GlesWaterUniformPolicy.resolvePrimUnderwater(outsidePrim, cameraZ = 39f, fogKS = 1.2f)
        assertFalse(outsideUniforms.isUnderwater)
        assertEquals(0f, outsideUniforms.meniscusFactor, 1e-5f)

        // Move camera inside the aquarium volume at (128, 128, 41.9) (just beneath waterLevel=42).
        val insideResult = cache.reconcile(
            nowMs = 1100L,
            waterPrims = waterPrims,
            scene = store,
            structuralVersion = 1L,
            meshDecodeVersion = 0L,
            sculptDecodeVersion = 0L,
            eepWater = Env.DEFAULT_WATER,
            eye = Vec3(128f, 128f, 41.9f),
            drawDistanceMeters = 128f,
            lodFactor = 1f,
            deviceTier = DeviceTier.HIGH_END,
            budgetTier = AdaptiveFrameGovernor.BudgetTier.FULL,
            batterySaver = false,
            resolveAssetFaces = { _, _ -> null },
            force = true,
        ) as SharedWaterPrimSyncCache.ReconcileResult.Updated

        renderer.sync(
            entries = insideResult.waterEntries.map {
                GlesWaterPrimRenderer.Entry(it.plan, it.geometry, it.rotation, it.walls, it.underwater)
            },
            isEs3 = true,
            displacers = insideResult.displacers,
        )
        val insidePrim = renderer.activePrims.single()
        assertTrue("Camera inside elevated aquarium volume must activate underwater", insidePrim.underwater)

        val insideUniforms = GlesWaterUniformPolicy.resolvePrimUnderwater(insidePrim, cameraZ = 41.9f, fogKS = 1.2f)
        assertTrue(insideUniforms.isUnderwater)
        assertEquals(1f, insideUniforms.volumetric, 1e-5f)
        assertTrue("Camera near prim waterline inside volume must produce positive meniscus", insideUniforms.meniscusFactor > 0f)
    }

    @Test
    fun waterPrimRendererFiltersDisplacersForRegionAndPrimsEvenWhenNoWaterPrimsExist() {
        val renderer = GlesWaterPrimRenderer(uploadFace = ::fakeUpload, destroyBuffer = {})
        val primId = UUID.randomUUID()

        val regionOnlyCut = makeDisplacerCut(10f, 10f, 20f, 20f, zMin = 18f, zMax = 22f, cut = DisplacerCut.REGION, wakeStrength = 5f)
        val primOnlyCut = makeDisplacerCut(30f, 30f, 40f, 40f, zMin = 28f, zMax = 34f, cut = DisplacerCut.PRIMS, wakeStrength = 7f)
        val bothCutAtRegion = makeDisplacerCut(50f, 50f, 58f, 58f, zMin = 19f, zMax = 21f, cut = DisplacerCut.BOTH, wakeStrength = 3f)
        val nonStraddlingCut = makeDisplacerCut(60f, 60f, 70f, 70f, zMin = 50f, zMax = 60f, cut = DisplacerCut.BOTH, wakeStrength = 9f)
        val allCuts = listOf(regionOnlyCut, primOnlyCut, bothCutAtRegion, nonStraddlingCut)

        // Scene with ONLY region displacers and zero water prims must retain region displacer cuts.
        renderer.sync(emptyList(), isEs3 = true, displacers = allCuts)
        assertEquals(0, renderer.activeCount)
        val regionCuts = renderer.regionDisplacerCuts(waterHeight = 20f)
        assertEquals(listOf(regionOnlyCut, bothCutAtRegion), regionCuts)

        // Scene with a water prim at waterLevel=31 receives only PRIMS/BOTH cuts straddling z=31.
        val primEntry = makeBoxEntry(
            id = primId,
            pos = Vec3(35f, 35f, 30f),
            scale = Vec3(12f, 12f, 2f),
            settings = WaterPrim.parseDescription(""),
            underwater = false,
        )
        renderer.sync(listOf(primEntry), isEs3 = true, displacers = allCuts)
        val cachedPrim = renderer.activePrims.single()
        assertEquals(listOf(primOnlyCut), cachedPrim.displacerCuts)
        assertEquals(listOf(regionOnlyCut, bothCutAtRegion), renderer.regionDisplacerCuts(waterHeight = 20f))

        // destroy() and resetAfterContextLoss() clear both prims and cached region displacers.
        renderer.destroy()
        assertTrue(renderer.regionDisplacerCuts(waterHeight = 20f).isEmpty())
    }

    @Test
    fun uniformPolicyResolvesRegionUnderwaterTransitionsAndPacksUpToFourDisplacers() {
        val above = GlesWaterUniformPolicy.resolveRegionUnderwater(
            cameraZ = 25f,
            waterHeight = 20f,
            rawFogDensity = 2.0f,
            fogModifier = 0.25,
            fogKS = 1.15f,
        )
        assertFalse(above.isUnderwater)
        assertEquals(0f, above.volumetric, 1e-5f)
        assertEquals(0f, above.meniscusFactor, 1e-5f)
        assertEquals(2.0f, above.fogDensity, 1e-5f)

        val submergedNearSurface = GlesWaterUniformPolicy.resolveRegionUnderwater(
            cameraZ = 19.95f,
            waterHeight = 20f,
            rawFogDensity = 2.0f,
            fogModifier = 0.25,
            fogKS = 1.15f,
        )
        assertTrue(submergedNearSurface.isUnderwater)
        assertEquals(1f, submergedNearSurface.snellStrength, 1e-5f)
        assertEquals(0f, submergedNearSurface.volumetric, 1e-5f)
        assertTrue("Camera within meniscus band must have positive meniscusFactor", submergedNearSurface.meniscusFactor > 0.5f)
        assertEquals(
            WaterFog.modifiedWaterFogDensity(2.0, 0.25, true).toFloat(),
            submergedNearSurface.fogDensity,
            1e-5f,
        )

        val rects = FloatArray(WaterPrimRender.MAX_DISPLACERS * 4)
        val wakes = FloatArray(WaterPrimRender.MAX_DISPLACERS)
        val cuts = (0 until 6).map { i ->
            makeDisplacerCut(
                minX = i * 10f,
                minY = i * 10f + 1f,
                maxX = i * 10f + 5f,
                maxY = i * 10f + 6f,
                zMin = 18f,
                zMax = 22f,
                cut = DisplacerCut.BOTH,
                wakeStrength = (i + 1).toFloat(),
            )
        }
        val packedCount = GlesWaterUniformPolicy.packDisplacers(cuts, rects, wakes)
        assertEquals(WaterPrimRender.MAX_DISPLACERS, packedCount)
        assertArrayEquals(floatArrayOf(1f, 2f, 3f, 4f), wakes, 1e-5f)
        assertArrayEquals(floatArrayOf(0f, 1f, 5f, 6f), rects.sliceArray(0..3), 1e-5f)
        assertArrayEquals(floatArrayOf(30f, 31f, 35f, 36f), rects.sliceArray(12..15), 1e-5f)

        val emptyCount = GlesWaterUniformPolicy.packDisplacers(emptyList(), rects, wakes)
        assertEquals(0, emptyCount)
        assertArrayEquals(FloatArray(4), wakes, 1e-5f)
        assertArrayEquals(FloatArray(16), rects, 1e-5f)
    }

    @Test
    fun uniformPolicyEnablesTerrainAndRipplesForRegionWaterAndAlwaysDisablesThemForWaterPrims() {
        val bothEnabled = GlesWaterUniformPolicy.resolveRegionSurfaceFlags(
            hasTerrainHeight = true,
            rippleActive = true,
        )
        assertEquals(1f, bothEnabled.useTerrainHeight, 1e-5f)
        assertEquals(1f, bothEnabled.useRippleMap, 1e-5f)

        val terrainOnly = GlesWaterUniformPolicy.resolveRegionSurfaceFlags(
            hasTerrainHeight = true,
            rippleActive = false,
        )
        assertEquals(1f, terrainOnly.useTerrainHeight, 1e-5f)
        assertEquals(0f, terrainOnly.useRippleMap, 1e-5f)

        val ripplesOnly = GlesWaterUniformPolicy.resolveRegionSurfaceFlags(
            hasTerrainHeight = false,
            rippleActive = true,
        )
        assertEquals(0f, ripplesOnly.useTerrainHeight, 1e-5f)
        assertEquals(1f, ripplesOnly.useRippleMap, 1e-5f)

        val neitherEnabled = GlesWaterUniformPolicy.resolveRegionSurfaceFlags(
            hasTerrainHeight = false,
            rippleActive = false,
        )
        assertEquals(0f, neitherEnabled.useTerrainHeight, 1e-5f)
        assertEquals(0f, neitherEnabled.useRippleMap, 1e-5f)

        val primFlags = GlesWaterUniformPolicy.resolvePrimSurfaceFlags()
        assertEquals(0f, primFlags.useTerrainHeight, 1e-5f)
        assertEquals(0f, primFlags.useRippleMap, 1e-5f)
    }

    @Test
    fun waterShaderDeclaresAndConsumesDynamicWavesTurbulenceWaveletNormalScaleAndRoughnessOnEs2AndEs3() {
        val requiredBase = GlesShaderCatalogTestFixtures.requiredUniforms(GlesShaderProgramId.WATER)
        for (uniform in listOf("uDynamicWaves", "uWaveletNormalScale", "uTurbulence")) {
            assertTrue("WATER fixture must require $uniform", uniform in requiredBase)
        }

        for (useEs3 in listOf(true, false)) {
            val label = if (useEs3) "ES 3.0" else "ES 2.0"
            val fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.WATER, useEs3 = useEs3).fragmentSource

            assertTrue("$label must declare uDynamicWaves", fs.contains("uniform float uDynamicWaves;"))
            assertTrue("$label must declare uWaveletNormalScale", fs.contains("uniform vec3 uWaveletNormalScale;"))
            assertTrue("$label must declare uTurbulence", fs.contains("uniform float uTurbulence;"))
            assertTrue(
                "$label must pass raw uTime to displacerCut",
                fs.contains("displacerCut(vWorldPos.xy, uDisplacerRect0, uDisplacerWakes.x, uTime, wakeSlope)"),
            )
            assertTrue(
                "$label must gate waveTime by uDynamicWaves",
                fs.contains("float waveTime = uTime * uDynamicWaves;"),
            )
            assertTrue(
                "$label must scroll uv1 using waveTime",
                fs.contains("uWaveDirs.xy * (waveTime * 0.08)"),
            )
            assertTrue(
                "$label must scroll uv2 using waveTime",
                fs.contains("uWaveDirs.zw * (waveTime * 0.06)"),
            )
            assertTrue(
                "$label must boost second wave layer by (1.0 + uTurbulence)",
                fs.contains("n2.xy * (1.0 + uTurbulence)"),
            )
            assertTrue(
                "$label must boost procedural wave slope by (1.0 + uTurbulence)",
                fs.contains("float turbScale = 1.0 + uTurbulence;"),
            )
            assertTrue(
                "$label must scale reflection normal by uWaveletNormalScale",
                fs.contains("vec3 nRefl = normalize(n * max(uWaveletNormalScale, vec3(0.0001)));"),
            )
            assertTrue(
                "$label must reflect viewDir using nRefl",
                fs.contains("vec3 reflDir = reflect(-viewDir, nRefl);"),
            )
            if (useEs3) {
                assertTrue(
                    "ES 3.0 must modulate glint roughness from uPlanarReflectionParams.x",
                    fs.contains("float waterRough = clamp(uPlanarReflectionParams.x, 0.03137, 1.0);"),
                )
                assertTrue(
                    "ES 3.0 planar reflection UV must use nRefl.xy",
                    fs.contains("vec3(nRefl.xy, 0.0)"),
                )
            } else {
                assertTrue("ES 2.0 must declare uWaterRoughness", fs.contains("uniform float uWaterRoughness;"))
                assertTrue(
                    "ES 2.0 must modulate glint roughness from uWaterRoughness",
                    fs.contains("float waterRough = clamp(uWaterRoughness, 0.03137, 1.0);"),
                )
                assertFalse("ES 2.0 must not use textureLod", fs.contains("textureLod("))
            }
        }
    }

    @Test
    fun waterPassStateTrackerBindsSkipsRedundantBindsHandlesFallbacksAndRestoresRegionState() {
        data class NormalBind(val glId: Int, val useNormalMap: Float, val flipY: Float)

        val normalBinds = ArrayList<NormalBind>()
        var lastTime = Float.NaN
        var lastDynamicWaves = Float.NaN
        var lastNormalScale = FloatArray(3)
        var lastTurbulence = Float.NaN
        var lastRoughness = Float.NaN
        var lastPlanarMaxLod = Float.NaN

        val sink = object : GlesWaterPassUniformSink {
            override fun bindNormalMap(glId: Int, useNormalMap: Float, flipY: Float) {
                normalBinds += NormalBind(glId, useNormalMap, flipY)
            }

            override fun setTime(timeSeconds: Float) {
                lastTime = timeSeconds
            }

            override fun setDynamicWaves(dynamicWaves: Float) {
                lastDynamicWaves = dynamicWaves
            }

            override fun setWaveletNormalScale(scale: FloatArray) {
                lastNormalScale = scale.copyOf()
            }

            override fun setTurbulence(turbulence: Float) {
                lastTurbulence = turbulence
            }

            override fun setRoughness(roughness: Float, planarMaxLod: Float) {
                lastRoughness = roughness
                lastPlanarMaxLod = planarMaxLod
            }
        }

        val renderer = GlesWaterPrimRenderer(uploadFace = ::fakeUpload, destroyBuffer = {})
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val id3 = UUID.randomUUID()
        val sharedNormId = UUID.fromString("22222222-3333-4444-5555-666666666661")
        renderer.sync(
            entries = listOf(
                makeBoxEntry(
                    id = id1,
                    pos = Vec3(100f, 100f, 25f),
                    scale = Vec3(8f, 8f, 2f),
                    settings = WaterPrim.parseDescription("m$sharedNormId n2.2,0.8,1.0 T0.75 l0.35 Y0 S1.5"),
                    underwater = false,
                ),
                makeBoxEntry(
                    id = id2,
                    pos = Vec3(115f, 100f, 25f),
                    scale = Vec3(8f, 8f, 2f),
                    settings = WaterPrim.parseDescription("m$sharedNormId n1.0,1.0,1.0 T0.25 l0.20 Y1 S0.5"),
                    underwater = false,
                ),
                makeBoxEntry(
                    id = id3,
                    pos = Vec3(130f, 100f, 25f),
                    scale = Vec3(8f, 8f, 2f),
                    settings = WaterPrim.parseDescription("T0.10 l0.05"),
                    underwater = false,
                ).let { e ->
                    e.copy(plan = e.plan.copy(params = e.plan.params.copy(normalMapId = FaceAppearance.NULL_ID)))
                },
            ),
            isEs3 = true,
        )
        val byId = renderer.activePrims.associateBy { it.objectId }
        val prim1 = byId.getValue(id1)
        val prim2 = byId.getValue(id2)
        val prim3 = byId.getValue(id3)

        val tracker = GlesWaterPassStateTracker()
        val whiteGlId = 99
        val regionNormGlId = 42
        val primSharedGlId = 77
        val regionScale = floatArrayOf(1.75f, 1.75f, 1.75f)
        val regionRoughness = 0.08f
        val regionMaxLod = 4.0f
        val frameTime = 12.5f

        // 1. Bind region ocean state.
        tracker.bindRegion(
            regionNormalGlId = regionNormGlId,
            regionNormalFlipY = false,
            fallbackWhiteGlId = whiteGlId,
            timeSeconds = frameTime,
            regionNormalScale = regionScale,
            regionRoughness = regionRoughness,
            regionPlanarMaxLod = regionMaxLod,
            sink = sink,
        )
        assertEquals(listOf(NormalBind(regionNormGlId, 1f, 0f)), normalBinds)
        assertEquals(frameTime, lastTime, 1e-5f)
        assertEquals(1f, lastDynamicWaves, 1e-5f)
        assertArrayEquals(regionScale, lastNormalScale, 1e-5f)
        assertEquals(0f, lastTurbulence, 1e-5f)
        assertEquals(regionRoughness, lastRoughness, 1e-5f)
        assertEquals(regionMaxLod, lastPlanarMaxLod, 1e-5f)

        // 2. Prim 1: dynamicWaves=false with timeScale=1.5 keeps uTime non-zero while uDynamicWaves=0.
        tracker.applyPrim(
            prim = prim1,
            primNormalGlId = primSharedGlId,
            primNormalFlipY = true,
            fallbackWhiteGlId = whiteGlId,
            timeSeconds = frameTime,
            sink = sink,
        )
        assertEquals(2, normalBinds.size)
        assertEquals(NormalBind(primSharedGlId, 1f, 1f), normalBinds.last())
        assertEquals(frameTime * 1.5f, lastTime, 1e-5f)
        assertEquals(0f, lastDynamicWaves, 1e-5f)
        assertArrayEquals(floatArrayOf(2.2f, 0.8f, 1.0f), lastNormalScale, 1e-5f)
        assertEquals(0.75f, lastTurbulence, 1e-5f)
        assertEquals(prim1.roughness, lastRoughness, 1e-5f)
        assertEquals(0f, lastPlanarMaxLod, 1e-5f)

        // 3. Prim 2: shares primSharedGlId/flipY=true -> skips redundant normal map bind, updates wave uniforms.
        tracker.applyPrim(
            prim = prim2,
            primNormalGlId = primSharedGlId,
            primNormalFlipY = true,
            fallbackWhiteGlId = whiteGlId,
            timeSeconds = frameTime,
            sink = sink,
        )
        assertEquals("Shared normal map binding must not rebind GL_TEXTURE0", 2, normalBinds.size)
        assertEquals(frameTime * 0.5f, lastTime, 1e-5f)
        assertEquals(1f, lastDynamicWaves, 1e-5f)
        assertArrayEquals(floatArrayOf(1.0f, 1.0f, 1.0f), lastNormalScale, 1e-5f)
        assertEquals(0.25f, lastTurbulence, 1e-5f)
        assertEquals(prim2.roughness, lastRoughness, 1e-5f)

        // 4. Prim 3: NULL_ID / uncached texture (glId=0) -> falls back to procedural waves without leaking region/prim1 texture.
        tracker.applyPrim(
            prim = prim3,
            primNormalGlId = 0,
            primNormalFlipY = false,
            fallbackWhiteGlId = whiteGlId,
            timeSeconds = frameTime,
            sink = sink,
        )
        assertEquals(3, normalBinds.size)
        assertEquals(NormalBind(whiteGlId, 0f, 0f), normalBinds.last())
        assertEquals(0.10f, lastTurbulence, 1e-5f)
        assertEquals(prim3.roughness, lastRoughness, 1e-5f)

        // 5. Restore region defaults after the prim loop.
        tracker.restoreRegion(
            timeSeconds = frameTime,
            regionNormalScale = regionScale,
            regionRoughness = regionRoughness,
            regionPlanarMaxLod = regionMaxLod,
            sink = sink,
        )
        assertEquals(4, normalBinds.size)
        assertEquals(NormalBind(regionNormGlId, 1f, 0f), normalBinds.last())
        assertEquals(frameTime, lastTime, 1e-5f)
        assertEquals(1f, lastDynamicWaves, 1e-5f)
        assertArrayEquals(regionScale, lastNormalScale, 1e-5f)
        assertEquals(0f, lastTurbulence, 1e-5f)
        assertEquals(regionRoughness, lastRoughness, 1e-5f)
        assertEquals(regionMaxLod, lastPlanarMaxLod, 1e-5f)
    }
}
