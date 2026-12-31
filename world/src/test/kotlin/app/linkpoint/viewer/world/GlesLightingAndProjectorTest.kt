package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.DEFERRED_LIGHT_FALLOFF
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LIGHT_MAX_FALLOFF
import app.linkpoint.core.scene.LIGHT_MIN_FALLOFF
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.legacyDistanceAttenuation
import app.linkpoint.viewer.world.gles.GLES_PROJECTOR_SHADOW_BIAS
import app.linkpoint.viewer.world.gles.GLES_PROJECTOR_SHADOW_MAP_SIZE
import app.linkpoint.viewer.world.gles.GLES_PROJECTOR_SHADOW_STRENGTH
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesLightSceneEntry
import app.linkpoint.viewer.world.gles.GlesLightUniform
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesProjectorShadowSlotCache
import app.linkpoint.viewer.world.gles.GlesProjectorTextureHandle
import app.linkpoint.viewer.world.gles.GlesProjectorUniformBuffers
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.buildGlesProjectorShadowViewProj
import app.linkpoint.viewer.world.gles.clearGlesActiveProjectors
import app.linkpoint.viewer.world.gles.collectActiveGlesProjectorTextures
import app.linkpoint.viewer.world.gles.collectGlesProjectorShadowCasters
import app.linkpoint.viewer.world.gles.computeGlesShadowTargetBytes
import app.linkpoint.viewer.world.gles.evaluateGlesProjectorShadowAtlasPcf
import app.linkpoint.viewer.world.gles.evaluateGlesProjectorShadowVisibility
import app.linkpoint.viewer.world.gles.hasGlesProjectorShadowParamsChanged
import app.linkpoint.viewer.world.gles.packGlesPointLightUniforms
import app.linkpoint.viewer.world.gles.projectGlesProjectorShadowPoint
import app.linkpoint.viewer.world.gles.resolveGlesMaxPointLights
import app.linkpoint.viewer.world.gles.resolveGlesProjectorBudget
import app.linkpoint.viewer.world.gles.resolveGlesProjectorShadowPrograms
import app.linkpoint.viewer.world.gles.resolveGlesProjectorShadowSlotSize
import app.linkpoint.viewer.world.gles.resolveGlesProjectorShadowTextureUnit
import app.linkpoint.viewer.world.gles.resolveGlesSpotProjectors
import app.linkpoint.viewer.world.gles.scrubGlesActiveProjectorsOnTextureDestroy
import app.linkpoint.viewer.world.gles.shouldRedrawGlesProjectorShadowMap
import app.linkpoint.viewer.world.gles.shouldRenderGlesProjectorShadowMap
import app.linkpoint.viewer.world.gles.spotProjectorDiffuseHelperSnippet
import app.linkpoint.viewer.world.gles.spotProjectorPbrHelperSnippet
import app.linkpoint.viewer.world.shared.ResolvedEffectsBudget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.tan

/**
 * Unit tests for OpenGL ES procedural reflection IBL, matte non-PBR prim diffuse shading,
 * terrain local point-light evaluation, and bounded SpotProjector extraction/budgeting.
 */
class GlesLightingAndProjectorTest {
    private fun effectsBudget(
        maxGlesLocalLights: Int = 8,
        maxLightRangeMeters: Float = 64f,
        allowProjectorPrefetch: Boolean = true,
    ): ResolvedEffectsBudget = ResolvedEffectsBudget(
        maxFilamentLocalLights = 16,
        maxGlesLocalLights = maxGlesLocalLights,
        maxLightRangeMeters = maxLightRangeMeters,
        allowProjectorPrefetch = allowProjectorPrefetch,
        maxParticles = 512,
        particleStepDivisor = 1,
        maxWeatherDrops = 128,
        allowWeather = true,
        allowWeatherShelterQuery = true,
        weatherShelterCheckIntervalNs = 350_000_000L,
    )

    private fun lightEntry(
        localId: Long,
        position: Vec3,
        radius: Float = 10f,
        intensity: Float = 1f,
        lightImage: LightImageParams? = null,
        rotation: Quat = Quat.IDENTITY,
        scale: Vec3 = Vec3(0.5f, 0.5f, 0.5f),
    ): GlesLightSceneEntry = GlesLightSceneEntry(
        localId = localId,
        position = position,
        rotation = rotation,
        scale = scale,
        light = LightParams(
            colorR = 1f,
            colorG = 0.9f,
            colorB = 0.8f,
            radius = radius,
            falloff = 0.5f,
            cutoff = 0f,
            intensity = intensity,
        ),
        lightImage = lightImage,
    )

