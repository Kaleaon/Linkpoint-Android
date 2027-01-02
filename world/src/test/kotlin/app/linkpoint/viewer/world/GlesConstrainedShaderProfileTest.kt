package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.scene.AlphaMode
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.viewer.world.gles.GlesDeviceTierSwitchResult
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesEglStatus
import app.linkpoint.viewer.world.gles.GlesPbrColorSpace
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProfile
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.isGlesClearcoatSheenAllowed
import app.linkpoint.viewer.world.gles.resolveGlesFaceMaterial
import app.linkpoint.viewer.world.gles.resolveGlesMaxPointLights
import app.linkpoint.viewer.world.gles.resolveGlesSoftwareRendererCapabilities
import app.linkpoint.viewer.world.gles.runGlesDeviceTierSwitch
import app.linkpoint.viewer.world.gles.runGlesShaderProfileSwitch
import app.linkpoint.viewer.world.gles.shouldUseGlesEs3TerrainShader
import app.linkpoint.viewer.world.gles.uploadGlesClearcoatSheenUniforms
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor.BudgetTier
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Pure-JVM behavioral unit tests for [GlesShaderProfile.CONSTRAINED] (`gles30_low`) shaders,
 * constrained point-light caps, terrain PBR array gating, runtime shader profile switching, and
 * layered PBR (`KHR_materials_clearcoat` / `KHR_materials_sheen`) uniform gating.
 */
class GlesConstrainedShaderProfileTest {

