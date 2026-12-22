package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.LightImageParams
import app.linkpoint.core.scene.LightParams
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.MemoryTrimTier
import app.linkpoint.viewer.world.gles.GLES_PROJECTOR_SHADOW_BIAS
import app.linkpoint.viewer.world.gles.GLES_PROJECTOR_SHADOW_MAP_SIZE
import app.linkpoint.viewer.world.gles.GLES_PROJECTOR_SHADOW_STRENGTH
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesLightSceneEntry
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesProjectorTextureHandle
import app.linkpoint.viewer.world.gles.GlesProjectorUniformBuffers
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.buildGlesProjectorLightSpaceMatrix
import app.linkpoint.viewer.world.gles.clearGlesActiveProjectors
import app.linkpoint.viewer.world.gles.collectActiveGlesProjectorTextures
import app.linkpoint.viewer.world.gles.evaluateGlesProjectorShadowVisibility
import app.linkpoint.viewer.world.gles.hasGlesProjectorShadowPoseChanged
import app.linkpoint.viewer.world.gles.projectGlesProjectorWorldPoint
import app.linkpoint.viewer.world.gles.resolveGlesProjectorBudget
import app.linkpoint.viewer.world.gles.resolveGlesProjectorShadowTextureUnit
import app.linkpoint.viewer.world.gles.resolveGlesSpotProjectors
import app.linkpoint.viewer.world.gles.scrubGlesActiveProjectorsOnTextureDestroy
import app.linkpoint.viewer.world.gles.shouldRedrawGlesProjectorShadowMap
import app.linkpoint.viewer.world.gles.shouldRenderGlesProjectorShadowMap
import app.linkpoint.viewer.world.gles.uploadGlesProjectorUniforms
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

        // ES 3.0 uses FrameUniforms UBO for PBR local point lights + ES 3.0 PBR spotlight projectors with shadow PCF.
        assertTrue("ES3 TERRAIN VS must declare FrameUniforms", es3.vertexSource.contains("layout(std140) uniform FrameUniforms"))
        assertTrue("ES3 TERRAIN FS must declare FrameUniforms", es3.fragmentSource.contains("layout(std140) uniform FrameUniforms"))
        assertTrue("ES3 TERRAIN FS must loop over uLightCount", es3.fragmentSource.contains("if (i >= uLightCount) break;"))
        assertTrue("ES3 TERRAIN FS must evaluate uLightPosRange", es3.fragmentSource.contains("uLightPosRange[i].xyz - vWorldPos"))
        assertTrue(
            "ES3 TERRAIN FS must shade local point lights with evalPbrLightF0",
            es3.fragmentSource.contains("direct += evalPbrLightF0(n, viewDir, pDir, uLightColorInt[i].rgb * (uLightColorInt[i].a * att * 2.2), albedoLin, metallic, roughness, F0);"),
        )
        assertTrue(
            "ES3 TERRAIN FS must evaluate ES3 PBR spot projectors",
            es3.fragmentSource.contains("direct += evalSpotProjectorsPbr(vWorldPos, n, viewDir, albedoLin, metallic, roughness, F0, ao);"),
        )
        assertFalse(
            "ES3 TERRAIN FS must not fall back to diffuse spot projectors",
            es3.fragmentSource.contains("evalSpotProjectorsDiffuse("),
        )
        assertTrue("ES3 TERRAIN FS must declare uProjShadowMap", es3.fragmentSource.contains("uniform highp sampler2D uProjShadowMap;"))
        assertTrue("ES3 TERRAIN FS must declare uProjShadowViewProj", es3.fragmentSource.contains("uniform highp mat4 uProjShadowViewProj;"))
        assertTrue("ES3 TERRAIN FS must declare uProjShadowParams", es3.fragmentSource.contains("uniform highp vec4 uProjShadowParams;"))
        assertTrue("ES3 TERRAIN FS must sample uProjShadowMap in 2x2 PCF", es3.fragmentSource.contains("texture(uProjShadowMap, proj.xy + vec2("))
        assertTrue(
            "ES3 TERRAIN FS must shadow projector index 0 when uProjShadowParams.x > 0.5",
            es3.fragmentSource.contains("float projShadow = (i == 0 && uProjShadowParams.x > 0.5) ? sampleProjectorShadowPcf(worldPos, projNl) : 1.0;"),
        )

        // ES 2.0 declares standalone point-light uniform arrays and evaluates them without FrameUniforms or projectors.
        assertTrue("ES2 TERRAIN FS must declare uLightCount", es2.fragmentSource.contains("uniform int uLightCount;"))
        assertTrue(
            "ES2 TERRAIN FS must declare uLightPosRange",
            es2.fragmentSource.contains("uniform HIGHP vec4 uLightPosRange[${GlesShaderCatalog.MAX_POINT_LIGHTS}];"),
        )
        assertTrue(
            "ES2 TERRAIN FS must declare uLightColorInt",
            es2.fragmentSource.contains("uniform vec4 uLightColorInt[${GlesShaderCatalog.MAX_POINT_LIGHTS}];"),
        )
        assertTrue("ES2 TERRAIN FS must loop over uLightCount", es2.fragmentSource.contains("if (i >= uLightCount) break;"))
        assertTrue("ES2 TERRAIN FS must accumulate uLightColorInt", es2.fragmentSource.contains("accum += uLightColorInt[i].rgb"))
        assertFalse("ES2 TERRAIN FS must not declare uProjCount", es2.fragmentSource.contains("uProjCount"))
        assertFalse("ES2 TERRAIN FS must not declare uProjShadowMap", es2.fragmentSource.contains("uProjShadowMap"))
        assertFalse("ES2 TERRAIN FS must not use textureLod", es2.fragmentSource.contains("textureLod("))
    }

    @Test
    fun es3PbrEnvSpecUsesReflectionVectorProceduralIbl() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue("${id.name} ES3 PBR must compute reflection vector", es3Fs.contains("vec3 reflDir = reflect(-viewDir, n);"))
            assertTrue("${id.name} ES3 PBR must blend sky horizon and zenith", es3Fs.contains("vec3 sharpEnv = mix(skyHorizon, skyZenith, skyT);"))
            assertTrue("${id.name} ES3 PBR must include ground bounce", es3Fs.contains("groundBounce"))
            assertTrue("${id.name} ES3 PBR must include roughness-attenuated sun sheen", es3Fs.contains("vec3 sunSheen = uLightColor *"))
            assertTrue("${id.name} ES3 PBR must blur reflection env with roughness", es3Fs.contains("vec3 envColor = mix(sharpEnv, roughEnv, roughness * roughness) + sunSheen;"))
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
                es3Fs.contains("vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb);"),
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
        localId = 42L,
        texture = UUID(1L, 2L),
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
    fun litShadersPerformProjectorShadowPcfForIndexZeroInBothPbrAndDiffuseEvaluators() {
        for (id in listOf(GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.RIGGED_MESH)) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue("${id.name} ES3 must declare uProjShadowViewProj", es3Fs.contains("uniform highp mat4 uProjShadowViewProj;"))
            assertTrue("${id.name} ES3 must declare uProjShadowParams", es3Fs.contains("uniform highp vec4 uProjShadowParams;"))
            assertTrue("${id.name} ES3 must declare uProjShadowMap", es3Fs.contains("uniform highp sampler2D uProjShadowMap;"))
            assertTrue("${id.name} ES3 must define sampleProjectorShadowPcf", es3Fs.contains("float sampleProjectorShadowPcf(highp vec3 worldPos, float ndl)"))
            assertTrue("${id.name} ES3 must sample uProjShadowMap with 2x2 PCF", es3Fs.contains("texture(uProjShadowMap, proj.xy + vec2(-0.5 * t, -0.5 * t)).r"))

            val diffuseStart = es3Fs.indexOf("vec3 evalSpotProjectorsDiffuse(")
            val pbrStart = es3Fs.indexOf("vec3 evalSpotProjectorsPbr(")
            assertTrue("${id.name} ES3 must define evalSpotProjectorsDiffuse", diffuseStart >= 0)
            assertTrue("${id.name} ES3 must define evalSpotProjectorsPbr", pbrStart > diffuseStart)
            val diffuseBody = es3Fs.substring(diffuseStart, pbrStart)
            val pbrBody = es3Fs.substring(pbrStart)
            val shadowCheck = "float projShadow = (i == 0 && uProjShadowParams.x > 0.5) ? sampleProjectorShadowPcf(worldPos, projNl) : 1.0;"
            assertTrue("${id.name} evalSpotProjectorsDiffuse must check projector 0 shadow", diffuseBody.contains(shadowCheck))
            assertTrue("${id.name} evalSpotProjectorsDiffuse must occlude diffuse and ambient", diffuseBody.contains("total += (projDiffuse + projAmb) * projShadow;"))
            assertTrue("${id.name} evalSpotProjectorsPbr must check projector 0 shadow", pbrBody.contains(shadowCheck))
            assertTrue("${id.name} evalSpotProjectorsPbr must occlude direct and ambient", pbrBody.contains("total += (projDirect + projAmb) * projShadow;"))

            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse("${id.name} ES2 must not declare uProjShadowMap", es2Fs.contains("uProjShadowMap"))
            assertFalse("${id.name} ES2 must not declare uProjShadowParams", es2Fs.contains("uProjShadowParams"))
        }
    }

    @Test
    fun projectorShadowGatingRequiresEs3ActiveProjectorDetailTwoAndHealthyPowerAndGpu() {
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
            "ES 2.0 must never run projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = false,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Missing active projector must skip shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = false,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "shadowDetail < 2 must skip projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 1,
                batterySaverEnabled = false,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "Battery Saver must skip projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = true,
                gpuOverloaded = false,
            ),
        )
        assertFalse(
            "GPU overload must skip projector shadow pass",
            shouldRenderGlesProjectorShadowMap(
                isEs3 = true,
                hasActiveProjector = true,
                shadowDetail = 3,
                batterySaverEnabled = false,
                gpuOverloaded = true,
            ),
        )
    }

    @Test
    fun projectorLightSpaceMatrixProjectsStandardGlDepthAndOccludesBehindWall() {
        val projector = testSpotProjector(
            origin = Vec3(0f, 0f, 2f),
            axis = Vec3(0f, 1f, 0f),
            right = Vec3(1f, 0f, 0f),
            up = Vec3(0f, 0f, 1f),
            near = 0.5f,
            far = 20f,
        )
        val lightSpace = buildGlesProjectorLightSpaceMatrix(projector)

        val nearPlanePoint = Vec3(0f, 0.5f, 2f)
        val farPlanePoint = Vec3(0f, 20f, 2f)
        val nearPoint = Vec3(0f, 3f, 2f)
        val wallPoint = Vec3(0f, 5f, 2f)
        val farPoint = Vec3(0f, 8f, 2f)
        val facingLight = Vec3(0f, -1f, 0f)

        val nearPlaneProj = projectGlesProjectorWorldPoint(lightSpace, nearPlanePoint)
        val farPlaneProj = projectGlesProjectorWorldPoint(lightSpace, farPlanePoint)
        val nearProj = projectGlesProjectorWorldPoint(lightSpace, nearPoint)
        val wallProj = projectGlesProjectorWorldPoint(lightSpace, wallPoint)
        val farProj = projectGlesProjectorWorldPoint(lightSpace, farPoint)

        // Standard OpenGL ES clip depth [-1, 1] mapped to [0, 1]: near -> 0, far -> 1.
        assertEquals(0.5f, nearPlaneProj[0], 1e-4f)
        assertEquals(0.5f, nearPlaneProj[1], 1e-4f)
        assertEquals(0f, nearPlaneProj[2], 1e-4f)
        assertEquals(0.5f, farPlaneProj[0], 1e-4f)
        assertEquals(0.5f, farPlaneProj[1], 1e-4f)
        assertEquals(1f, farPlaneProj[2], 1e-4f)

        // Standard GL_LESS depth order: closer surfaces have strictly smaller depth.
        assertTrue("nearPoint depth < wallPoint depth", nearProj[2] < wallProj[2])
        assertTrue("wallPoint depth < farPoint depth", wallProj[2] < farProj[2])

        val wallDepth = wallProj[2]
        assertEquals(
            "Wall front face stays lit with bias",
            1f,
            evaluateGlesProjectorShadowVisibility(lightSpace, wallPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface in front of wall stays lit",
            1f,
            evaluateGlesProjectorShadowVisibility(lightSpace, nearPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
        assertEquals(
            "Surface behind wall receives zero direct projector light",
            0f,
            evaluateGlesProjectorShadowVisibility(lightSpace, farPoint, facingLight, projector.origin, wallDepth),
            0f,
        )
    }

    @Test
    fun projectorShadowDirtyCacheSkipsStationaryAndInvalidatesOnPoseFrustumStructureTerrainAndMotion() {
        val base = testSpotProjector()
        assertFalse(
            "Identical pose and frustum must not mark projector changed",
            hasGlesProjectorShadowPoseChanged(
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
                cur = base,
            ),
        )
        assertTrue(
            "Origin translation must invalidate pose",
            hasGlesProjectorShadowPoseChanged(
                prevOriginX = base.origin.x + 0.05f,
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
                cur = base,
            ),
        )
        assertTrue(
            "FOV change must invalidate frustum",
            hasGlesProjectorShadowPoseChanged(
                prevOriginX = base.origin.x,
                prevOriginY = base.origin.y,
                prevOriginZ = base.origin.z,
                prevAxisX = base.axis.x,
                prevAxisY = base.axis.y,
                prevAxisZ = base.axis.z,
                prevUpX = base.up.x,
                prevUpY = base.up.y,
                prevUpZ = base.up.z,
                prevTanHalfFov = base.tanHalfFov + 0.05f,
                prevAspect = base.aspect,
                prevNear = base.near,
                prevFar = base.far,
                cur = base,
            ),
        )

        // Stationary scene skips redraw until maxStaleFrames.
        assertFalse(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                projectorChanged = false,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 30,
                projectorChanged = false,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        // Structural version, terrain visibility, pose change, or dynamic motion forces redraw.
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                projectorChanged = true,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                projectorChanged = false,
                structuralVersionChanged = true,
                terrainVisibilityChanged = false,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                projectorChanged = false,
                structuralVersionChanged = false,
                terrainVisibilityChanged = true,
                hasDynamicSceneMotion = false,
            ),
        )
        assertTrue(
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                projectorChanged = false,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.STANDARD,
            ),
        )
        assertFalse(
            "Constrained tier throttles dynamic motion cadence to 2 frames",
            shouldRedrawGlesProjectorShadowMap(
                hasValidCachedShadow = true,
                targetReallocated = false,
                framesSinceLastRedraw = 1,
                projectorChanged = false,
                structuralVersionChanged = false,
                terrainVisibilityChanged = false,
                hasDynamicSceneMotion = true,
                deviceTier = DeviceTier.CONSTRAINED,
            ),
        )
    }

    @Test
    fun uploadGlesProjectorUniformsBindsShadowMapOnUnitAfterProjMap1AndFallsBackWhenInactive() {
        assertEquals(7, resolveGlesProjectorShadowTextureUnit(firstTextureUnit = 5))
        assertEquals(8, resolveGlesProjectorShadowTextureUnit(firstTextureUnit = 6))

        val projector = testSpotProjector()
        val active = listOf(
            app.linkpoint.viewer.world.gles.GlesActiveProjector(
                projector = projector,
                textureGlId = 301,
                flipY = false,
            ),
        )
        val buffers = GlesProjectorUniformBuffers()
        buffers.pack(active)
        val matrix = buildGlesProjectorLightSpaceMatrix(projector)
        buffers.packShadow(
            active = true,
            lightViewProj = matrix,
            shadowMapTexId = 777,
            shadowMapSize = GLES_PROJECTOR_SHADOW_MAP_SIZE,
        )

        val uniformIds = mapOf(
            "uProjCount" to 1,
            "uProjOriginNear" to 2,
            "uProjAxisTanHalf" to 3,
            "uProjRightAspect" to 4,
            "uProjUpRange" to 5,
            "uProjCenterSize" to 6,
            "uProjColorFalloff" to 7,
            "uProjFocusAmbLodFlip" to 8,
            "uProjMap0" to 9,
            "uProjMap1" to 10,
            "uProjShadowViewProj" to 11,
            "uProjShadowParams" to 12,
            "uProjShadowMap" to 13,
        )
        val dummyProgram = GlesProgram(GlesShaderProgramId.PRIM_LIT, handle = 1, glslVersionLabel = "300 es", maxBones = 0)

        // Lit pass: firstTextureUnit = 5 -> uProjMap0 = 5, uProjMap1 = 6, uProjShadowMap = 7.
        val boundByUnitLit = LinkedHashMap<Int, Int>()
        val samplerUnitsLit = LinkedHashMap<Int, Int>()
        var uploadedParamsLit = FloatArray(4)
        var uploadedMatrixLit: FloatArray? = null
        var currentUnit = -1
        uploadGlesProjectorUniforms(
            program = dummyProgram,
            projectors = active,
            buffers = buffers,
            firstTextureUnit = 5,
            whiteTextureId = 99,
            activateTextureUnit = { currentUnit = it },
            bindTexture2D = { glId -> boundByUnitLit[currentUnit] = glId },
            uniform1i = { loc, value -> samplerUnitsLit[loc] = value },
            uniform4f = { loc, x, y, z, w ->
                if (loc == 12) uploadedParamsLit = floatArrayOf(x, y, z, w)
            },
            uniform4fv = { _, _, _ -> },
            uniformMatrix4fv = { loc, values ->
                if (loc == 11) uploadedMatrixLit = values.copyOf()
            },
            lookupUniform = { name -> uniformIds[name] ?: -1 },
        )
        assertEquals(7, samplerUnitsLit[13])
        assertEquals(777, boundByUnitLit[7])
        assertEquals(1f, uploadedParamsLit[0], 0f)
        assertEquals(1f / 512f, uploadedParamsLit[1], 1e-6f)
        assertEquals(GLES_PROJECTOR_SHADOW_BIAS, uploadedParamsLit[2], 1e-6f)
        assertEquals(GLES_PROJECTOR_SHADOW_STRENGTH, uploadedParamsLit[3], 1e-6f)
        assertNotNull(uploadedMatrixLit)

        // Terrain pass: firstTextureUnit = 6 -> uProjMap0 = 6, uProjMap1 = 7, uProjShadowMap = 8.
        val boundByUnitTerrain = LinkedHashMap<Int, Int>()
        val samplerUnitsTerrain = LinkedHashMap<Int, Int>()
        uploadGlesProjectorUniforms(
            program = dummyProgram,
            projectors = active,
            buffers = buffers,
            firstTextureUnit = 6,
            whiteTextureId = 99,
            activateTextureUnit = { currentUnit = it },
            bindTexture2D = { glId -> boundByUnitTerrain[currentUnit] = glId },
            uniform1i = { loc, value -> samplerUnitsTerrain[loc] = value },
            uniform4f = { _, _, _, _, _ -> },
            uniform4fv = { _, _, _ -> },
            uniformMatrix4fv = { _, _ -> },
            lookupUniform = { name -> uniformIds[name] ?: -1 },
        )
        assertEquals(8, samplerUnitsTerrain[13])
        assertEquals(777, boundByUnitTerrain[8])

        // Inactive shadow binds whiteTextureId and disables uProjShadowParams.x.
        buffers.clearShadow()
        var disabledParams = floatArrayOf(1f, 1f, 1f, 1f)
        val boundInactive = LinkedHashMap<Int, Int>()
        uploadGlesProjectorUniforms(
            program = dummyProgram,
            projectors = active,
            buffers = buffers,
            firstTextureUnit = 5,
            whiteTextureId = 99,
            activateTextureUnit = { currentUnit = it },
            bindTexture2D = { glId -> boundInactive[currentUnit] = glId },
            uniform1i = { _, _ -> },
            uniform4f = { loc, x, y, z, w ->
                if (loc == 12) disabledParams = floatArrayOf(x, y, z, w)
            },
            uniform4fv = { _, _, _ -> },
            uniformMatrix4fv = { _, _ -> },
            lookupUniform = { name -> uniformIds[name] ?: -1 },
        )
        assertEquals(0f, disabledParams[0], 0f)
        assertEquals(99, boundInactive[7])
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
                "size" to GLES_PROJECTOR_SHADOW_MAP_SIZE,
            )) {
                val field = pass.javaClass.getDeclaredField(name)
                field.isAccessible = true
                field.setInt(pass, value)
            }
        }

        fun assertReleased() {
            assertEquals(0, env.projectorShadowMapTexId)
            assertEquals(0, env.projectorShadowMapSize)
            assertFalse(env.projectorShadowActiveThisFrame)
            val fboField = pass.javaClass.getDeclaredField("fbo")
            fboField.isAccessible = true
            assertEquals(0, fboField.getInt(pass))
        }

        try {
            // No active projector
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                projector = null,
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
            )
            assertReleased()

            // Shadow detail < 2
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                projector = projector,
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                shadowDetail = 1,
                batterySaverEnabled = false,
                renderTerrain = false,
            )
            assertReleased()

            // Battery Saver active
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                projector = projector,
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                shadowDetail = 3,
                batterySaverEnabled = true,
                renderTerrain = false,
            )
            assertReleased()

            // GPU overloaded
            seedProjectorTarget()
            env.renderProjectorShadowMap(
                projector = projector,
                depthProgram = null,
                riggedDepthProgram = null,
                uniformBuffers = ubo,
                uboReady = false,
                opaqueItems = emptyList(),
                shadowDetail = 3,
                batterySaverEnabled = false,
                renderTerrain = false,
                gpuOverloaded = true,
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
}