    @Test
    fun terrainShaderDeclaresAndEvaluatesLocalPointLightsInEs3AndEs2() {
        val es3 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true)
        val es2 = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = false)

        // ES 3.0 uses FrameUniforms UBO for PBR local point lights + PBR ES 3.0 spotlight projectors.
        assertTrue("ES3 TERRAIN VS must declare FrameUniforms", es3.vertexSource.contains("layout(std140) uniform FrameUniforms"))
        assertTrue("ES3 TERRAIN FS must declare FrameUniforms", es3.fragmentSource.contains("layout(std140) uniform FrameUniforms"))
        assertTrue("ES3 TERRAIN FS must loop over uLightCount", es3.fragmentSource.contains("if (i >= uLightCount) break;"))
        assertTrue("ES3 TERRAIN FS must evaluate uLightPosRange", es3.fragmentSource.contains("uLightPosRange[i].xyz - vWorldPos"))
        assertTrue(
            "ES3 TERRAIN FS must shade local point lights with evalPbrLightF0 and SL falloff",
            es3.fragmentSource.contains("float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);") &&
                es3.fragmentSource.contains("direct += evalPbrLightF0(n, viewDir, pDir, uLightColorInt[i].rgb * (att * 2.2), albedoLin, metallic, roughness, F0);"),
        )
        assertTrue(
            "ES3 TERRAIN FS must evaluate ES3 spot projectors with evalSpotProjectorsPbr",
            es3.fragmentSource.contains("direct += evalSpotProjectorsPbr(vWorldPos, n, viewDir, albedoLin, metallic, roughness, F0, ao);"),
        )
        assertFalse(
            "ES3 TERRAIN FS must not fall back to diffuse-only evalSpotProjectorsDiffuse",
            es3.fragmentSource.contains("evalSpotProjectorsDiffuse("),
        )

        // ES 2.0 declares standalone point-light uniform arrays and evaluates them without FrameUniforms or projectors.
        assertTrue("ES2 TERRAIN FS must declare uLightCount", es2.fragmentSource.contains("uniform int uLightCount;"))
        assertTrue(
            "ES2 TERRAIN FS must declare uLightPosRange",
            es2.fragmentSource.contains("uniform HIGHP vec4 uLightPosRange[${GlesShaderCatalog.MAX_POINT_LIGHTS_ES2}];"),
        )
        assertTrue(
            "ES2 TERRAIN FS must declare uLightColorInt",
            es2.fragmentSource.contains("uniform vec4 uLightColorInt[${GlesShaderCatalog.MAX_POINT_LIGHTS_ES2}];"),
        )
        assertTrue("ES2 TERRAIN FS must loop over uLightCount", es2.fragmentSource.contains("if (i >= uLightCount) break;"))
        assertTrue(
            "ES2 TERRAIN FS must evaluate SL falloff and accumulate premultiplied uLightColorInt",
            es2.fragmentSource.contains("float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);") &&
                es2.fragmentSource.contains("accum += uLightColorInt[i].rgb * (att * (0.25 + 0.75 * pNdl));"),
        )
        assertFalse("ES2 TERRAIN FS must not declare uProjCount", es2.fragmentSource.contains("uProjCount"))
        assertFalse("ES2 TERRAIN FS must not declare uProjShadowMap", es2.fragmentSource.contains("uProjShadowMap"))
        assertFalse("ES2 TERRAIN FS must not use textureLod", es2.fragmentSource.contains("textureLod("))
    }

    @Test
    fun allPointLightShadersSplitEs3Es2CapsAndEvaluateSecondLifeFalloff() {
        assertEquals(24, GlesShaderCatalog.MAX_POINT_LIGHTS_ES3)
        assertEquals(8, GlesShaderCatalog.MAX_POINT_LIGHTS_ES2)
        assertEquals(240, GlesShaderCatalog.FRAME_UBO_FLOATS)
        assertTrue(
            "FrameUniforms UBO (960 bytes) must stay well below 16,384-byte ES 3.0 minimum",
            GlesShaderCatalog.FRAME_UBO_FLOATS * 4 <= 16_384,
        )

        val es3PointLightPrograms = listOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.RIGGED_MESH,
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.PARTICLE,
        )
        for (id in es3PointLightPrograms) {
            val fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue("${id.name} ES3 must declare 24-light uLightPosRange", fs.contains("highp vec4 uLightPosRange[24];"))
            assertTrue("${id.name} ES3 must declare 24-light uLightColorInt", fs.contains("highp vec4 uLightColorInt[24];"))
            assertTrue("${id.name} ES3 must loop up to 24 lights", fs.contains("for (int i = 0; i < 24; i++)"))
            assertTrue("${id.name} ES3 must keep early exit on uLightCount", fs.contains("if (i >= uLightCount) break;"))
            assertTrue(
                "${id.name} ES3 must define evalPointLightAttenuation matching SL legacyDistanceAttenuation",
                fs.contains("float evalPointLightAttenuation(float distN, float falloff)") &&
                    fs.contains("float atten = 1.0 - clamp((distN + safeFalloff) / (1.0 + safeFalloff), 0.0, 1.0);") &&
                    fs.contains("return atten * atten * 2.0;"),
            )
            assertTrue(
                "${id.name} ES3 must pass uLightColorInt[i].a falloff to evalPointLightAttenuation",
                fs.contains("evalPointLightAttenuation(") && fs.contains("uLightColorInt[i].a)"),
            )
            assertFalse(
                "${id.name} ES3 must not use old hardcoded quadratic radius decay",
                fs.contains("float att = 1.0 - (d / radius);") || fs.contains("float att = 1.0 - (dist / radius);"),
            )
        }

        val es2PointLightPrograms = listOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.RIGGED_MESH,
            GlesShaderProgramId.TERRAIN,
        )
        for (id in es2PointLightPrograms) {
            val fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertTrue("${id.name} ES2 must declare 8-light uLightPosRange", fs.contains("uniform HIGHP vec4 uLightPosRange[8];"))
            assertTrue("${id.name} ES2 must declare 8-light uLightColorInt", fs.contains("uniform vec4 uLightColorInt[8];"))
            assertTrue("${id.name} ES2 must loop up to 8 lights", fs.contains("for (int i = 0; i < 8; i++)"))
            assertTrue("${id.name} ES2 must keep early exit on uLightCount", fs.contains("if (i >= uLightCount) break;"))
            assertTrue("${id.name} ES2 must define evalPointLightAttenuation", fs.contains("float evalPointLightAttenuation(float distN, float falloff)"))
            assertFalse("${id.name} ES2 must not add an extra uLightFalloff uniform array", fs.contains("uLightFalloff"))
        }
    }

    @Test
    fun packGlesPointLightUniformsPremultipliesRgbAndPacksDeferredFalloffInto24LightUbo() {
        val lights = (0 until 24).map { idx ->
            GlesLightUniform(
                x = idx.toFloat(),
                y = idx * 2f,
                z = idx * 3f,
                radius = 4f + idx * 0.5f,
                r = 0.8f,
                g = 0.5f,
                b = 0.25f,
                intensity = 0.25f + idx * 0.1f,
                falloff = (idx * 0.12f) - 0.2f, // exercises clamping below LIGHT_MIN_FALLOFF and above LIGHT_MAX_FALLOFF
            )
        }
        val posRange = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
        val colorFalloff = FloatArray(GlesShaderCatalog.MAX_POINT_LIGHTS_ES3 * 4)
        val packedCount = packGlesPointLightUniforms(lights, posRange, colorFalloff)
        assertEquals(24, packedCount)

        for (i in lights.indices) {
            val l = lights[i]
            val base = i * 4
            assertEquals(l.x, posRange[base], 1e-6f)
            assertEquals(l.y, posRange[base + 1], 1e-6f)
            assertEquals(l.z, posRange[base + 2], 1e-6f)
            assertEquals(l.radius, posRange[base + 3], 1e-6f)
            assertEquals(l.r * l.intensity, colorFalloff[base], 1e-6f)
            assertEquals(l.g * l.intensity, colorFalloff[base + 1], 1e-6f)
            assertEquals(l.b * l.intensity, colorFalloff[base + 2], 1e-6f)
            val expectedFalloff = l.falloff.coerceIn(LIGHT_MIN_FALLOFF, LIGHT_MAX_FALLOFF) * DEFERRED_LIGHT_FALLOFF
            assertEquals(expectedFalloff, colorFalloff[base + 3], 1e-6f)
            // Verify shader attenuation formula agrees with LightParams.legacyDistanceAttenuation.
            val distN = 0.5f
            val t = 1f - ((distN + expectedFalloff) / (1f + expectedFalloff)).coerceIn(0f, 1f)
            assertEquals(legacyDistanceAttenuation(distN, expectedFalloff), t * t * 2f, 1e-6f)
        }

        // Pack into FrameUniforms UBO and verify all 24 slots land at offsets 48..143 and 144..239.
        val ubo = FloatArray(GlesShaderCatalog.FRAME_UBO_FLOATS)
        val ident = FloatArray(16)
        val v3 = floatArrayOf(0.5f, 0.5f, 0.5f)
        GlesUniformBuffers.packFrameArray(
            out = ubo,
            viewProj = ident,
            fogColor = v3,
            waterHeight = 20f,
            fogDensity = 0.01f,
            fogHeightFalloff = 0.01f,
            bloomStrength = 0.2f,
            toneMapEnabled = 1f,
            fogInscatter = v3,
            waterFogColor = v3,
            waterFogDensity = 1f,
            waterFogKS = 1f,
            camPos = v3,
            lightCount = 24,
            lightDir = v3,
            lightColor = v3,
            ambientColor = v3,
            lightPosRange = posRange,
            lightColorInt = colorFalloff,
        )
        assertEquals(24f, ubo[35], 1e-6f)
        assertEquals(posRange[0], ubo[48], 1e-6f)
        assertEquals(posRange[95], ubo[143], 1e-6f)
        assertEquals(colorFalloff[0], ubo[144], 1e-6f)
        assertEquals(colorFalloff[95], ubo[239], 1e-6f)
    }

    @Test
    fun resolveGlesMaxPointLightsAllows24OnEs3AndClampsTo8OnEs2() {
        val highBudget = effectsBudget(maxGlesLocalLights = 24)
        assertEquals(24, resolveGlesMaxPointLights(highBudget, isEs3 = true))
        assertEquals(8, resolveGlesMaxPointLights(highBudget, isEs3 = false))

        val midBudget = effectsBudget(maxGlesLocalLights = 12)
        assertEquals(12, resolveGlesMaxPointLights(midBudget, isEs3 = true))
        assertEquals(8, resolveGlesMaxPointLights(midBudget, isEs3 = false))

        val lowBudget = effectsBudget(maxGlesLocalLights = 4)
        assertEquals(4, resolveGlesMaxPointLights(lowBudget, isEs3 = true))
        assertEquals(4, resolveGlesMaxPointLights(lowBudget, isEs3 = false))

        val zeroBudget = effectsBudget(maxGlesLocalLights = 0)
        assertEquals(0, resolveGlesMaxPointLights(zeroBudget, isEs3 = true))
        assertEquals(0, resolveGlesMaxPointLights(zeroBudget, isEs3 = false))
    }

    @Test
    fun es3ProjectorShadersSampleTwoSlotShadowAtlasWithClamped2x2Pcf() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH, GlesShaderProgramId.TERRAIN)) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue(
                "${id.name} ES3 must declare uProjShadowViewProj[2]",
                es3Fs.contains("uniform highp mat4 uProjShadowViewProj[${GlesShaderCatalog.MAX_SPOT_PROJECTORS}];"),
            )
            assertTrue("${id.name} ES3 must declare uProjShadowParams", es3Fs.contains("uniform highp vec4 uProjShadowParams;"))
            assertTrue("${id.name} ES3 must declare uProjShadowMap", es3Fs.contains("uniform highp sampler2D uProjShadowMap;"))
            assertTrue(
                "${id.name} ES3 must define indexed sampleProjectorShadowPcf",
                es3Fs.contains("float sampleProjectorShadowPcf(int idx, highp vec3 worldPos, float projNl)"),
            )
            assertTrue(
                "${id.name} ES3 must select both uProjShadowViewProj[0] and uProjShadowViewProj[1]",
                es3Fs.contains("highp mat4 shadowVp = (idx == 0) ? uProjShadowViewProj[0] : uProjShadowViewProj[1];"),
            )
            assertTrue(
                "${id.name} ES3 must clamp 2x2 PCF taps within half-texel tile bounds",
                es3Fs.contains("clamp(atlasUv + vec2(-offset.x, -offset.y), tileMin, tileMax)"),
            )
            assertTrue(
                "${id.name} ES3 must sample projector shadow for every active slot index i",
                es3Fs.contains("float projVis = sampleProjectorShadowPcf(i, worldPos, projNl);"),
            )
            assertFalse(
                "${id.name} ES3 must not restrict projector shadow sampling to i == 0",
                es3Fs.contains("float projVis = (i == 0) ? sampleProjectorShadowPcf("),
            )
            assertTrue(
                "${id.name} ES3 PBR projector evaluator must occlude direct + ambient by projVis",
                es3Fs.contains("total += (projDirect + projAmb) * projVis;"),
            )
            if (id != GlesShaderProgramId.TERRAIN) {
                assertTrue(
                    "${id.name} ES3 diffuse projector evaluator must occlude direct + ambient by projVis",
                    es3Fs.contains("total += (projDiffuse + projAmb) * projVis;"),
                )
            }

            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse("${id.name} ES2 must not declare uProjShadowMap", es2Fs.contains("uProjShadowMap"))
            assertFalse("${id.name} ES2 must not declare uProjShadowViewProj", es2Fs.contains("uProjShadowViewProj"))
        }
    }

    @Test
    fun es3PbrEnvSpecUsesReflectionVectorProceduralIbl() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue("${id.name} ES3 PBR must declare samplerCube uIblEnvMap", es3Fs.contains("uniform samplerCube uIblEnvMap;"))
            assertTrue("${id.name} ES3 PBR must declare sampler2D uBrdfLut", es3Fs.contains("uniform sampler2D uBrdfLut;"))
            assertTrue("${id.name} ES3 PBR must compute reflection vector", es3Fs.contains("vec3 reflDir = reflect(-viewDir, n);"))
            assertTrue(
                "${id.name} ES3 PBR must sample prefiltered sky cubemap via textureLod",
                es3Fs.contains("textureLod(uIblEnvMap, reflDir, roughness * uIblMaxMip)"),
            )
            assertTrue(
                "${id.name} ES3 PBR must evaluate split-sum BRDF LUT",
                es3Fs.contains("texture(uBrdfLut, vec2(clamp(ndv, 0.0, 1.0), roughness)).rg"),
            )
            assertTrue("${id.name} ES3 PBR must evaluate L2 SH diffuse irradiance", es3Fs.contains("evalShIrradiance(n)"))
            assertTrue("${id.name} ES3 PBR must scale IBL by probe ambiance", es3Fs.contains("uIblAmbiance"))
            assertFalse(
                "${id.name} ES3 PBR must not use flat constant envSpec",
                es3Fs.contains("vec3 envSpec = Fenv * mix(uAmbientColor, fogLin, 0.45) * (1.0 - roughness * 0.7) * ao;"),
            )
            assertTrue("${id.name} ES3 PBR must evaluate spot projectors", es3Fs.contains("evalSpotProjectorsPbr("))
        }
    }

    @Test
    fun nonPbrMatteBranchesOmitHardcodedSpecularAndFresnelRimInEs2AndEs3() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse("${id.name} ES2 matte prim must not compute hardcoded halfVec", es2Fs.contains("vec3 halfVec = normalize(lDir + viewDir);"))
            assertFalse("${id.name} ES2 matte prim must not compute hardcoded Blinn-Phong spec", es2Fs.contains("pow(max(dot(n, halfVec), 0.0), 48.0)"))
            assertFalse("${id.name} ES2 matte prim must not compute hardcoded Fresnel rim", es2Fs.contains("pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.11"))
            assertTrue("${id.name} ES2 matte prim must shade strictly diffuse", es2Fs.contains("vec3 shaded = base.rgb * accum;"))

            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertFalse("${id.name} ES3 matte prim must not compute hardcoded halfVec", es3Fs.contains("vec3 halfVec = normalize(lDir + viewDir);"))
            assertFalse("${id.name} ES3 matte prim must not compute hardcoded Blinn-Phong spec", es3Fs.contains("pow(max(dot(n, halfVec), 0.0), 48.0)"))
            assertFalse("${id.name} ES3 matte prim must not compute hardcoded Fresnel rim", es3Fs.contains("pow(1.0 - max(dot(n, viewDir), 0.0), 3.0) * 0.11"))
            assertTrue(
                "${id.name} ES3 matte prim must shade diffuse plus ES3 projectors",
                es3Fs.contains("vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb, viewDir);"),
            )
        }
    }

    @Test
    fun syncLightsExtractsAndBudgetsSpotProjectorsAndFallsBackCleanly() {
        val eye = Vec3(0f, 0f, 0f)
        val tex1 = UUID(1L, 1L)
        val tex2 = UUID(2L, 2L)
        val tex3 = UUID(3L, 3L)
        val texPending = UUID(4L, 4L)

        val entries = listOf(
            lightEntry(10L, Vec3(4f, 0f, 0f), lightImage = LightImageParams(texture = tex1, fov = 1.2f, focus = 1.5f, ambiance = 0.2f)),
            lightEntry(20L, Vec3(8f, 0f, 0f), lightImage = LightImageParams(texture = tex2, fov = 1.0f, focus = 0.5f, ambiance = 0.1f)),
            lightEntry(30L, Vec3(12f, 0f, 0f), lightImage = LightImageParams(texture = tex3, fov = 0.9f, focus = 0.0f, ambiance = 0.0f)),
            lightEntry(40L, Vec3(2f, 0f, 0f), lightImage = LightImageParams(texture = texPending, fov = 1.1f, focus = 0.0f, ambiance = 0.0f)),
            lightEntry(50L, Vec3(6f, 0f, 0f), lightImage = null),
        )
        val resident = mapOf(
            tex1 to GlesProjectorTextureHandle(glId = 101, width = 256, flipY = true),
            tex2 to GlesProjectorTextureHandle(glId = 102, width = 512, flipY = false),
            tex3 to GlesProjectorTextureHandle(glId = 103, width = 128, flipY = false),
        )

        // ES 3.0 with full budget: selects up to 2 nearest resident projectors (10 and 20), queues pending texPending for prefetch,
        // records active projector IDs so they are excluded from point lights, and leaves pending (40), overflow (30), and plain point (50) unexcluded.
        val es3Resolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = eye,
            effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
        )
        assertEquals(2, es3Resolved.projectors.size)
        assertEquals(10L, es3Resolved.projectors[0].projector.localId)
        assertEquals(101, es3Resolved.projectors[0].textureGlId)
        assertTrue(es3Resolved.projectors[0].flipY)
        assertEquals(8f, es3Resolved.projectors[0].projector.projLod, 1e-5f)
        assertEquals(20L, es3Resolved.projectors[1].projector.localId)
        assertEquals(102, es3Resolved.projectors[1].textureGlId)
        assertFalse(es3Resolved.projectors[1].flipY)
        assertEquals(9f, es3Resolved.projectors[1].projector.projLod, 1e-5f)
        assertEquals(setOf(10L, 20L), es3Resolved.activeLocalIds)
        assertEquals(listOf(texPending), es3Resolved.prefetchTextureIds)
        // Non-resident (40), 3rd over-budget spotlight (30), and plain point light (50) remain outside activeLocalIds without blanking.
        assertEquals(3, entries.count { it.localId !in es3Resolved.activeLocalIds })

        // Verify uniform buffer packing for the 2 active projectors.
        val buffers = GlesProjectorUniformBuffers()
        buffers.pack(es3Resolved.projectors)
        assertEquals(2, buffers.activeCount)
        assertEquals(es3Resolved.projectors[0].projector.center.x, buffers.centerSize[0], 1e-5f)
        assertEquals(es3Resolved.projectors[0].projector.size, buffers.centerSize[3], 1e-5f)
        assertEquals(1f, buffers.focusAmbLodFlip[3], 1e-5f)
        assertEquals(0f, buffers.focusAmbLodFlip[7], 1e-5f)

        // Low local-light budget caps projectors to 1.
        assertEquals(1, resolveGlesProjectorBudget(effectsBudget(maxGlesLocalLights = 2), isEs3 = true))
        val lowBudgetResolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = eye,
            effectsBudget = effectsBudget(maxGlesLocalLights = 2, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
        )
        assertEquals(1, lowBudgetResolved.projectors.size)
        assertEquals(10L, lowBudgetResolved.projectors[0].projector.localId)
        assertEquals(setOf(10L), lowBudgetResolved.activeLocalIds)

        // Disabled projector prefetch caps projectors to 0 and falls back to point lights.
        assertEquals(0, resolveGlesProjectorBudget(effectsBudget(allowProjectorPrefetch = false), isEs3 = true))

        // ES 2.0 disables projectors cleanly and leaves all lights unexcluded for point-light fallback without blanking.
        assertEquals(0, resolveGlesProjectorBudget(effectsBudget(), isEs3 = false))
        val es2Resolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = eye,
            effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
            isEs3 = false,
            resolveTexture = { resident[it] },
        )
        assertTrue(es2Resolved.projectors.isEmpty())
        assertTrue(es2Resolved.activeLocalIds.isEmpty())
        assertTrue(es2Resolved.prefetchTextureIds.isEmpty())
    }

    private fun stubHttp(): Http = object : Http {
        override suspend fun get(
            url: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))

        override suspend fun post(
            url: String,
            body: ByteArray,
            contentType: String,
            headers: Map<String, String>,
            timeoutMs: Int,
            maxResponseBytes: Int,
        ): HttpResponse = HttpResponse(404, ByteArray(0))
    }

    private fun sampleRgbaTexture(
        size: Int = 32,
        isPreviewMip: Boolean = false,
    ): TextureData = TextureData(
        width = size,
        height = size,
        hasAlpha = false,
        levels = listOf(ByteArray(size * size * 4) { 0x7F }),
        isFullyTransparent = false,
        isPreviewMip = isPreviewMip,
        targetMaxDimension = size,
        pixelFormat = TexturePixelFormat.RGBA8,
    )

    @Test
    fun scrubGlesActiveProjectorsRebindsPromotedHandleFlipYAndProjLodAndRepacksBuffers() {
        val texShared = UUID(11L, 11L)
        val texOther = UUID(12L, 12L)
        val entries = listOf(
            lightEntry(10L, Vec3(2f, 0f, 0f), lightImage = LightImageParams(texture = texShared, fov = 1.2f, focus = 1.0f, ambiance = 0.2f)),
            lightEntry(20L, Vec3(4f, 0f, 0f), lightImage = LightImageParams(texture = texShared, fov = 1.0f, focus = 0.5f, ambiance = 0.1f)),
        )
        val resident = mapOf(
            texShared to GlesProjectorTextureHandle(glId = 201, width = 64, flipY = true),
            texOther to GlesProjectorTextureHandle(glId = 202, width = 256, flipY = false),
        )
        val resolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = Vec3.ZERO,
            effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
        )
        val activeProjectors = resolved.projectors.toMutableList()
        val buffers = GlesProjectorUniformBuffers().also { it.pack(activeProjectors) }
        assertEquals(2, activeProjectors.size)
        assertEquals(6f, buffers.focusAmbLodFlip[2], 1e-5f)
        assertEquals(1f, buffers.focusAmbLodFlip[3], 1e-5f)
        assertEquals(6f, buffers.focusAmbLodFlip[6], 1e-5f)
        assertEquals(1f, buffers.focusAmbLodFlip[7], 1e-5f)

        // Unrelated handle or zero handle is a no-op.
        assertFalse(scrubGlesActiveProjectorsOnTextureDestroy(activeProjectors, buffers, oldGlId = 0, replacementGlId = 999))
        assertFalse(scrubGlesActiveProjectorsOnTextureDestroy(activeProjectors, buffers, oldGlId = 202, replacementGlId = 999))

        // Promoting 201 -> 301 (512px, flipY = false) updates both projectors sharing 201 and repacks buffers.
        assertTrue(
            scrubGlesActiveProjectorsOnTextureDestroy(
                activeProjectors = activeProjectors,
                buffers = buffers,
                oldGlId = 201,
                replacementGlId = 301,
                replacementFlipY = false,
                replacementWidth = 512,
            ),
        )
        assertEquals(2, activeProjectors.size)
        assertEquals(2, buffers.activeCount)
        for (i in 0 until 2) {
            assertEquals(301, activeProjectors[i].textureGlId)
            assertFalse(activeProjectors[i].flipY)
            assertEquals(9f, activeProjectors[i].projector.projLod, 1e-5f)
            assertEquals(9f, buffers.focusAmbLodFlip[i * 4 + 2], 1e-5f)
            assertEquals(0f, buffers.focusAmbLodFlip[i * 4 + 3], 1e-5f)
        }

        // Replacement with unknown width preserves existing projLod while still updating handle and flipY.
        assertTrue(
            scrubGlesActiveProjectorsOnTextureDestroy(
                activeProjectors = activeProjectors,
                buffers = buffers,
                oldGlId = 301,
                replacementGlId = 302,
                replacementFlipY = true,
                replacementWidth = null,
            ),
        )
        assertEquals(302, activeProjectors[0].textureGlId)
        assertTrue(activeProjectors[0].flipY)
        assertEquals(9f, activeProjectors[0].projector.projLod, 1e-5f)
        assertEquals(9f, buffers.focusAmbLodFlip[2], 1e-5f)
        assertEquals(1f, buffers.focusAmbLodFlip[3], 1e-5f)
    }

    @Test
    fun scrubGlesActiveProjectorsRemovesEntriesOnNullOrZeroReplacementAndClearResetsBuffers() {
        val tex1 = UUID(21L, 21L)
        val tex2 = UUID(22L, 22L)
        val entries = listOf(
            lightEntry(10L, Vec3(2f, 0f, 0f), lightImage = LightImageParams(texture = tex1, fov = 1.2f, focus = 1.0f, ambiance = 0.2f)),
            lightEntry(20L, Vec3(5f, 0f, 0f), lightImage = LightImageParams(texture = tex2, fov = 1.0f, focus = 0.5f, ambiance = 0.1f)),
        )
        val resident = mapOf(
            tex1 to GlesProjectorTextureHandle(glId = 401, width = 256, flipY = true),
            tex2 to GlesProjectorTextureHandle(glId = 402, width = 512, flipY = false),
        )
        val resolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = Vec3.ZERO,
            effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
        )
        val activeProjectors = resolved.projectors.toMutableList()
        val buffers = GlesProjectorUniformBuffers().also { it.pack(activeProjectors) }
        assertEquals(2, buffers.activeCount)

        // Evicting tex1 (replacementGlId = null) removes entry 0 and repacks entry 1 into slot 0.
        assertTrue(
            scrubGlesActiveProjectorsOnTextureDestroy(
                activeProjectors = activeProjectors,
                buffers = buffers,
                oldGlId = 401,
                replacementGlId = null,
            ),
        )
        assertEquals(1, activeProjectors.size)
        assertEquals(20L, activeProjectors[0].projector.localId)
        assertEquals(402, activeProjectors[0].textureGlId)
        assertEquals(1, buffers.activeCount)
        assertEquals(5f, buffers.centerSize[0], 1e-5f)
        assertEquals(9f, buffers.focusAmbLodFlip[2], 1e-5f)
        assertEquals(0f, buffers.focusAmbLodFlip[3], 1e-5f)

        // Evicting tex2 with replacementGlId = 0 removes remaining entry and sets activeCount to 0.
        assertTrue(
            scrubGlesActiveProjectorsOnTextureDestroy(
                activeProjectors = activeProjectors,
                buffers = buffers,
                oldGlId = 402,
                replacementGlId = 0,
            ),
        )
        assertTrue(activeProjectors.isEmpty())
        assertEquals(0, buffers.activeCount)

        // Re-populate and verify clearGlesActiveProjectors (context loss / destroy cleanup) clears entries and zeroes buffers.
        activeProjectors += resolved.projectors
        buffers.pack(activeProjectors)
        assertEquals(2, buffers.activeCount)
        clearGlesActiveProjectors(activeProjectors, buffers)
        assertTrue(activeProjectors.isEmpty())
        assertEquals(0, buffers.activeCount)
        assertTrue(buffers.originNear.all { it == 0f })
        assertTrue(buffers.focusAmbLodFlip.all { it == 0f })
    }

    @Test
    fun projectorTextureCacheLifecycleProtectsPromotesAndEvictsEndToEnd() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val fetcher = TextureFetcher(stubHttp(), scope, { null })
        val nextGlId = AtomicInteger(500)
        val deletedGlIds = ArrayList<Int>()
        val activeProjectors = ArrayList<app.linkpoint.viewer.world.gles.GlesActiveProjector>()
        val buffers = GlesProjectorUniformBuffers()
        var staleHandleObservedDuringDelete = false
        val cache = GlesTextureCache(
            fetcher = fetcher,
            isEs3 = true,
            sharedPool = pool,
            uploadOverride = { _, data ->
                GlesTexture(
                    glId = nextGlId.getAndIncrement(),
                    hasAlpha = data.hasAlpha,
                    width = data.width,
                    height = data.height,
                    isFullyTransparent = data.isFullyTransparent,
                    isPreviewMip = data.isPreviewMip,
                    targetMaxDimension = data.targetMaxDimension,
                    isTopDown = data.isPreviewMip,
                )
            },
            deleteOverride = { glId ->
                if (activeProjectors.any { it.textureGlId == glId }) {
                    staleHandleObservedDuringDelete = true
                }
                deletedGlIds += glId
            },
            clockNs = { 1_000_000L },
        )
        try {
            val projTexId = UUID.randomUUID()
            val staleTexId = UUID.randomUUID()
            val incomingTexId = UUID.randomUUID()
            val previewData = sampleRgbaTexture(size = 32, isPreviewMip = true)
            val fullData = sampleRgbaTexture(size = 128, isPreviewMip = false)
            val otherData = sampleRgbaTexture(size = 32, isPreviewMip = false)
            val smallTexBytes = TextureEviction.gpuBytes(otherData)

            pool.putTexture(projTexId, previewData)
            pool.putTexture(staleTexId, otherData)
            pool.putTexture(incomingTexId, otherData)

            // Wire active texture collector and pre-destroy scrubber exactly like GlesWorldRenderer.
            cache.collectActiveTextureIds = {
                HashSet<UUID>().also { collectActiveGlesProjectorTextures(activeProjectors, it) }
            }
            cache.onBeforeDestroyTexture = { _, oldGlId, replacementGlId ->
                val replacementFlipY = replacementGlId?.takeIf { it != 0 }?.let { cache.isTopDownGlId(it) } ?: false
                val replacementWidth = replacementGlId?.takeIf { it != 0 }?.let { cache.widthOfGlId(it) }
                val _ =
                    scrubGlesActiveProjectorsOnTextureDestroy(
                        activeProjectors = activeProjectors,
                        buffers = buffers,
                        oldGlId = oldGlId,
                        replacementGlId = replacementGlId,
                        replacementFlipY = replacementFlipY,
                        replacementWidth = replacementWidth,
                    )
            }

            // Budget fits 2 small textures: projTexId (protected) + 1 other.
            cache.budgetBytes = smallTexBytes * 2L
            cache.beginFrame()
            val previewTex = requireNotNull(cache.get(projTexId, allowCompactRgb565 = false))
            assertNotNull(cache.get(staleTexId, allowCompactRgb565 = false))
            assertEquals(32, cache.widthOfGlId(previewTex.glId))

            val resolved = resolveGlesSpotProjectors(
                entries = listOf(
                    lightEntry(
                        localId = 77L,
                        position = Vec3(3f, 0f, 0f),
                        lightImage = LightImageParams(texture = projTexId, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
                    ),
                ),
                eye = Vec3.ZERO,
                effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
                isEs3 = true,
                resolveTexture = { id ->
                    cache.peekResident(id, allowCompactRgb565 = false)?.let {
                        GlesProjectorTextureHandle(glId = it.glId, width = it.width, flipY = it.isTopDown)
                    }
                },
            )
            activeProjectors.clear()
            activeProjectors += resolved.projectors
            buffers.pack(activeProjectors)
            assertEquals(1, activeProjectors.size)
            assertEquals(previewTex.glId, activeProjectors[0].textureGlId)
            assertTrue(activeProjectors[0].flipY)
            assertEquals(5f, activeProjectors[0].projector.projLod, 1e-5f)

            // 1. Eviction protection: advance past 2-frame window and upload incomingTexId -> staleTexId evicted, projTexId protected.
            repeat(5) { cache.beginFrame() }
            assertNotNull(cache.get(incomingTexId, allowCompactRgb565 = false))
            assertNotNull("Active projector texture must survive LRU eviction", cache.peekResident(projTexId, allowCompactRgb565 = false))
            assertNull("Inactive texture must be evicted", cache.peekResident(staleTexId, allowCompactRgb565 = false))

            // Foreground trims must also protect the active projector texture while evicting incomingTexId.
            repeat(4) { cache.beginFrame() }
            cache.trimMemory(MemoryTrimTier.MODERATE, protectActiveFrame = true)
            cache.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = true)
            assertNotNull("Active projector texture must survive foreground trim", cache.peekResident(projTexId, allowCompactRgb565 = false))
            assertNull("Unprotected texture must be evicted by foreground trim", cache.peekResident(incomingTexId, allowCompactRgb565 = false))

            // 2. Preview-mip promotion: promote 32px top-down preview -> 128px bottom-up full texture.
            cache.budgetBytes = TextureEviction.gpuBytes(fullData) * 2L
            pool.putTexture(projTexId, fullData)
            cache.beginFrame()
            val promotedTex = requireNotNull(cache.get(projTexId, allowCompactRgb565 = false))
            assertTrue("Promoted texture must receive a new GL handle", promotedTex.glId != previewTex.glId)
            assertEquals(128, cache.widthOfGlId(promotedTex.glId))
            assertNull("Deleted preview handle width metadata must be cleaned up", cache.widthOfGlId(previewTex.glId))
            assertEquals(1, activeProjectors.size)
            assertEquals(promotedTex.glId, activeProjectors[0].textureGlId)
            assertFalse("Promoted full texture flipY must update immediately", activeProjectors[0].flipY)
            assertEquals(7f, activeProjectors[0].projector.projLod, 1e-5f)
            assertEquals(7f, buffers.focusAmbLodFlip[2], 1e-5f)
            assertEquals(0f, buffers.focusAmbLodFlip[3], 1e-5f)
            assertFalse("Preview handle must be scrubbed before glDeleteTextures", staleHandleObservedDuringDelete)

            // 3. Eviction removal: background aggressive trim (protectActiveFrame = false) removes active projector & resets buffers.
            cache.trimMemory(MemoryTrimTier.AGGRESSIVE, protectActiveFrame = false)
            assertTrue("Evicting projector texture must remove it from activeProjectors", activeProjectors.isEmpty())
            assertEquals(0, buffers.activeCount)
            assertNull(cache.widthOfGlId(promotedTex.glId))
            assertFalse("Evicted handle must be scrubbed before glDeleteTextures", staleHandleObservedDuringDelete)
            assertTrue(previewTex.glId in deletedGlIds)
            assertTrue(promotedTex.glId in deletedGlIds)
        } finally {
            cache.destroy()
            pool.shutdown()
            scope.cancel()
        }
    }

    private fun testSpotProjector(
        origin: Vec3 = Vec3(0f, 0f, 2f),
        axis: Vec3 = Vec3(0f, 1f, 0f),
        right: Vec3 = Vec3(1f, 0f, 0f),
        up: Vec3 = Vec3(0f, 0f, 1f),
        fovDeg: Double = 60.0,
        aspect: Float = 1f,
        near: Float = 0.5f,
        far: Float = 20f,
    ): SpotProjector = SpotProjector(
        localId = 100L,
        texture = UUID(7L, 8L),
        origin = origin,
        axis = axis,
        right = right,
        up = up,
        tanHalfFov = tan(Math.toRadians(fovDeg * 0.5)).toFloat(),
        aspect = aspect,
        near = near,
        far = far,
        range = far - near,
        focus = 0f,
        ambiance = 0.1f,
        projLod = 8f,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        falloff = 0.5f,
        size = 20f,
        center = origin + axis * near,
    )

    @Test
    fun glesProjectorShadowGatingRequiresEs3DetailAtLeastTwoActiveProjectorAndNoPowerOrGpuThrottle() {
        assertTrue(
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 2,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertTrue(
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "ES 2.0 must never enable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = false,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "shadowDetail < 2 must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 1,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Missing active projector must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = false,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Battery Saver must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = true,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "GPU overload must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = true,
            ),
        )
        assertFalse(
            "Budget allowSpotShadows = false must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
                allowSpotShadows = false,
            ),
        )
        assertFalse(
            "DeviceTier.CONSTRAINED must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
                allowSpotShadows = true,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
        assertFalse(
            "sunCascadeReduction >= 2 must disable projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
                allowSpotShadows = true,
                sunCascadeReduction = 2,
            ),
        )
        assertTrue(
            "HIGH_END in FULL budget with sunCascadeReduction < 2 must keep projector shadow pass enabled",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
                allowSpotShadows = true,
                sunCascadeReduction = 1,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
    }

    @Test
    fun glesProjectorShadowMatrixProjectsStandardDepthAndOccludesBehindOpaqueWall() {
        val projector = testSpotProjector(
            origin = Vec3(0f, 0f, 2f),
            axis = Vec3(0f, 1f, 0f),
            right = Vec3(1f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
            near = 0.5f,
            far = 20f,
        )
        val vp = buildGlesProjectorShadowViewProj(projector)

        val nearPlanePt = Vec3(0f, 0.5f, 2f)
        val farPlanePt = Vec3(0f, 20f, 2f)
        val nearPt = Vec3(0f, 3f, 2f)
        val wallPt = Vec3(0f, 5f, 2f)
        val farPt = Vec3(0f, 8f, 2f)
        val behindPt = Vec3(0f, -2f, 2f)
        val facingLight = Vec3(0f, -1f, 0f)

        val nearPlaneProj = projectGlesProjectorShadowPoint(vp, nearPlanePt)
        val farPlaneProj = projectGlesProjectorShadowPoint(vp, farPlanePt)
        val nearProj = projectGlesProjectorShadowPoint(vp, nearPt)
        val wallProj = projectGlesProjectorShadowPoint(vp, wallPt)
        val farProj = projectGlesProjectorShadowPoint(vp, farPt)

        assertEquals(0.5f, wallProj[0], 1e-4f)
        assertEquals(0.5f, wallProj[1], 1e-4f)
        assertEquals(0.0f, nearPlaneProj[2], 1e-4f)
        assertEquals(1.0f, farPlaneProj[2], 1e-4f)
        assertTrue("Standard GLES depth increases with distance (near < wall)", nearProj[2] < wallProj[2])
        assertTrue("Standard GLES depth increases with distance (wall < far)", wallProj[2] < farProj[2])

        val wallDepth = wallProj[2]
        assertEquals(
            "Surface in front of the wall stays fully lit",
            1f,
            evaluateGlesProjectorShadowVisibility(vp, nearPt, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Wall front face stays lit with slope bias",
            1f,
            evaluateGlesProjectorShadowVisibility(vp, wallPt, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface behind the wall receives zero direct projector light",
            0f,
            evaluateGlesProjectorShadowVisibility(vp, farPt, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Point behind projector apex safely falls back to unoccluded",
            1f,
            evaluateGlesProjectorShadowVisibility(vp, behindPt, facingLight, projector.origin, wallDepth),
            0f,
        )
    }

    @Test
    fun glesProjectorShadowDirtyCacheSkipsUnchangedFramesAndInvalidatesOnChanges() {
        val base = testSpotProjector()
        assertFalse(
            "Identical projector parameters must not trigger change",
            hasGlesProjectorShadowParamsChanged(
                prevOriginX = base.origin.x,
                prevOriginY = base.origin.y,
                prevOriginZ = base.origin.z,
                prevAxisX = base.axis.x,
                prevAxisY = base.axis.y,
                prevAxisZ = base.axis.z,
                prevUpX = base.up.x,
                prevUpY = base.up.y,
                prevUpZ = base.up.z,
                prevTanHalfFov = base.tanHalfFov,
                prevAspect = base.aspect,
                prevNear = base.near,
                prevFar = base.far,
                projector = base,
            ),
        )
        assertTrue(
            "Origin translation must invalidate projector shadow cache",
            hasGlesProjectorShadowParamsChanged(
                prevOriginX = base.origin.x,
                prevOriginY = base.origin.y,
                prevOriginZ = base.origin.z,
                prevAxisX = base.axis.x,
                prevAxisY = base.axis.y,
                prevAxisZ = base.axis.z,
                prevUpX = base.up.x,
                prevUpY = base.up.y,
                prevUpZ = base.up.z,
                prevTanHalfFov = base.tanHalfFov,
                prevAspect = base.aspect,
                prevNear = base.near,
                prevFar = base.far,
                projector = base.copy(origin = base.origin + Vec3(0.05f, 0f, 0f)),
            ),
        )
        assertTrue(
            "FOV change must invalidate projector shadow cache",
            hasGlesProjectorShadowParamsChanged(
                prevOriginX = base.origin.x,
                prevOriginY = base.origin.y,
                prevOriginZ = base.origin.z,
                prevAxisX = base.axis.x,
                prevAxisY = base.axis.y,
                prevAxisZ = base.axis.z,
                prevUpX = base.up.x,
                prevUpY = base.up.y,
                prevUpZ = base.up.z,
                prevTanHalfFov = base.tanHalfFov,
                prevAspect = base.aspect,
                prevNear = base.near,
                prevFar = base.far,
                projector = base.copy(tanHalfFov = base.tanHalfFov + 0.05f),
            ),
        )

        // Stationary unchanged frame skips redraw.
        assertFalse(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                projectorPoseOrFrustumChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        // Invalidates on structural change, terrain toggle, pose/frustum change, target reallocation, or stale frame limit.
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = true,
                terrainVisibilityChanged = false,
                projectorPoseOrFrustumChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = true,
                projectorPoseOrFrustumChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                projectorPoseOrFrustumChanged = true,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = true,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                projectorPoseOrFrustumChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            "Dynamic scene motion redraws on standard tier",
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                projectorPoseOrFrustumChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            "Dynamic scene motion throttles to 2-frame cadence on CONSTRAINED tier",
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                projectorPoseOrFrustumChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
    }

    @Test
    fun glesProjectorShadowBuffersPackTextureUnitBindingAndFrustumCulling() {
        // Lit pass binds uProjMap0=5, uProjMap1=6, uProjShadowMap=7; ES3 terrain binds 6, 7, 8.
        assertEquals(7, resolveGlesProjectorShadowTextureUnit(firstTextureUnit = 5))
        assertEquals(8, resolveGlesProjectorShadowTextureUnit(firstTextureUnit = 6))

        val projector = testSpotProjector()
        val vp = buildGlesProjectorShadowViewProj(projector)
        val buffers = GlesProjectorUniformBuffers()
        assertFalse(buffers.isShadowEnabled)

        buffers.packShadow(
            enabled = true,
            viewProj = vp,
            shadowMapTexId = 777,
            shadowMapSize = GLES_PROJECTOR_SHADOW_MAP_SIZE,
        )
        assertTrue(buffers.isShadowEnabled)
        assertEquals(777, buffers.shadowMapTexId)
        assertEquals(1f, buffers.shadowParams[0], 0f)
        assertEquals(1f / 512f, buffers.shadowParams[1], 1e-6f)
        assertEquals(GLES_PROJECTOR_SHADOW_BIAS, buffers.shadowParams[2], 1e-6f)
        assertEquals(GLES_PROJECTOR_SHADOW_STRENGTH, buffers.shadowParams[3], 1e-6f)
        assertEquals(vp[14], buffers.shadowViewProj[14], 1e-6f)

        buffers.packShadow(enabled = false, viewProj = vp, shadowMapTexId = 777)
        assertFalse(buffers.isShadowEnabled)
        assertEquals(0, buffers.shadowMapTexId)
        assertEquals(0f, buffers.shadowParams[0], 0f)

        // Frustum culler includes casters inside the spotlight cone and excludes casters behind or far outside.
        val frustum = FrustumCuller.fromSpotProjector(projector)
        fun itemAt(id: Long, x: Float, y: Float, z: Float, radius: Float = 0.5f): GlesDrawItem<String> {
            val mat = floatArrayOf(
                1f, 0f, 0f, 0f,
                0f, 1f, 0f, 0f,
                0f, 0f, 1f, 0f,
                x, y, z, 1f,
            )
            return GlesDrawItem(
                localId = id,
                mesh = "mesh-$id",
                modelMatrix = mat,
                textureGlId = 1,
                colorR = 1f,
                colorG = 1f,
                colorB = 1f,
                colorA = 1f,
                repeatU = 1f,
                repeatV = 1f,
                offsetU = 0f,
                offsetV = 0f,
                cosRot = 1f,
                sinRot = 0f,
                alphaCutoff = 0f,
                glow = 0f,
                fullbright = false,
                isTransparent = false,
                isRigged = false,
                boneMatrices = null,
                boneCount = 0,
                distSq = 1f,
                worldBoundingRadius = radius,
            )
        }
        val insideItem = itemAt(1L, 0f, 5f, 2f)
        val behindItem = itemAt(2L, 0f, -5f, 2f)
        val sideOutsideItem = itemAt(3L, 25f, 5f, 2f)
        val outCasters = ArrayList<GlesDrawItem<String>>()
        val count = collectGlesProjectorShadowCasters(
            opaqueItems = listOf(insideItem, behindItem, sideOutsideItem),
            frustumCuller = frustum,
            outCasters = outCasters,
        )
        assertEquals(1, count)
        assertEquals(1L, outCasters[0].localId)
    }

    @Test
    fun renderProjectorShadowMapReleasesTargetsWhenInactiveAndOnReleaseShadowTargets() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val fetcher = TextureFetcher(stubHttp(), scope, { null })
        val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, sharedPool = pool)
        val env = GlesEnvironmentPasses(textures = cache, isEs3 = true)
        val ubo = GlesUniformBuffers()
        val projector = testSpotProjector()

        val passField = GlesEnvironmentPasses::class.java.getDeclaredField("projectorShadowPass")
        passField.isAccessible = true
        val pass = requireNotNull(passField.get(env))

        fun seedProjectorTarget() {
            for ((name, value) in listOf(
                "fbo" to 51,
                "depthTex" to 52,
                "allocatedSlotSize" to 512,
                "depthBytesPerPixel" to 3,
                "activeSlotCount" to 2,
            )) {
                val field = pass.javaClass.getDeclaredField(name)
                field.isAccessible = true
                field.setInt(pass, value)
            }
        }

        fun assertReleased() {
            assertEquals(0, env.projectorShadowMapTexId)
            assertEquals(0, env.projectorShadowMapSize)
            assertEquals(0, env.projectorShadowAtlasWidth)
            assertEquals(0, env.projectorShadowAtlasHeight)
            assertEquals(0, env.projectorShadowActiveSlotCount)
            assertFalse(env.projectorShadowActiveThisFrame)
            val fboField = pass.javaClass.getDeclaredField("fbo")
            fboField.isAccessible = true
            assertEquals(0, fboField.getInt(pass))
        }

        try {
            // No active projector
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = null,
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
            )
            assertReleased()

            // Shadow detail < 2
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = projector,
                shadowDetail = 1,
                batterySaverEnabled = false,
                renderTerrain = false,
            )
            assertReleased()

            // Battery Saver active
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = projector,
                shadowDetail = 3,
                batterySaverEnabled = true,
                renderTerrain = false,
            )
            assertReleased()

            // GPU overloaded
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = projector,
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
                gpuOverloaded = true,
            )
            assertReleased()

            // Budget step-down to BALANCED (sunCascadeReduction = 1, allowSpotShadows = false)
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = projector,
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
                allowSpotShadows = false,
                sunCascadeReduction = 1,
                deviceTier = DeviceTier.STANDARD,
            )
            assertReleased()

            // Constrained device tier
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = projector,
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
                allowSpotShadows = true,
                deviceTier = DeviceTier.CONSTRAINED,
            )
            assertReleased()

            // CONSERVE sunCascadeReduction >= 2
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = projector,
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
                allowSpotShadows = true,
                sunCascadeReduction = 2,
                deviceTier = DeviceTier.HIGH_END,
            )
            assertReleased()

            // Explicit releaseShadowTargets
            seedProjectorTarget()
            env.releaseShadowTargets()
            assertReleased()
        } finally {
            cache.destroy()
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun glesProjectorShadowSlotSizeScalesByTierAndAtlasTargetBytesAreExact() {
        assertEquals(
            ProjectorShadowPass.MIN_SLOT_SIZE,
            resolveGlesProjectorShadowSlotSize(
                deviceTier = DeviceTier.CONSTRAINED,
                shadowDetail = 3,
                shadowResolutionScale = 1f,
            ),
        )
        assertEquals(
            512,
            resolveGlesProjectorShadowSlotSize(
                deviceTier = DeviceTier.STANDARD,
                shadowDetail = 3,
                shadowResolutionScale = 1f,
            ),
        )
        assertEquals(
            ProjectorShadowPass.MAX_SLOT_SIZE,
            resolveGlesProjectorShadowSlotSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                shadowResolutionScale = 1f,
            ),
        )
        assertEquals(
            512,
            resolveGlesProjectorShadowSlotSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 2,
                shadowResolutionScale = 1f,
            ),
        )
        assertEquals(
            ProjectorShadowPass.MIN_SLOT_SIZE,
            resolveGlesProjectorShadowSlotSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                gpuOverloaded = true,
            ),
        )
        assertEquals(
            ProjectorShadowPass.MIN_SLOT_SIZE,
            resolveGlesProjectorShadowSlotSize(
                deviceTier = DeviceTier.HIGH_END,
                shadowDetail = 3,
                batterySaverEnabled = true,
            ),
        )

        // Rectangular 2 * slotSize x slotSize atlas memory reporting.
        assertEquals(
            512L * 256L * 3L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = true, width = 512, height = 256, depthBytesPerPixel = 3),
        )
        assertEquals(
            1024L * 512L * 3L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = true, width = 1024, height = 512, depthBytesPerPixel = 3),
        )
        assertEquals(
            2048L * 1024L * 2L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = true, width = 2048, height = 1024, depthBytesPerPixel = 2),
        )
        assertEquals(
            0L,
            computeGlesShadowTargetBytes(hasShadowDepthTexture = false, width = 1024, height = 512, depthBytesPerPixel = 3),
        )
    }

    @Test
    fun glesProjectorShadowAtlasPcfClampsBothSlotsWithinHalfTexelTileBounds() {
        val slotSize = 512
        val bounds0 = ProjectorShadowMathTestSupport.atlasTileUvBounds(slotIndex = 0, slotSize = slotSize)
        val bounds1 = ProjectorShadowMathTestSupport.atlasTileUvBounds(slotIndex = 1, slotSize = slotSize)

        val proj0 = testSpotProjector(
            origin = Vec3(0f, 0f, 2f),
            axis = Vec3(0f, 1f, 0f),
            right = Vec3(1f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
        )
        val proj1 = testSpotProjector(
            origin = Vec3(10f, 0f, 2f),
            axis = Vec3(0f, 1f, 0f),
            right = Vec3(1f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
        )
        val vp0 = buildGlesProjectorShadowViewProj(proj0)
        val vp1 = buildGlesProjectorShadowViewProj(proj1)

        // Edge point near right boundary of slot 0 (localU close to 1.0) must never sample into slot 1 (u >= 0.5).
        val wallDepth0 = projectGlesProjectorShadowPoint(vp0, Vec3(0f, 5f, 2f))[2]
        val slot0EdgePt = Vec3(4.6f, 8f, 2f)
        val slot0Taps = mutableListOf<Pair<Float, Float>>()
        val vis0 = evaluateGlesProjectorShadowAtlasPcf(
            viewProj = vp0,
            worldPos = slot0EdgePt,
            surfaceNormal = Vec3(0f, -1f, 0f),
            projectorOrigin = proj0.origin,
            slotIndex = 0,
            slotSize = slotSize,
            sampleDepthAtUv = { u, v ->
                slot0Taps += u to v
                if (u < 0.5f) wallDepth0 else 1f
            },
        )
        assertEquals(4, slot0Taps.size)
        for ((u, v) in slot0Taps) {
            assertTrue("Slot 0 tap u=$u must stay >= minU=${bounds0.minU}", u >= bounds0.minU - 1e-6f)
            assertTrue("Slot 0 tap u=$u must stay <= maxU=${bounds0.maxU} (< 0.5)", u <= bounds0.maxU + 1e-6f && u < 0.5f)
            assertTrue("Slot 0 tap v=$v must stay within [minV, maxV]", v >= bounds0.minV - 1e-6f && v <= bounds0.maxV + 1e-6f)
        }
        assertEquals("Slot 0 receiver behind wall must be occluded", 0f, vis0, 0f)

        // Edge point near left boundary of slot 1 (localU close to 0.0) must never sample into slot 0 (u <= 0.5).
        val wallDepth1 = projectGlesProjectorShadowPoint(vp1, Vec3(10f, 5f, 2f))[2]
        val slot1EdgePt = Vec3(5.4f, 8f, 2f)
        val slot1Taps = mutableListOf<Pair<Float, Float>>()
        val vis1 = evaluateGlesProjectorShadowAtlasPcf(
            viewProj = vp1,
            worldPos = slot1EdgePt,
            surfaceNormal = Vec3(0f, -1f, 0f),
            projectorOrigin = proj1.origin,
            slotIndex = 1,
            slotSize = slotSize,
            sampleDepthAtUv = { u, v ->
                slot1Taps += u to v
                if (u > 0.5f) wallDepth1 else 1f
            },
        )
        assertEquals(4, slot1Taps.size)
        for ((u, v) in slot1Taps) {
            assertTrue("Slot 1 tap u=$u must stay >= minU=${bounds1.minU} (> 0.5)", u >= bounds1.minU - 1e-6f && u > 0.5f)
            assertTrue("Slot 1 tap u=$u must stay <= maxU=${bounds1.maxU}", u <= bounds1.maxU + 1e-6f)
            assertTrue("Slot 1 tap v=$v must stay within [minV, maxV]", v >= bounds1.minV - 1e-6f && v <= bounds1.maxV + 1e-6f)
        }
        assertEquals("Slot 1 receiver behind wall must be occluded", 0f, vis1, 0f)
    }

    @Test
    fun glesProjectorShadowDualSlotCacheInvalidatesOnSlotCountOrEitherSlotPoseChange() {
        val cache = GlesProjectorShadowSlotCache()
        val p0 = testSpotProjector(origin = Vec3(0f, 0f, 2f))
        val p1 = testSpotProjector(origin = Vec3(4f, 0f, 2f))

        assertTrue("Uninitialized cache must report changed", cache.hasChanged(2, p0, p1))
        cache.record(2, p0, p1)
        assertTrue(cache.isValid)
        assertEquals(2, cache.slotCount)
        assertFalse("Unchanged dual slots must hit cache", cache.hasChanged(2, p0, p1))

        assertTrue("Changing slot 0 pose must invalidate cache", cache.hasChanged(2, p0.copy(origin = Vec3(0.2f, 0f, 2f)), p1))
        assertTrue("Changing slot 1 pose must invalidate cache", cache.hasChanged(2, p0, p1.copy(origin = Vec3(4.2f, 0f, 2f))))
        assertTrue("Changing slot 1 frustum must invalidate cache", cache.hasChanged(2, p0, p1.copy(far = p1.far + 1f)))
        assertTrue("Reducing active slot count 2 -> 1 must invalidate cache", cache.hasChanged(1, p0, null))

        cache.record(1, p0, null)
        assertEquals(1, cache.slotCount)
        assertFalse("Unchanged single slot must hit cache", cache.hasChanged(1, p0, null))
        assertTrue("Growing active slot count 1 -> 2 must invalidate cache", cache.hasChanged(2, p0, p1))

        cache.invalidate()
        assertFalse(cache.isValid)
        assertEquals(0, cache.slotCount)
        assertTrue("Invalidated cache must report changed", cache.hasChanged(1, p0, null))
    }

    @Test
    fun resolveGlesProjectorShadowProgramsReturnsInstancedDepthProgramsAndBuffersPackDualSlots() {
        var nextHandle = 900
        var compileCount = 0
        val lib = GlesShaderLibrary(
            preferEs3 = true,
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 3,
            compilerDelegate = { id ->
                compileCount++
                GlesProgram(id, nextHandle++, "gles30", GlesShaderCatalog.MAX_GPU_BONES_ES3) to
                    MaterialCompileRecord(id.programName, "gles30", 256, 1L, null)
            },
            instancedCompilerDelegate = { id ->
                compileCount++
                GlesProgram(id, nextHandle++, "gles30", 0, usesFrameUbo = true, usesInstanceUbo = true) to
                    MaterialCompileRecord("${id.programName}_instanced", "gles30", 256, 1L, null)
            },
        )
        lib.beginFrame(maxCompilesPerFrame = 8)

        val disabled = resolveGlesProjectorShadowPrograms(
            lib = lib,
            isEs3 = true,
            hasActiveProjector = false,
            shadowDetail = 3,
            batterySaverEnabled = false,
        )
        assertNull(disabled.depth)
        assertNull(disabled.depthInstanced)
        assertNull(disabled.maskedDepthInstanced)

        val budgetDisabled = resolveGlesProjectorShadowPrograms(
            lib = lib,
            isEs3 = true,
            hasActiveProjector = true,
            shadowDetail = 3,
            batterySaverEnabled = false,
            allowSpotShadows = false,
        )
        assertNull(budgetDisabled.depth)
        assertNull(budgetDisabled.riggedDepth)
        assertNull(budgetDisabled.maskedDepth)
        assertNull(budgetDisabled.maskedRiggedDepth)
        assertNull(budgetDisabled.depthInstanced)
        assertNull(budgetDisabled.maskedDepthInstanced)

        val constrainedDisabled = resolveGlesProjectorShadowPrograms(
            lib = lib,
            isEs3 = true,
            hasActiveProjector = true,
            shadowDetail = 3,
            batterySaverEnabled = false,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertNull(constrainedDisabled.depth)
        assertNull(constrainedDisabled.depthInstanced)

        val cascadeReducedDisabled = resolveGlesProjectorShadowPrograms(
            lib = lib,
            isEs3 = true,
            hasActiveProjector = true,
            shadowDetail = 3,
            batterySaverEnabled = false,
            sunCascadeReduction = 2,
        )
        assertNull(cascadeReducedDisabled.depth)
        assertNull(cascadeReducedDisabled.depthInstanced)
        assertEquals(
            "Gated projector shadow program resolution must never trigger on-demand shader compiles",
            0,
            compileCount,
        )

        val enabled = resolveGlesProjectorShadowPrograms(
            lib = lib,
            isEs3 = true,
            hasActiveProjector = true,
            shadowDetail = 3,
            batterySaverEnabled = false,
        )
        assertNotNull(enabled.depth)
        assertNotNull(enabled.riggedDepth)
        assertNotNull(enabled.maskedDepth)
        assertNotNull(enabled.maskedRiggedDepth)
        assertNotNull("resolveGlesProjectorShadowPrograms must resolve depthInstanced", enabled.depthInstanced)
        assertNotNull("resolveGlesProjectorShadowPrograms must resolve maskedDepthInstanced", enabled.maskedDepthInstanced)
        assertTrue(enabled.depthInstanced!!.usesInstanceUbo)
        assertTrue(enabled.maskedDepthInstanced!!.usesInstanceUbo)

        // Verify GlesProjectorUniformBuffers.packShadow packs both slot matrices and activeSlotCount.
        val vp0 = buildGlesProjectorShadowViewProj(testSpotProjector(origin = Vec3(0f, 0f, 2f)))
        val vp1 = buildGlesProjectorShadowViewProj(testSpotProjector(origin = Vec3(6f, 1f, 3f)))
        val combined = FloatArray(32)
        vp0.copyInto(combined, destinationOffset = 0)
        vp1.copyInto(combined, destinationOffset = 16)

        val buffers = GlesProjectorUniformBuffers()
        buffers.packShadow(
            enabled = true,
            viewProj = combined,
            shadowMapTexId = 42,
            shadowMapSize = 1024,
            activeSlotCount = 2,
        )
        assertTrue(buffers.isShadowEnabled)
        assertEquals(2, buffers.shadowActiveSlotCount)
        assertEquals(2f, buffers.shadowParams[0], 0f)
        assertEquals(1f / 1024f, buffers.shadowParams[1], 1e-6f)
        assertEquals(vp0[12], buffers.shadowViewProj[12], 1e-6f)
        assertEquals(vp1[12], buffers.shadowViewProj[16 + 12], 1e-6f)

        // Repacking with 1 slot must zero out slot 1 matrix entries.
        buffers.packShadow(
            enabled = true,
            viewProj = combined,
            shadowMapTexId = 42,
            shadowMapSize = 512,
            activeSlotCount = 1,
        )
        assertEquals(1, buffers.shadowActiveSlotCount)
        assertEquals(1f, buffers.shadowParams[0], 0f)
        assertEquals(0f, buffers.shadowViewProj[16 + 12], 0f)
    }

    @Test
    fun resolveGlesSpotProjectorsCullsOffScreenSpheresAndPrioritizesForwardFacing() {
        val eye = Vec3(0f, 0f, 0f)
        val forward = Vec3(1f, 0f, 0f)
        val pose = CameraPose(
            eye = eye,
            center = Vec3(10f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val culler = FrustumCuller.fromCamera(pose, aspect = 1.5f, near = 0.1f, far = 128f)

        val texBehindOffScreen = UUID(71L, 1L)
        val texBehindPending = UUID(71L, 2L)
        val texFront1 = UUID(71L, 3L)
        val texFront2 = UUID(71L, 4L)
        val texGrazing = UUID(71L, 5L)

        // Two close projectors completely behind the camera (x = -12, radius = 4 -> sphere stops at x = -8),
        // plus one grazing projector and two visible projectors in front of the camera.
        val entries = listOf(
            lightEntry(
                localId = 1L,
                position = Vec3(-12f, 0f, 0f),
                radius = 4f,
                lightImage = LightImageParams(texture = texBehindOffScreen, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
            lightEntry(
                localId = 2L,
                position = Vec3(-10f, 0f, 0f),
                radius = 3f,
                lightImage = LightImageParams(texture = texBehindPending, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
            // Grazing at same distance (15m) as front1, inside frustum via radius = 6m.
            lightEntry(
                localId = 3L,
                position = Vec3(9f, 12f, 0f),
                radius = 6f,
                lightImage = LightImageParams(texture = texGrazing, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
            lightEntry(
                localId = 4L,
                position = Vec3(15f, 0f, 0f),
                radius = 6f,
                lightImage = LightImageParams(texture = texFront1, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
            lightEntry(
                localId = 5L,
                position = Vec3(17.5f, 0f, 0f),
                radius = 6f,
                lightImage = LightImageParams(texture = texFront2, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
        )
        val resident = mapOf(
            texBehindOffScreen to GlesProjectorTextureHandle(glId = 501, width = 256, flipY = false),
            texFront1 to GlesProjectorTextureHandle(glId = 502, width = 256, flipY = false),
            texFront2 to GlesProjectorTextureHandle(glId = 503, width = 256, flipY = false),
            texGrazing to GlesProjectorTextureHandle(glId = 504, width = 256, flipY = false),
        )

        val resolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = eye,
            effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
            frustumCuller = culler,
            cameraForward = forward,
        )
        // Off-screen projectors (1, 2) must neither take active slots nor queue prefetches.
        assertEquals(listOf(4L, 5L), resolved.projectors.map { it.projector.localId })
        assertEquals(setOf(4L, 5L), resolved.activeLocalIds)
        assertTrue("Off-screen pending projector must not consume prefetch budget", resolved.prefetchTextureIds.isEmpty())

        // Hysteresis keeps previously active grazing projector (3L) ahead of slightly-ahead competitor (5L)
        // when their scores are close at the cap boundary.
        val withHysteresis = resolveGlesSpotProjectors(
            entries = entries,
            eye = eye,
            effectsBudget = effectsBudget(maxGlesLocalLights = 8, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
            frustumCuller = culler,
            cameraForward = forward,
            previousActiveIds = longArrayOf(4L, 3L),
        )
        assertEquals(listOf(4L, 3L), withHysteresis.projectors.map { it.projector.localId })
    }

    @Test
    fun resolveGlesSpotProjectorsRetainsRearOverlappingAndCameraEnclosingProjectors() {
        val eye = Vec3(0f, 0f, 0f)
        val forward = Vec3(1f, 0f, 0f)
        val pose = CameraPose(
            eye = eye,
            center = Vec3(10f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
            fovYDegrees = 60f,
        )
        val culler = FrustumCuller.fromCamera(pose, aspect = 1.5f, near = 0.1f, far = 128f)

        val texRearEnclosing = UUID(72L, 1L)
        val texFrontFurther = UUID(72L, 2L)

        // Rear projector at x = -2 with radius = 8 contains the camera and overlaps the frustum:
        // it must be retained and exempt from forward penalty, beating a farther front projector at x = 6.
        val entries = listOf(
            lightEntry(
                localId = 10L,
                position = Vec3(-2f, 0f, 0f),
                radius = 8f,
                lightImage = LightImageParams(texture = texRearEnclosing, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
            lightEntry(
                localId = 20L,
                position = Vec3(6f, 0f, 0f),
                radius = 8f,
                lightImage = LightImageParams(texture = texFrontFurther, fov = 1.1f, focus = 0.5f, ambiance = 0.1f),
            ),
        )
        val resident = mapOf(
            texRearEnclosing to GlesProjectorTextureHandle(glId = 601, width = 256, flipY = false),
            texFrontFurther to GlesProjectorTextureHandle(glId = 602, width = 256, flipY = false),
        )

        val resolved = resolveGlesSpotProjectors(
            entries = entries,
            eye = eye,
            effectsBudget = effectsBudget(maxGlesLocalLights = 2, allowProjectorPrefetch = true),
            isEs3 = true,
            resolveTexture = { resident[it] },
            frustumCuller = culler,
            cameraForward = forward,
        )
        assertEquals(1, resolved.projectors.size)
        assertEquals(10L, resolved.projectors[0].projector.localId)
    }

    @Test
    fun spotProjectorDiffuseHelperSnippetCoversSubsurfaceModesAndCustomIndent() {
        val defaultSnippet = spotProjectorDiffuseHelperSnippet("            ")
        val noSssSnippet = spotProjectorDiffuseHelperSnippet("            ", includeSubsurface = false)
        assertEquals("Default diffuse helper must match includeSubsurface = false", noSssSnippet, defaultSnippet)

        for (indent in listOf("", "    ", "            ")) {
            val noSss = spotProjectorDiffuseHelperSnippet(indent, includeSubsurface = false)
            assertTrue(
                "Diffuse without SSS must omit viewDir from signature",
                noSss.startsWith("vec3 evalSpotProjectorsDiffuse(highp vec3 worldPos, vec3 n, vec3 albedoLin) {\n"),
            )
            assertFalse("Diffuse without SSS must omit hasSss hoisting", noSss.contains("bool hasSss"))
            assertFalse("Diffuse without SSS must omit evalSkinSubsurface", noSss.contains("evalSkinSubsurface("))
            assertTrue(
                "Diffuse without SSS must have no blank line between total and for loop",
                noSss.contains(
                    "$indent    vec3 total = vec3(0.0);\n" +
                        "$indent    for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {",
                ),
            )
            assertTrue(
                "Diffuse without SSS must emit unscaled ambient and single accumulation line",
                noSss.contains(
                    "$indent        vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265);\n" +
                        "$indent        total += (projDiffuse + projAmb) * projVis;\n" +
                        "$indent    }",
                ),
            )
            assertTrue("Closing brace must use exact indent", noSss.endsWith("\n$indent}"))

            val withSss = spotProjectorDiffuseHelperSnippet(indent, includeSubsurface = true)
            assertTrue(
                "Diffuse with SSS must include viewDir in signature",
                withSss.startsWith("vec3 evalSpotProjectorsDiffuse(highp vec3 worldPos, vec3 n, vec3 albedoLin, vec3 viewDir) {\n"),
            )
            assertTrue(
                "Diffuse with SSS must hoist subsurface uniforms immediately before loop with exact indent",
                withSss.contains(
                    "$indent    vec3 total = vec3(0.0);\n" +
                        "$indent    bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;\n" +
                        "$indent    float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);\n" +
                        "$indent    float sssPower = max(uSubsurfaceParams.y, 1.0);\n" +
                        "$indent    vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));\n" +
                        "$indent    for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {",
                ),
            )
            assertTrue(
                "Diffuse with SSS must accumulate diffuse subsurface term with exact indent",
                withSss.contains(
                    "$indent        total += (projDiffuse + projAmb) * projVis;\n" +
                        "$indent        if (hasSss) {\n" +
                        "$indent            total += evalSkinSubsurface(\n" +
                        "$indent                n,\n" +
                        "$indent                viewDir,\n" +
                        "$indent                projL,\n" +
                        "$indent                dlit * (3.25 * distAtten / 3.14159265),\n" +
                        "$indent                albedoLin,\n" +
                        "$indent                sssColor,\n" +
                        "$indent                sssThickness,\n" +
                        "$indent                sssPower\n" +
                        "$indent            ) * projVis;\n" +
                        "$indent        }\n" +
                        "$indent    }",
                ),
            )
            assertTrue("Closing brace must use exact indent", withSss.endsWith("\n$indent}"))
        }
    }

    @Test
    fun spotProjectorPbrHelperSnippetCoversAllFlagCombinationsAndCustomIndent() {
        val defaultSnippet = spotProjectorPbrHelperSnippet("            ")
        val explicitDefault = spotProjectorPbrHelperSnippet(
            indent = "            ",
            includeClearcoatSheen = false,
            includeSubsurface = false,
        )
        assertEquals("Default PBR helper must match explicit false flags", explicitDefault, defaultSnippet)

        for (indent in listOf("", "    ", "            ")) {
            for (includeClearcoatSheen in listOf(false, true)) {
                for (includeSubsurface in listOf(false, true)) {
                    val snippet = spotProjectorPbrHelperSnippet(
                        indent = indent,
                        includeClearcoatSheen = includeClearcoatSheen,
                        includeSubsurface = includeSubsurface,
                    )

                    val expectedHeader = if (includeClearcoatSheen) {
                        "vec3 evalSpotProjectorsPbr(\n" +
                            "$indent    highp vec3 worldPos,\n" +
                            "$indent    vec3 n,\n" +
                            "$indent    vec3 viewDir,\n" +
                            "$indent    vec3 albedoLin,\n" +
                            "$indent    float metallic,\n" +
                            "$indent    float roughness,\n" +
                            "$indent    vec3 F0,\n" +
                            "$indent    float ao,\n" +
                            "$indent    vec3 ccN,\n" +
                            "$indent    float clearcoat,\n" +
                            "$indent    float ccRoughness,\n" +
                            "$indent    vec3 sheenColor,\n" +
                            "$indent    float sheenRoughness,\n" +
                            "$indent    float sheenMax\n" +
                            "$indent) {\n"
                    } else {
                        "vec3 evalSpotProjectorsPbr(\n" +
                            "$indent    highp vec3 worldPos,\n" +
                            "$indent    vec3 n,\n" +
                            "$indent    vec3 viewDir,\n" +
                            "$indent    vec3 albedoLin,\n" +
                            "$indent    float metallic,\n" +
                            "$indent    float roughness,\n" +
                            "$indent    vec3 F0,\n" +
                            "$indent    float ao\n" +
                            "$indent) {\n"
                    }
                    assertTrue(
                        "PBR signature header mismatch for clearcoat=$includeClearcoatSheen sss=$includeSubsurface indent='${indent.length}'",
                        snippet.startsWith(expectedHeader),
                    )

                    val expectedDirect = if (includeClearcoatSheen) {
                        "$indent        vec3 projRadiance = dlit * (3.25 * distAtten);\n" +
                            "$indent        vec3 projDirect = evalPbrLightLayered(n, ccN, viewDir, projL, projRadiance, albedoLin, metallic, roughness, F0, clearcoat, ccRoughness, sheenColor, sheenRoughness, sheenMax);"
                    } else {
                        "$indent        vec3 projRadiance = dlit * (3.25 * distAtten);\n" +
                            "$indent        vec3 projDirect = evalPbrLightF0(n, viewDir, projL, projRadiance, albedoLin, metallic, roughness, F0);"
                    }
                    assertTrue("PBR direct lighting block mismatch", snippet.contains(expectedDirect))

                    assertTrue(
                        "PBR ambient must include metallic and ao scaling",
                        snippet.contains(
                            "$indent        vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265) * (1.0 - metallic) * ao;",
                        ),
                    )

                    if (includeSubsurface) {
                        assertTrue(
                            "PBR with SSS must hoist subsurface uniforms before loop",
                            snippet.contains(
                                "$indent    vec3 total = vec3(0.0);\n" +
                                    "$indent    bool hasSss = uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001;\n" +
                                    "$indent    float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);\n" +
                                    "$indent    float sssPower = max(uSubsurfaceParams.y, 1.0);\n" +
                                    "$indent    vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));\n" +
                                    "$indent    for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {",
                            ),
                        )
                        assertTrue(
                            "PBR with SSS must weight subsurface by (1.0 - metallic) * projVis",
                            snippet.contains(
                                "$indent        total += (projDirect + projAmb) * projVis;\n" +
                                    "$indent        if (hasSss) {\n" +
                                    "$indent            total += evalSkinSubsurface(\n" +
                                    "$indent                n,\n" +
                                    "$indent                viewDir,\n" +
                                    "$indent                projL,\n" +
                                    "$indent                projRadiance,\n" +
                                    "$indent                albedoLin,\n" +
                                    "$indent                sssColor,\n" +
                                    "$indent                sssThickness,\n" +
                                    "$indent                sssPower\n" +
                                    "$indent            ) * ((1.0 - metallic) * projVis);\n" +
                                    "$indent        }\n" +
                                    "$indent    }",
                            ),
                        )
                    } else {
                        assertFalse("PBR without SSS must omit hasSss hoisting", snippet.contains("bool hasSss"))
                        assertFalse("PBR without SSS must omit evalSkinSubsurface", snippet.contains("evalSkinSubsurface("))
                        assertTrue(
                            "PBR without SSS must have no blank line between total and loop",
                            snippet.contains(
                                "$indent    vec3 total = vec3(0.0);\n" +
                                    "$indent    for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {",
                            ),
                        )
                        assertTrue(
                            "PBR without SSS must emit single accumulation line",
                            snippet.contains(
                                "$indent        total += (projDirect + projAmb) * projVis;\n" +
                                    "$indent    }",
                            ),
                        )
                    }
                    assertTrue("Closing brace must use exact indent", snippet.endsWith("\n$indent}"))
                }
            }
        }
    }
}