    @Test
    fun tierTransitionDefersGpuMutationUntilContextCurrentAndPreservesNewerRequest() {
        for (status in listOf(GlesEglStatus.NOT_READY, GlesEglStatus.SURFACE_ERROR, GlesEglStatus.CONTEXT_LOST)) {
            val signal = PendingDeviceTierSignal()
            var nonGlApplied = false
            var glApplied = false
            var recovered = false
            val _ = runGlesDeviceTierSwitch(
                nextTier = DeviceTier.CONSTRAINED,
                glInitialized = true,
                makeCurrentStatus = {
                    signal.request(DeviceTier.STANDARD)
                    status
                },
                applyNonGlState = { nonGlApplied = true },
                applyGlCleanup = { glApplied = true },
                onContextLost = { recovered = true },
                requeueTier = { tier ->
                    val _ = signal.requestIfAbsent(tier)
                },
            )
            assertFalse(glApplied)
            // Main coordinator applies non-GL state on CONTEXT_LOST so recovery
            // initGl picks up the new tier; NOT_READY/SURFACE_ERROR defer all.
            assertEquals(status == GlesEglStatus.CONTEXT_LOST, nonGlApplied)
            assertEquals(DeviceTier.STANDARD, signal.consume())
            assertEquals(status == GlesEglStatus.CONTEXT_LOST, recovered)
        }

        val signal = PendingDeviceTierSignal()
        var glApplied = false
        val _ = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = true,
            makeCurrentStatus = { GlesEglStatus.NOT_READY },
            applyNonGlState = { error("Unexpected non-GL apply") },
            applyGlCleanup = { glApplied = true },
            onContextLost = { error("Unexpected context loss") },
            requeueTier = { tier ->
                val _ = signal.requestIfAbsent(tier)
            },
        )
        assertFalse(glApplied)
        assertEquals(DeviceTier.CONSTRAINED, signal.consume())
        val _ = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = true,
            makeCurrentStatus = { GlesEglStatus.OK },
            applyNonGlState = {},
            applyGlCleanup = { glApplied = true },
            onContextLost = { error("Unexpected context loss") },
            requeueTier = { error("Unexpected retry") },
        )
        assertTrue(glApplied)
    }

    private fun sampleLayeredPbr(): ResolvedPbr = ResolvedPbr(
        baseColor = floatArrayOf(1f, 1f, 1f, 1f),
        metallic = 0.25f,
        roughness = 0.45f,
        emissive = floatArrayOf(0f, 0f, 0f),
        alphaMode = AlphaMode.OPAQUE,
        alphaCutoff = 0.5f,
        doubleSided = false,
        textures = emptyMap(),
        transforms = emptyMap(),
        clearcoatFactor = 0.8f,
        clearcoatRoughnessFactor = 0.15f,
        sheenColorFactor = floatArrayOf(0.75f, 0.35f, 0.55f),
        sheenRoughnessFactor = 0.4f,
    )

    @Test
    fun `STANDARD profile matches default shaderPair and instancedShaderPair output byte-for-byte`() {
        for (id in GlesShaderProgramId.entries) {
            val defaultEs3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val explicitStandardEs3 = GlesShaderCatalog.shaderPair(id, useEs3 = true, profile = GlesShaderProfile.STANDARD)
            assertEquals("$id STANDARD ES 3.0 pair must match default", defaultEs3, explicitStandardEs3)
            assertEquals("$id STANDARD ES 3.0 label", "gles30", explicitStandardEs3.glslVersionLabel)

            val defaultEs2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
            val explicitConstrainedEs2 = GlesShaderCatalog.shaderPair(id, useEs3 = false, profile = GlesShaderProfile.CONSTRAINED)
            assertEquals("$id ES 2.0 pair must be profile-independent", defaultEs2, explicitConstrainedEs2)
            assertEquals("$id ES 2.0 label", "gles20", explicitConstrainedEs2.glslVersionLabel)
        }

        for (id in GlesShaderCatalog.INSTANCED_PROGRAM_IDS) {
            val defaultInstanced = GlesShaderCatalog.instancedShaderPair(id)
            val explicitStandardInstanced = GlesShaderCatalog.instancedShaderPair(id, profile = GlesShaderProfile.STANDARD)
            assertNotNull("$id must provide an instanced ES 3.0 shader", defaultInstanced)
            assertEquals("$id STANDARD instanced pair must match default", defaultInstanced, explicitStandardInstanced)
            assertEquals("$id STANDARD instanced label", "gles30", explicitStandardInstanced!!.glslVersionLabel)
        }
    }

    @Test
    fun `CONSTRAINED ES 3_0 lit shaders strip clearcoat sheen probes mirrors MRT and cap lights at 8`() {
        val litPairs = listOf(
            "PRIM_LIT" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_LIT, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
            "PRIM_LIT_INSTANCED" to GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_LIT, profile = GlesShaderProfile.CONSTRAINED)!!,
            "RIGGED_MESH" to GlesShaderCatalog.shaderPair(GlesShaderProgramId.RIGGED_MESH, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED),
        )

        for ((label, pair) in litPairs) {
            assertEquals("$label must emit gles30_low version label", "gles30_low", pair.glslVersionLabel)
            val fs = pair.fragmentSource

            // Stripped layered PBR, probe, mirror, and MRT constructs.
            assertFalse("$label must omit evalClearcoatLight", fs.contains("evalClearcoatLight"))
            assertFalse("$label must omit evalSheenLight", fs.contains("evalSheenLight"))
            assertFalse("$label must omit applyClearcoatSheen", fs.contains("applyClearcoatSheen"))
            assertFalse("$label must omit evalPbrLightLayered", fs.contains("evalPbrLightLayered"))
            assertFalse("$label must omit uClearCoatParams", fs.contains("uClearCoatParams"))
            assertFalse("$label must omit uSheenParams", fs.contains("uSheenParams"))
            assertFalse("$label must omit local probe projection", fs.contains("uLocalProbeMap"))
            assertFalse("$label must omit planar mirror compositing", fs.contains("uMirrorMap"))
            assertFalse("$label must omit fragMaterial MRT output", fs.contains("fragMaterial"))
            assertFalse("$label must omit layout(location = 1)", fs.contains("layout(location = 1)"))

            // Retained ES 3.0 UBO layout and capped 8-light loops.
            assertTrue("$label must declare layout(location = 0) out vec4 fragColor", fs.contains("layout(location = 0) out vec4 fragColor;"))
            assertTrue("$label must preserve 24-slot FrameUniforms uLightPosRange", fs.contains("highp vec4 uLightPosRange[24];"))
            assertTrue("$label must preserve 24-slot FrameUniforms uLightColorInt", fs.contains("highp vec4 uLightColorInt[24];"))
            assertTrue("$label must cap static point-light loops at 8", fs.contains("for (int i = 0; i < 8; i++)"))
            assertFalse("$label must not loop up to 24 point lights", fs.contains("for (int i = 0; i < 24; i++)"))
            assertTrue("$label must retain base PBR evaluation", fs.contains("evalPbrLightF0("))
            assertTrue("$label must retain base sky IBL", fs.contains("uIblEnvMap"))

            // Non-PBR branch evaluates L2 SH irradiance without adding any extra texture fetches.
            val nonPbrBranch = fs.substringAfter("gFogInscatterAlpha = 1.0;")
            assertTrue("$label non-PBR branch must gate SH on uIblParams.x > 0.5", nonPbrBranch.contains("(uIblParams.x > 0.5)"))
            assertTrue(
                "$label non-PBR branch must evaluate evalShIrradiance(n)",
                nonPbrBranch.contains("evalShIrradiance(n) * (uIblParams.z * uIblAmbiance)"),
            )
            assertTrue(
                "$label non-PBR branch must retain hemisphere fallback",
                nonPbrBranch.contains("uAmbientColor * mix(0.74, 1.14, hemi)"),
            )
            assertFalse("$label non-PBR branch must not sample uIblEnvMap", nonPbrBranch.contains("uIblEnvMap"))
            assertFalse("$label non-PBR branch must not sample uBrdfLut", nonPbrBranch.contains("uBrdfLut"))
        }

        // Preserve 255-bone GPU skinning on CONSTRAINED ES 3.0 rigged meshes.
        val riggedVs = litPairs.first { it.first == "RIGGED_MESH" }.second.vertexSource
        assertTrue("CONSTRAINED RIGGED_MESH must keep 255-bone BoneUniforms UBO", riggedVs.contains("highp mat4 uBones[255];"))

        // Preserve static hardware instancing on CONSTRAINED ES 3.0 instanced prims.
        val instancedVs = litPairs.first { it.first == "PRIM_LIT_INSTANCED" }.second.vertexSource
        assertTrue("CONSTRAINED instanced PRIM_LIT must keep InstanceUniforms UBO", instancedVs.contains("InstanceUniforms"))
    }

    @Test
    fun `CONSTRAINED ES 3_0 PRIM_UNLIT and PARTICLE omit fragMaterial and cap point lights at 8`() {
        val unlitStd = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PRIM_UNLIT, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED)
        val unlitInst = GlesShaderCatalog.instancedShaderPair(GlesShaderProgramId.PRIM_UNLIT, profile = GlesShaderProfile.CONSTRAINED)!!
        for ((label, pair) in listOf("PRIM_UNLIT" to unlitStd, "PRIM_UNLIT_INSTANCED" to unlitInst)) {
            assertEquals("$label must emit gles30_low label", "gles30_low", pair.glslVersionLabel)
            assertTrue("$label must declare layout(location = 0) out vec4 fragColor", pair.fragmentSource.contains("layout(location = 0) out vec4 fragColor;"))
            assertFalse("$label must omit fragMaterial", pair.fragmentSource.contains("fragMaterial"))
            assertFalse("$label must omit layout(location = 1)", pair.fragmentSource.contains("layout(location = 1)"))
        }
        assertTrue("CONSTRAINED instanced PRIM_UNLIT must keep InstanceUniforms", unlitInst.vertexSource.contains("InstanceUniforms"))

        val particleLow = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PARTICLE, useEs3 = true, profile = GlesShaderProfile.CONSTRAINED)
        assertEquals("PARTICLE must emit gles30_low label", "gles30_low", particleLow.glslVersionLabel)
        assertTrue("PARTICLE must preserve 24-slot FrameUniforms UBO", particleLow.fragmentSource.contains("highp vec4 uLightPosRange[24];"))
        assertTrue("PARTICLE must cap point-light loop at 8", particleLow.fragmentSource.contains("for (int i = 0; i < 8; i++)"))
        assertFalse("PARTICLE must not loop up to 24 lights", particleLow.fragmentSource.contains("for (int i = 0; i < 24; i++)"))
        assertFalse("PARTICLE must omit fragMaterial", particleLow.fragmentSource.contains("fragMaterial"))

        val particleStd = GlesShaderCatalog.shaderPair(GlesShaderProgramId.PARTICLE, useEs3 = true, profile = GlesShaderProfile.STANDARD)
        assertTrue("STANDARD PARTICLE keeps 24-light loop", particleStd.fragmentSource.contains("for (int i = 0; i < 24; i++)"))
    }

    @Test
    fun `CONSTRAINED ES 3_0 SKY_CLOUDS compiles 1-tap shader and STANDARD ES 3_0 branches on uCloudQuality`() {
        assertTrue(
            "SKY_CLOUDS must be registered as profile-sensitive for runtime tier switching",
            GlesShaderProgramId.SKY_CLOUDS in GlesShaderCatalog.PROFILE_SENSITIVE_PROGRAM_IDS,
        )

        val constrainedClouds = GlesShaderCatalog.shaderPair(
            GlesShaderProgramId.SKY_CLOUDS,
            useEs3 = true,
            profile = GlesShaderProfile.CONSTRAINED,
        )
        assertEquals("CONSTRAINED SKY_CLOUDS must emit gles30_low label", "gles30_low", constrainedClouds.glslVersionLabel)
        val constrainedFs = constrainedClouds.fragmentSource
        assertFalse("CONSTRAINED SKY_CLOUDS must omit uCloudQuality uniform", constrainedFs.contains("uniform float uCloudQuality;"))
        assertFalse("CONSTRAINED SKY_CLOUDS must omit multi-tap disturbance fetches", constrainedFs.contains("disturbance"))
        assertFalse("CONSTRAINED SKY_CLOUDS must omit cirrus parallax fetches", constrainedFs.contains("cirrusPlane"))
        assertFalse("CONSTRAINED SKY_CLOUDS must omit cirrus compositing", constrainedFs.contains("cirrusAlpha"))
        assertFalse("CONSTRAINED SKY_CLOUDS must omit 3-tap sun march", constrainedFs.contains("sunStep"))
        assertFalse("CONSTRAINED SKY_CLOUDS must omit Beer-powder volumetric march", constrainedFs.contains("opticalDepth"))
        assertTrue("CONSTRAINED SKY_CLOUDS must evaluate highp hgPhase", constrainedFs.contains("highp float hgPhase(highp float cosTheta, highp float g)"))
        assertFalse("CONSTRAINED SKY_CLOUDS must replace legacy WindLight hazeGlow pow", constrainedFs.contains("pow(hazeGlow, uGlow.z)"))
        val constrainedMain = constrainedFs.substringAfter("void main()")
        assertEquals(
            "CONSTRAINED SKY_CLOUDS main() must invoke cloudNoise exactly once",
            1,
            Regex("\\bcloudNoise\\(").findAll(constrainedMain).count(),
        )
        assertTrue(
            "CONSTRAINED SKY_CLOUDS must preserve uLinearOutput HDR tone-map guard",
            constrainedFs.contains("if (uLinearOutput < 0.5) {\n        color = toneMapSky(color);\n    }"),
        )

        val standardClouds = GlesShaderCatalog.shaderPair(
            GlesShaderProgramId.SKY_CLOUDS,
            useEs3 = true,
            profile = GlesShaderProfile.STANDARD,
        )
        assertEquals("STANDARD SKY_CLOUDS must emit gles30 label", "gles30", standardClouds.glslVersionLabel)
        val standardFs = standardClouds.fragmentSource
        assertTrue("STANDARD SKY_CLOUDS must declare uCloudQuality uniform", standardFs.contains("uniform float uCloudQuality;"))
        assertEquals(
            "STANDARD SKY_CLOUDS must keep exactly 2 noise samplers",
            2,
            Regex("""uniform\s+sampler2D\s+\w+;""").findAll(standardFs).count(),
        )
        assertTrue(
            "STANDARD SKY_CLOUDS must branch on uCloudQuality > 0.5",
            Regex("if \\(uCloudQuality > 0\\.5\\)").findAll(standardFs).count() == 2,
        )
        assertTrue("STANDARD SKY_CLOUDS must retain 7-tap disturbance path", standardFs.contains("disturbance2"))
        assertTrue("STANDARD SKY_CLOUDS must declare highp hgPhase helper", standardFs.contains("highp float hgPhase(highp float cosTheta, highp float g)"))
        assertTrue("STANDARD SKY_CLOUDS must guard hgPhase denominator in highp", standardFs.contains("highp float denom = max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4);"))
        assertTrue("STANDARD SKY_CLOUDS must evaluate forward HG lobe", standardFs.contains("highp float hgForward = hgPhase(cosTheta, 0.72);"))
        assertTrue("STANDARD SKY_CLOUDS must evaluate broad HG lobe", standardFs.contains("highp float hgBroad = hgPhase(cosTheta, -0.20);"))
        assertTrue("STANDARD SKY_CLOUDS must blend dual-lobe HG at 0.70", standardFs.contains("highp float phaseScatter = mix(hgBroad, hgForward, 0.70) * 4.0 * uSunMoonGlow;"))
        assertTrue("STANDARD SKY_CLOUDS must gate hazeGlow by uSunMoonGlow < 1.0", standardFs.contains("float hazeGlow = (uSunMoonGlow < 1.0) ? 0.0 : (phaseScatter + 0.25);"))
        assertFalse("STANDARD SKY_CLOUDS must remove legacy WindLight hazeGlow pow", standardFs.contains("pow(hazeGlow, uGlow.z)"))
        assertTrue("STANDARD SKY_CLOUDS must compute highp cirrus parallax deck", standardFs.contains("highp vec2 cirrusPlane = dir.xy / (dir.z + 0.14);"))
        assertTrue("STANDARD SKY_CLOUDS must scroll cirrus UV slowly", standardFs.contains("cirrusUv += uCloudPosDensity1.xy * 0.35 + uCloudPosDensity2.xy * 0.15;"))
        assertTrue("STANDARD SKY_CLOUDS must use cirrus-aware early discard", standardFs.contains("if (alpha1 <= 0.001 && cirrusAlpha <= 0.001)"))
        assertTrue("STANDARD SKY_CLOUDS must evaluate 3-tap sun march tap1", standardFs.contains("cloudNoise(uv1 + sunStep * 0.0125).x"))
        assertTrue("STANDARD SKY_CLOUDS must evaluate 3-tap sun march tap2", standardFs.contains("cloudNoise(uv1 + sunStep * 0.0300).x"))
        assertTrue("STANDARD SKY_CLOUDS must evaluate 3-tap sun march tap3", standardFs.contains("cloudNoise(uv1 + sunStep * 0.0600).x"))
        assertTrue("STANDARD SKY_CLOUDS must compute Beer-Lambert attenuation", standardFs.contains("float beer = exp(-opticalDepth * 2.2);"))
        assertTrue("STANDARD SKY_CLOUDS must compute Schneider powder contrast", standardFs.contains("float powder = 1.0 - exp(-opticalDepth * 4.0);"))
        assertTrue("STANDARD SKY_CLOUDS must raise volumetric radiance range before doubling", standardFs.contains("volColor = clamp(volColor, vec3(0.0), vec3(4.0)) * 2.0;"))
        assertTrue("STANDARD SKY_CLOUDS must composite cirrus alpha over volumetric clouds", standardFs.contains("float combinedAlpha = alpha1 + cirrusAlpha * (1.0 - alpha1);"))
        assertTrue("STANDARD SKY_CLOUDS must preserve 8.0 linear HDR ceiling", standardFs.contains("color = clamp(volColor, vec3(0.0), vec3(8.0));"))
        assertTrue("STANDARD SKY_CLOUDS must include 1-tap fallback path", standardFs.contains("alpha2 = clamp(alpha1 * 0.6, 0.0, 1.0);"))
        assertTrue(
            "STANDARD SKY_CLOUDS must preserve uLinearOutput HDR tone-map guard",
            standardFs.contains("if (uLinearOutput < 0.5) {\n        color = toneMapSky(color);\n    }"),
        )
        assertTrue(
            "STANDARD SKY_CLOUDS must output premultiplied RGB using outAlpha",
            standardFs.contains("fragColor = vec4(color * outAlpha, outAlpha);"),
        )

        val es2Clouds = GlesShaderCatalog.shaderPair(
            GlesShaderProgramId.SKY_CLOUDS,
            useEs3 = false,
            profile = GlesShaderProfile.STANDARD,
        )
        val es2Fs = es2Clouds.fragmentSource
        assertFalse("ES 2.0 SKY_CLOUDS must not declare uCloudQuality", es2Fs.contains("uCloudQuality"))
        assertFalse("ES 2.0 SKY_CLOUDS must omit cirrus parallax fetches", es2Fs.contains("cirrusPlane"))
        assertFalse("ES 2.0 SKY_CLOUDS must omit 3-tap sun march", es2Fs.contains("sunStep"))
        assertTrue("ES 2.0 SKY_CLOUDS must evaluate HIGHP hgPhase", es2Fs.contains("HIGHP float hgPhase(HIGHP float cosTheta, HIGHP float g)"))
        val es2Main = es2Fs.substringAfter("void main()")
        assertEquals(
            "ES 2.0 SKY_CLOUDS main() must invoke cloudNoise exactly once",
            1,
            Regex("\\bcloudNoise\\(").findAll(es2Main).count(),
        )
    }

    @Test
    fun `resolveGlesMaxPointLights caps at 8 on CONSTRAINED ES 3_0 and 24 on STANDARD and HIGH_END`() {
        assertEquals(8, GlesShaderCatalog.maxPointLights(isEs3 = true, profile = GlesShaderProfile.CONSTRAINED))
        assertEquals(24, GlesShaderCatalog.maxPointLights(isEs3 = true, profile = GlesShaderProfile.STANDARD))
        assertEquals(8, GlesShaderCatalog.maxPointLights(isEs3 = false, profile = GlesShaderProfile.STANDARD))

        assertEquals(8, resolveGlesMaxPointLights(maxGlesLocalLights = 24, isEs3 = true, deviceTier = DeviceTier.CONSTRAINED))
        assertEquals(24, resolveGlesMaxPointLights(maxGlesLocalLights = 24, isEs3 = true, deviceTier = DeviceTier.STANDARD))
        assertEquals(24, resolveGlesMaxPointLights(maxGlesLocalLights = 24, isEs3 = true, deviceTier = DeviceTier.HIGH_END))
        assertEquals(5, resolveGlesMaxPointLights(maxGlesLocalLights = 5, isEs3 = true, deviceTier = DeviceTier.CONSTRAINED))
        assertEquals(8, resolveGlesMaxPointLights(maxGlesLocalLights = 24, isEs3 = false, deviceTier = DeviceTier.HIGH_END))

        val highBudget = ResolvedEffectsBudget(
            maxFilamentLocalLights = 24,
            maxGlesLocalLights = 24,
            maxLightRangeMeters = 64f,
            allowProjectorPrefetch = true,
            maxParticles = 256,
            particleStepDivisor = 1,
            maxWeatherDrops = 128,
            allowWeather = true,
            allowWeatherShelterQuery = true,
            weatherShelterCheckIntervalNs = 1_000_000_000L,
        )
        assertEquals(8, resolveGlesMaxPointLights(highBudget, isEs3 = true, deviceTier = DeviceTier.CONSTRAINED))
        assertEquals(24, resolveGlesMaxPointLights(highBudget, isEs3 = true, deviceTier = DeviceTier.STANDARD))
    }

    @Test
    fun `GlesRenderPassPolicy disables allowTerrainPbrArrays and useEs3TerrainShader on CONSTRAINED hardware GPUs`() {
        val constrainedHw = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = false,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertFalse("CONSTRAINED hardware GPU must disable allowTerrainPbrArrays", constrainedHw.allowTerrainPbrArrays)
        assertTrue("CONSTRAINED hardware GPU must keep allowEs3ShaderPipeline enabled", constrainedHw.allowEs3ShaderPipeline)
        assertFalse(
            "CONSTRAINED hardware GPU must disable useEs3TerrainShader",
            shouldUseGlesEs3TerrainShader(isEs3 = true, allowTerrainPbrArrays = constrainedHw.allowTerrainPbrArrays, deviceTier = DeviceTier.CONSTRAINED),
        )

        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val hw = resolveGlesSoftwareRendererCapabilities(
                isSoftwareRenderer = false,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertTrue("$tier hardware GPU must keep allowTerrainPbrArrays enabled", hw.allowTerrainPbrArrays)
            assertTrue(
                "$tier hardware GPU must keep useEs3TerrainShader enabled",
                shouldUseGlesEs3TerrainShader(isEs3 = true, allowTerrainPbrArrays = hw.allowTerrainPbrArrays, deviceTier = tier),
            )
            assertFalse(
                "$tier ES 2.0 must disable useEs3TerrainShader",
                shouldUseGlesEs3TerrainShader(isEs3 = false, allowTerrainPbrArrays = hw.allowTerrainPbrArrays, deviceTier = tier),
            )
        }
    }

    @Test
    fun `GlesShaderLibrary resolves CONSTRAINED profile records gles30_low and switches cleanly at runtime`() {
        var nextHandle = 1
        val destroyedHandles = mutableListOf<Int>()
        lateinit var lib: GlesShaderLibrary
        lib = GlesShaderLibrary(
            preferEs3 = true,
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 1,
            compilerDelegate = { id ->
                val pair = lib.resolvedShaderPair(id)
                val prog = GlesProgram(id, nextHandle++, pair.glslVersionLabel, GlesShaderCatalog.MAX_GPU_BONES_ES3)
                prog to MaterialCompileRecord(id.programName, pair.glslVersionLabel, pair.vertexSource.length + pair.fragmentSource.length, 1L, null)
            },
            instancedCompilerDelegate = { id ->
                val pair = lib.resolvedInstancedShaderPair(id)!!
                val prog = GlesProgram(id, nextHandle++, pair.glslVersionLabel, 0, usesFrameUbo = true, usesInstanceUbo = true)
                prog to MaterialCompileRecord("${id.programName}_instanced", pair.glslVersionLabel, pair.vertexSource.length + pair.fragmentSource.length, 1L, null)
            },
            programDestroyer = { destroyedHandles += it.handle },
        )

        assertEquals(GlesShaderProfile.STANDARD, lib.shaderProfile)
        assertTrue("STANDARD ES 3.0 library enables ES 3.0 terrain shader", lib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))

        lib.compileCore()
        assertNotNull(lib[GlesShaderProgramId.RIGGED_MESH])
        assertNotNull(lib[GlesShaderProgramId.PARTICLE])
        assertNotNull(lib.getInstanced(GlesShaderProgramId.PRIM_LIT))
        assertNotNull(lib.getInstanced(GlesShaderProgramId.PRIM_UNLIT))
        assertEquals("gles30", lib.peek(GlesShaderProgramId.TERRAIN)!!.glslVersionLabel)
        assertEquals("gles30", lib.peek(GlesShaderProgramId.PRIM_LIT)!!.glslVersionLabel)
        assertEquals("gles30", lib.peekInstanced(GlesShaderProgramId.PRIM_LIT)!!.glslVersionLabel)
        val skyHandleBefore = lib.peek(GlesShaderProgramId.SKY)!!.handle

        // Downgrade to CONSTRAINED: profile-sensitive programs (including TERRAIN) are destroyed and evicted, SKY remains cached.
        assertTrue(lib.updateShaderProfile(DeviceTier.CONSTRAINED))
        assertFalse("Repeated switch to same tier is a no-op", lib.updateShaderProfile(DeviceTier.CONSTRAINED))
        assertEquals(GlesShaderProfile.CONSTRAINED, lib.shaderProfile)
        assertFalse("CONSTRAINED hardware ES 3.0 library disables ES 3.0 terrain shader", lib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertEquals(7, destroyedHandles.size) // TERRAIN, PRIM_LIT, PRIM_UNLIT, RIGGED_MESH, PARTICLE + 2 instanced
        assertEquals(skyHandleBefore, lib.peek(GlesShaderProgramId.SKY)!!.handle)
        assertNull(lib.peek(GlesShaderProgramId.TERRAIN))
        assertNull(lib.peek(GlesShaderProgramId.PRIM_LIT))
        assertNull(lib.peekInstanced(GlesShaderProgramId.PRIM_LIT))

        // Recompiling under CONSTRAINED records gles20 for TERRAIN and gles30_low for ES 3.0 shaders in MaterialCompileRecord.
        lib.beginFrame(10)
        lib.compileCore()
        assertNotNull(lib[GlesShaderProgramId.RIGGED_MESH])
        assertNotNull(lib[GlesShaderProgramId.PARTICLE])
        assertNotNull(lib.getInstanced(GlesShaderProgramId.PRIM_LIT))
        assertNotNull(lib.getInstanced(GlesShaderProgramId.PRIM_UNLIT))
        assertEquals("gles20", lib.peek(GlesShaderProgramId.TERRAIN)!!.glslVersionLabel)
        assertEquals("gles30_low", lib.peek(GlesShaderProgramId.PRIM_LIT)!!.glslVersionLabel)
        assertEquals("gles30_low", lib.peek(GlesShaderProgramId.RIGGED_MESH)!!.glslVersionLabel)
        assertEquals("gles30_low", lib.peek(GlesShaderProgramId.PRIM_UNLIT)!!.glslVersionLabel)
        assertEquals("gles30_low", lib.peek(GlesShaderProgramId.PARTICLE)!!.glslVersionLabel)
        assertEquals("gles30_low", lib.peekInstanced(GlesShaderProgramId.PRIM_LIT)!!.glslVersionLabel)
        assertEquals("gles30_low", lib.peekInstanced(GlesShaderProgramId.PRIM_UNLIT)!!.glslVersionLabel)
        val lowRecords = lib.compileRecords().associateBy { it.name }
        assertEquals("gles20", lowRecords["gles_terrain"]?.source)
        assertEquals("gles30_low", lowRecords["gles_prim_lit"]?.source)
        assertEquals("gles30_low", lowRecords["gles_prim_lit_instanced"]?.source)
        assertEquals("gles30_low", lowRecords["gles_rigged_mesh"]?.source)
        assertEquals("gles30_low", lowRecords["gles_particle"]?.source)

        // Upgrade back to HIGH_END restores STANDARD profile and re-enables ES 3.0 terrain shader.
        assertTrue(lib.updateShaderProfile(DeviceTier.HIGH_END))
        assertEquals(GlesShaderProfile.STANDARD, lib.shaderProfile)
        assertTrue("Upgrading hardware GPU back to HIGH_END restores ES 3.0 terrain shader", lib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertNull("Upgrade must evict cached gles20 TERRAIN program", lib.peek(GlesShaderProgramId.TERRAIN))
        lib.beginFrame(10)
        assertEquals("gles30", lib[GlesShaderProgramId.TERRAIN]!!.glslVersionLabel)
        assertEquals("gles30", lib[GlesShaderProgramId.PRIM_LIT]!!.glslVersionLabel)

        // Hardware library initialized directly on CONSTRAINED starts with gles20 terrain and upgrades dynamically.
        val constrainedLib = GlesShaderLibrary(preferEs3 = true, deviceTier = DeviceTier.CONSTRAINED)
        assertEquals(GlesShaderProfile.CONSTRAINED, constrainedLib.shaderProfile)
        assertFalse(constrainedLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertEquals("gles20", constrainedLib.resolvedShaderPair(GlesShaderProgramId.TERRAIN).glslVersionLabel)
        assertEquals("gles30_low", constrainedLib.resolvedShaderPair(GlesShaderProgramId.PRIM_LIT).glslVersionLabel)
        assertTrue(constrainedLib.updateShaderProfile(DeviceTier.STANDARD))
        assertTrue(constrainedLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertEquals("gles30", constrainedLib.resolvedShaderPair(GlesShaderProgramId.TERRAIN).glslVersionLabel)

        // Software renderer (allowTerrainPbrArrays = false) and ES 2.0 (preferEs3 = false) stay on gles20 across all tiers.
        val swLib = GlesShaderLibrary(preferEs3 = true, deviceTier = DeviceTier.CONSTRAINED, allowTerrainPbrArrays = false)
        assertFalse(swLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertTrue(swLib.updateShaderProfile(DeviceTier.HIGH_END))
        assertFalse(swLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertEquals("gles20", swLib.resolvedShaderPair(GlesShaderProgramId.TERRAIN).glslVersionLabel)

        val es2Lib = GlesShaderLibrary(preferEs3 = false, deviceTier = DeviceTier.CONSTRAINED)
        assertFalse(es2Lib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertTrue(es2Lib.updateShaderProfile(DeviceTier.HIGH_END))
        assertFalse(es2Lib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertEquals("gles20", es2Lib.resolvedShaderPair(GlesShaderProgramId.TERRAIN).glslVersionLabel)
    }

    @Test
    fun `runGlesDeviceTierSwitch guards GPU cleanup across OK CONTEXT_LOST NOT_READY SURFACE_ERROR and uninitialized GL`() {
        // 1. glInitialized = false -> updates non-GL state only, never touches EGL or GL cleanup.
        val events = mutableListOf<String>()
        val uninitResult = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = false,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.OK
            },
            applyNonGlState = { events += "nonGl:$it" },
            applyGlCleanup = { events += "gl:$it" },
            onContextLost = { events += "contextLost" },
            requeueTier = { events += "requeue:$it" },
        )
        assertEquals(GlesDeviceTierSwitchResult.APPLIED_NON_GL_ONLY, uninitResult)
        assertEquals(listOf("nonGl:CONSTRAINED"), events)

        // 2. OK -> single makeCurrent, then non-GL state and GL cleanup.
        events.clear()
        val okResult = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = true,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.OK
            },
            applyNonGlState = { events += "nonGl:$it" },
            applyGlCleanup = { events += "gl:$it" },
            onContextLost = { events += "contextLost" },
            requeueTier = { events += "requeue:$it" },
        )
        assertEquals(GlesDeviceTierSwitchResult.APPLIED_WITH_GL, okResult)
        assertEquals(listOf("makeCurrent", "nonGl:CONSTRAINED", "gl:CONSTRAINED"), events)

        // 3. CONTEXT_LOST -> updates non-GL state then delegates to onContextLost without issuing GL deletes.
        events.clear()
        val lostResult = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.STANDARD,
            glInitialized = true,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.CONTEXT_LOST
            },
            applyNonGlState = { events += "nonGl:$it" },
            applyGlCleanup = { events += "gl:$it" },
            onContextLost = { events += "contextLost" },
            requeueTier = { events += "requeue:$it" },
        )
        assertEquals(GlesDeviceTierSwitchResult.CONTEXT_LOST, lostResult)
        assertEquals(listOf("makeCurrent", "nonGl:STANDARD", "contextLost"), events)

        // 4. NOT_READY -> defers and re-queues tier without committing non-GL state or issuing GL deletes.
        events.clear()
        val notReadyResult = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.CONSTRAINED,
            glInitialized = true,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.NOT_READY
            },
            applyNonGlState = { events += "nonGl:$it" },
            applyGlCleanup = { events += "gl:$it" },
            onContextLost = { events += "contextLost" },
            requeueTier = { events += "requeue:$it" },
        )
        assertEquals(GlesDeviceTierSwitchResult.DEFERRED, notReadyResult)
        assertEquals(listOf("makeCurrent", "requeue:CONSTRAINED"), events)

        // 5. SURFACE_ERROR -> defers and re-queues tier without committing non-GL state or issuing GL deletes.
        events.clear()
        val surfaceErrorResult = runGlesDeviceTierSwitch(
            nextTier = DeviceTier.HIGH_END,
            glInitialized = true,
            makeCurrentStatus = {
                events += "makeCurrent"
                GlesEglStatus.SURFACE_ERROR
            },
            applyNonGlState = { events += "nonGl:$it" },
            applyGlCleanup = { events += "gl:$it" },
            onContextLost = { events += "contextLost" },
            requeueTier = { events += "requeue:$it" },
        )
        assertEquals(GlesDeviceTierSwitchResult.DEFERRED, surfaceErrorResult)
        assertEquals(listOf("makeCurrent", "requeue:HIGH_END"), events)
    }

    @Test
    fun `software renderer preserves useEs3TerrainShader false when upgrading from CONSTRAINED to STANDARD`() {
        val swLib = GlesShaderLibrary(
            preferEs3 = true,
            deviceTier = DeviceTier.CONSTRAINED,
            allowTerrainPbrArrays = false,
        )
        assertFalse(swLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
        assertEquals("gles20", swLib.resolvedShaderPair(GlesShaderProgramId.TERRAIN).glslVersionLabel)

        assertTrue(swLib.updateShaderProfile(DeviceTier.STANDARD))
        assertEquals(GlesShaderProfile.STANDARD, swLib.shaderProfile)
        assertFalse(
            "Software renderer must preserve useEs3TerrainShader = false after upgrading to STANDARD",
            swLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN),
        )
        assertEquals("gles20", swLib.resolvedShaderPair(GlesShaderProgramId.TERRAIN).glslVersionLabel)
    }

    @Test
    fun `runGlesShaderProfileSwitch coordinates EGL makeCurrent and handles CONTEXT_LOST and NOT_READY`() {
        var switchedTo: DeviceTier? = null
        var contextLostCount = 0

        // Same profile -> no-op without touching EGL.
        assertFalse(
            runGlesShaderProfileSwitch(
                nextTier = DeviceTier.HIGH_END,
                currentProfile = GlesShaderProfile.STANDARD,
                glInitialized = true,
                makeCurrentStatus = { error("Should not call makeCurrent when profile unchanged") },
                switchProfile = { switchedTo = it },
                onContextLost = { contextLostCount++ },
            ),
        )

        // NOT_READY -> returns false without switching or triggering context lost.
        assertFalse(
            runGlesShaderProfileSwitch(
                nextTier = DeviceTier.CONSTRAINED,
                currentProfile = GlesShaderProfile.STANDARD,
                glInitialized = true,
                makeCurrentStatus = { GlesEglStatus.NOT_READY },
                switchProfile = { switchedTo = it },
                onContextLost = { contextLostCount++ },
            ),
        )
        assertNull(switchedTo)
        assertEquals(0, contextLostCount)

        // CONTEXT_LOST -> notifies onContextLost.
        assertFalse(
            runGlesShaderProfileSwitch(
                nextTier = DeviceTier.CONSTRAINED,
                currentProfile = GlesShaderProfile.STANDARD,
                glInitialized = true,
                makeCurrentStatus = { GlesEglStatus.CONTEXT_LOST },
                switchProfile = { switchedTo = it },
                onContextLost = { contextLostCount++ },
            ),
        )
        assertNull(switchedTo)
        assertEquals(1, contextLostCount)

        // OK -> switches profile cleanly.
        assertTrue(
            runGlesShaderProfileSwitch(
                nextTier = DeviceTier.CONSTRAINED,
                currentProfile = GlesShaderProfile.STANDARD,
                glInitialized = true,
                makeCurrentStatus = { GlesEglStatus.OK },
                switchProfile = { switchedTo = it },
                onContextLost = { contextLostCount++ },
            ),
        )
        assertEquals(DeviceTier.CONSTRAINED, switchedTo)
    }

    @Test
    fun `clearcoat and sheen policy gates face material resolution and draw-submission uniform uploads`() {
        assertTrue(isGlesClearcoatSheenAllowed(DeviceTier.STANDARD, false, BudgetTier.FULL, false))
        assertTrue(isGlesClearcoatSheenAllowed(DeviceTier.HIGH_END, false, BudgetTier.BALANCED, false))
        assertFalse(isGlesClearcoatSheenAllowed(DeviceTier.CONSTRAINED, false, BudgetTier.FULL, false))
        assertFalse(isGlesClearcoatSheenAllowed(DeviceTier.STANDARD, true, BudgetTier.FULL, false))
        assertFalse(isGlesClearcoatSheenAllowed(DeviceTier.HIGH_END, false, BudgetTier.CONSERVE, false))
        assertFalse(isGlesClearcoatSheenAllowed(DeviceTier.HIGH_END, false, BudgetTier.FULL, true))

        val pbr = sampleLayeredPbr()
        val allowedMat = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false, allowClearcoatSheen = true)
        assertEquals(0.8f, allowedMat.clearcoatFactor, 1e-6f)
        assertEquals(0.75f, allowedMat.sheenColorR, 1e-6f)

        val gatedMat = resolveGlesFaceMaterial(pbr = pbr, legacyMaterial = null, isJelly = false, allowClearcoatSheen = false)
        assertTrue(gatedMat.isPbr)
        assertEquals(0f, gatedMat.clearcoatFactor, 1e-6f)
        assertEquals(0f, gatedMat.clearcoatRoughnessFactor, 1e-6f)
        assertEquals(0f, gatedMat.sheenColorR, 1e-6f)
        assertEquals(0f, gatedMat.sheenColorG, 1e-6f)
        assertEquals(0f, gatedMat.sheenColorB, 1e-6f)
        assertEquals(0f, gatedMat.sheenRoughnessFactor, 1e-6f)

        // Draw submission clamps to zero under battery saver / CONSERVE / thermal throttling / CONSTRAINED.
        val shadowState = GlesDrawShadowState()
        val uploadedCoat = mutableListOf<Triple<Int, Float, Float>>()
        val uploadedSheen = mutableListOf<List<Float>>()

        uploadGlesClearcoatSheenUniforms(
            drawShadowState = shadowState,
            clearCoatLoc = 10,
            sheenLoc = 11,
            clearcoatFactor = 0.8f,
            clearcoatRoughnessFactor = 0.15f,
            sheenColorR = 0.75f,
            sheenColorG = 0.35f,
            sheenColorB = 0.55f,
            sheenRoughnessFactor = 0.4f,
            allowClearcoatSheen = false,
            uploadClearCoat = { loc, f, r -> uploadedCoat += Triple(loc, f, r) },
            uploadSheen = { _, r, g, b, rough -> uploadedSheen += listOf(r, g, b, rough) },
        )
        assertEquals(listOf(Triple(10, 0f, 0f)), uploadedCoat)
        assertEquals(listOf(listOf(0f, 0f, 0f, 0f)), uploadedSheen)

        // When pressure clears, full clearcoat & sheen upload immediately.
        uploadGlesClearcoatSheenUniforms(
            drawShadowState = shadowState,
            clearCoatLoc = 10,
            sheenLoc = 11,
            clearcoatFactor = 0.8f,
            clearcoatRoughnessFactor = 0.15f,
            sheenColorR = 0.75f,
            sheenColorG = 0.35f,
            sheenColorB = 0.55f,
            sheenRoughnessFactor = 0.4f,
            allowClearcoatSheen = true,
            uploadClearCoat = { loc, f, r -> uploadedCoat += Triple(loc, f, r) },
            uploadSheen = { _, r, g, b, rough -> uploadedSheen += listOf(r, g, b, rough) },
        )
        assertEquals(2, uploadedCoat.size)
        assertEquals(Triple(10, 0.8f, 0.15f), uploadedCoat[1])
        assertEquals(2, uploadedSheen.size)
        assertEquals(listOf(0.75f, 0.35f, 0.55f, 0.4f), uploadedSheen[1])

        // Missing uniform locations (-1 on gles30_low / ES 2.0) skip uploads completely.
        uploadedCoat.clear()
        uploadedSheen.clear()
        uploadGlesClearcoatSheenUniforms(
            drawShadowState = GlesDrawShadowState(),
            clearCoatLoc = -1,
            sheenLoc = -1,
            clearcoatFactor = 0.8f,
            clearcoatRoughnessFactor = 0.15f,
            sheenColorR = 0.75f,
            sheenColorG = 0.35f,
            sheenColorB = 0.55f,
            sheenRoughnessFactor = 0.4f,
            allowClearcoatSheen = true,
            uploadClearCoat = { loc, f, r -> uploadedCoat += Triple(loc, f, r) },
            uploadSheen = { _, r, g, b, rough -> uploadedSheen += listOf(r, g, b, rough) },
        )
        assertTrue("uClearCoatParamsLoc == -1 must skip upload", uploadedCoat.isEmpty())
        assertTrue("uSheenParamsLoc == -1 must skip upload", uploadedSheen.isEmpty())
    }

    @Test
    fun `GlesProgram isEs3Shader tracks ES 3_0 standard and constrained dialects and rejects ES 2_0 and fallback`() {
        assertTrue(GlesShaderCatalog.isEs3VersionLabel("gles30"))
        assertTrue(GlesShaderCatalog.isEs3VersionLabel("gles30_low"))
        assertFalse(GlesShaderCatalog.isEs3VersionLabel("gles20"))
        assertFalse(GlesShaderCatalog.isEs3VersionLabel("gles20_fallback"))
        assertFalse(GlesShaderCatalog.isEs3VersionLabel("gles300"))

        val standardProg = GlesProgram(GlesShaderProgramId.PRIM_LIT, 1, "gles30", GlesShaderCatalog.MAX_GPU_BONES_ES3)
        val constrainedProg = GlesProgram(GlesShaderProgramId.PRIM_LIT, 2, "gles30_low", GlesShaderCatalog.MAX_GPU_BONES_ES3)
        val constrainedInstancedProg =
            GlesProgram(
                id = GlesShaderProgramId.PRIM_LIT,
                handle = 3,
                glslVersionLabel = "gles30_low",
                maxBones = 0,
                usesFrameUbo = true,
                usesInstanceUbo = true,
            )
        val es2Prog = GlesProgram(GlesShaderProgramId.PRIM_LIT, 4, "gles20", GlesShaderCatalog.MAX_GPU_BONES_ES2)
        val fallbackProg = GlesProgram(GlesShaderProgramId.PRIM_LIT, 5, "gles20_fallback", GlesShaderCatalog.MAX_GPU_BONES_ES2)

        assertTrue("gles30 must report isEs3Shader = true", standardProg.isEs3Shader)
        assertTrue("gles30_low must report isEs3Shader = true", constrainedProg.isEs3Shader)
        assertTrue("gles30_low instanced must report isEs3Shader = true", constrainedInstancedProg.isEs3Shader)
        assertFalse("gles20 must report isEs3Shader = false", es2Prog.isEs3Shader)
        assertFalse("gles20_fallback must report isEs3Shader = false", fallbackProg.isEs3Shader)
    }

    @Test
    fun `GlesPbrColorSpace preserves linear uniforms for gles30_low single and instanced programs and sRGB-encodes gles20 and fallback`() {
        val pbrItem =
            GlesDrawItem(
                localId = 1L,
                mesh = "prim_pbr",
                modelMatrix = FloatArray(16),
                textureGlId = 0,
                colorR = 0.5f,
                colorG = 0.2f,
                colorB = 0.05f,
                colorA = 0.75f,
                isPbr = true,
                emissiveR = 0.3f,
                emissiveG = 0.0f,
                emissiveB = 0.6f,
            )
        val legacySpecItem =
            GlesDrawItem(
                localId = 2L,
                mesh = "prim_legacy_spec",
                modelMatrix = FloatArray(16),
                textureGlId = 0,
                colorR = 0.4f,
                colorG = 0.25f,
                colorB = 0.1f,
                colorA = 0.9f,
                isPbr = false,
                legacySpecularMode = true,
            )

        val constrainedSingle = GlesProgram(GlesShaderProgramId.PRIM_LIT, 10, "gles30_low", GlesShaderCatalog.MAX_GPU_BONES_ES3)
        val constrainedInstanced =
            GlesProgram(
                id = GlesShaderProgramId.PRIM_LIT,
                handle = 11,
                glslVersionLabel = "gles30_low",
                maxBones = 0,
                usesFrameUbo = true,
                usesInstanceUbo = true,
            )
        val es2Prog = GlesProgram(GlesShaderProgramId.PRIM_LIT, 12, "gles20", GlesShaderCatalog.MAX_GPU_BONES_ES2)
        val fallbackProg = GlesProgram(GlesShaderProgramId.PRIM_LIT, 13, "gles20_fallback", GlesShaderCatalog.MAX_GPU_BONES_ES2)

        val colorBuf = FloatArray(4)
        val emissiveBuf = FloatArray(3)

        // Constrained ES 3.0 single and instanced draws preserve linear PBR, legacy specular, and emissive RGB.
        val isEs3Context = true
        for (prog in listOf(constrainedSingle, constrainedInstanced)) {
            val itemUsesEs3Shader = isEs3Context && prog.isEs3Shader
            assertTrue("${prog.glslVersionLabel} must evaluate itemUsesEs3Shader = true", itemUsesEs3Shader)

            GlesPbrColorSpace.resolveColorUniform(pbrItem, itemUsesEs3Shader, colorBuf)
            assertEquals(0.5f, colorBuf[0], 1e-6f)
            assertEquals(0.2f, colorBuf[1], 1e-6f)
            assertEquals(0.05f, colorBuf[2], 1e-6f)
            assertEquals(0.75f, colorBuf[3], 1e-6f)

            GlesPbrColorSpace.resolveColorUniform(legacySpecItem, itemUsesEs3Shader, colorBuf)
            assertEquals(0.4f, colorBuf[0], 1e-6f)
            assertEquals(0.25f, colorBuf[1], 1e-6f)
            assertEquals(0.1f, colorBuf[2], 1e-6f)
            assertEquals(0.9f, colorBuf[3], 1e-6f)

            GlesPbrColorSpace.resolveEmissiveUniform(pbrItem, itemUsesEs3Shader, emissiveBuf)
            assertEquals(0.3f, emissiveBuf[0], 1e-6f)
            assertEquals(0.0f, emissiveBuf[1], 1e-6f)
            assertEquals(0.6f, emissiveBuf[2], 1e-6f)
        }

        // ES 2.0 and ES 2.0 fallback (even on an ES 3.0 context) CPU sRGB-encode linear PBR, legacy specular, and emissive RGB.
        for ((isEs3Context, prog) in listOf(false to es2Prog, true to fallbackProg)) {
            val itemUsesEs3Shader = isEs3Context && prog.isEs3Shader
            assertFalse("${prog.glslVersionLabel} must evaluate itemUsesEs3Shader = false", itemUsesEs3Shader)

            GlesPbrColorSpace.resolveColorUniform(pbrItem, itemUsesEs3Shader, colorBuf)
            assertEquals(DynamicSH.linearToSrgb(0.5).toFloat(), colorBuf[0], 1e-6f)
            assertEquals(DynamicSH.linearToSrgb(0.2).toFloat(), colorBuf[1], 1e-6f)
            assertEquals(DynamicSH.linearToSrgb(0.05).toFloat(), colorBuf[2], 1e-6f)
            assertEquals(0.75f, colorBuf[3], 1e-6f)

            GlesPbrColorSpace.resolveColorUniform(legacySpecItem, itemUsesEs3Shader, colorBuf)
            assertEquals(DynamicSH.linearToSrgb(0.4).toFloat(), colorBuf[0], 1e-6f)
            assertEquals(DynamicSH.linearToSrgb(0.25).toFloat(), colorBuf[1], 1e-6f)
            assertEquals(DynamicSH.linearToSrgb(0.1).toFloat(), colorBuf[2], 1e-6f)
            assertEquals(0.9f, colorBuf[3], 1e-6f)

            GlesPbrColorSpace.resolveEmissiveUniform(pbrItem, itemUsesEs3Shader, emissiveBuf)
            assertEquals(DynamicSH.linearToSrgb(0.3).toFloat(), emissiveBuf[0], 1e-6f)
            assertEquals(0.0f, emissiveBuf[1], 1e-6f)
            assertEquals(DynamicSH.linearToSrgb(0.6).toFloat(), emissiveBuf[2], 1e-6f)
        }
    }
}
