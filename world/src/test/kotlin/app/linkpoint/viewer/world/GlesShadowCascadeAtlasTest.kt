package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_FAR_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_NEAR
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_NEAR_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GlesDrawItem
import app.linkpoint.viewer.world.gles.GlesDrawShadowState
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesProgram
import app.linkpoint.viewer.world.gles.GlesProjectorShadowPass
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesShadowPassGlOps
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesUniformBuffers
import app.linkpoint.viewer.world.gles.buildGlesSunShadowLightView
import app.linkpoint.viewer.world.gles.isSphereInGlesSunShadowVolume
import app.linkpoint.viewer.world.gles.renderSunShadowMapImpl
import app.linkpoint.viewer.world.gles.resolveGlesProjectorShadowSlotSize
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowAtlasLayout
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowCascadeCount
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowFarPlane
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowLightDist
import app.linkpoint.viewer.world.gles.resolveGlesSunShadowTileRect
import app.linkpoint.viewer.world.gles.shouldRenderGlesSunShadowMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import java.util.UUID

/**
 * Pure-Kotlin unit tests for OpenGL ES 3.0 2-cascade 2D shadow atlas layout, `GL_MAX_TEXTURE_SIZE`
 * clamping, per-tile viewport/scissor rectangles, interior UV clamp bounds, per-cascade
 * bounding-sphere culling, VRAM byte accounting, and ES 3.0 vs ES 2.0 shader source contracts.
 */
class GlesShadowCascadeAtlasTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @Test
    fun cascadeCountAndAtlasDimensionsRespectDeviceTierAndReduction() {
        assertEquals(1, resolveGlesSunShadowCascadeCount(DeviceTier.CONSTRAINED, sunCascadeReduction = 0))
        assertEquals(1, resolveGlesSunShadowCascadeCount(DeviceTier.CONSTRAINED, sunCascadeReduction = 1))
        assertEquals(0, resolveGlesSunShadowCascadeCount(DeviceTier.CONSTRAINED, sunCascadeReduction = 2))
        assertEquals(2, resolveGlesSunShadowCascadeCount(DeviceTier.STANDARD, sunCascadeReduction = 0))
        assertEquals(2, resolveGlesSunShadowCascadeCount(DeviceTier.HIGH_END, sunCascadeReduction = 0))
        assertEquals(0, resolveGlesSunShadowCascadeCount(DeviceTier.STANDARD, sunCascadeReduction = 2))

        // CONSTRAINED tier stays on a single square tile.
        val constrainedLayout = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 1920,
            viewportHeight = 1080,
            shadowDetail = 2,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        assertEquals(1, constrainedLayout.cascadeCount)
        assertEquals(constrainedLayout.tileSize, constrainedLayout.atlasWidth)
        assertEquals(constrainedLayout.tileSize, constrainedLayout.atlasHeight)
        assertEquals(0f, constrainedLayout.farHalfExtent, 0f)

        // STANDARD and HIGH_END tiers pack 2 cascades side-by-side into a 2:1 atlas.
        for (tier in listOf(DeviceTier.STANDARD, DeviceTier.HIGH_END)) {
            val layout = resolveGlesSunShadowAtlasLayout(
                viewportWidth = 1920,
                viewportHeight = 1080,
                shadowDetail = 2,
                shadowResolutionScale = 1.0f,
                maxTextureSize = 4096,
                deviceTier = tier,
            )
            assertEquals(2, layout.cascadeCount)
            assertEquals(layout.tileSize * 2, layout.atlasWidth)
            assertEquals(layout.tileSize, layout.atlasHeight)
            assertEquals(GLES_SUN_SHADOW_NEAR_HALF_EXTENT, layout.nearHalfExtent, 0f)
            assertEquals(GLES_SUN_SHADOW_FAR_HALF_EXTENT, layout.farHalfExtent, 0f)
            // Near texel size is 32m / tileSize (3.125cm at 1024px, 6.25cm at 512px).
            assertEquals(32f / layout.tileSize.toFloat(), layout.nearTexelWorld, 1e-5f)
            assertEquals(192f / layout.tileSize.toFloat(), layout.farTexelWorld, 1e-5f)
        }
    }

    @Test
    fun atlasWidthClampsAgainstGlMaxTextureSize() {
        // Detail 3 requests 2048px per tile; with GL_MAX_TEXTURE_SIZE = 2048, 2 cascades clamp to 1024px tiles.
        val clamped2048 = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 2400,
            viewportHeight = 1080,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 2048,
            deviceTier = DeviceTier.STANDARD,
        )
        assertEquals(2, clamped2048.cascadeCount)
        assertEquals(1024, clamped2048.tileSize)
        assertEquals(2048, clamped2048.atlasWidth)
        assertEquals(1024, clamped2048.atlasHeight)

        // With GL_MAX_TEXTURE_SIZE = 1024, 2 cascades clamp to 512px tiles (1024x512 atlas).
        val clamped1024 = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 2400,
            viewportHeight = 1080,
            shadowDetail = 2,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 1024,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(2, clamped1024.cascadeCount)
        assertEquals(512, clamped1024.tileSize)
        assertEquals(1024, clamped1024.atlasWidth)
        assertEquals(512, clamped1024.atlasHeight)

        // With GL_MAX_TEXTURE_SIZE = 4096, detail 3 keeps 2048px tiles (4096x2048 atlas).
        val unclamped4096 = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 2400,
            viewportHeight = 1080,
            shadowDetail = 3,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.HIGH_END,
        )
        assertEquals(2, unclamped4096.cascadeCount)
        assertEquals(2048, unclamped4096.tileSize)
        assertEquals(4096, unclamped4096.atlasWidth)
        assertEquals(2048, unclamped4096.atlasHeight)
    }

    @Test
    fun tileViewportScissorRectsAndInteriorUvClampPreventCrossTileBleed() {
        val layout = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 1920,
            viewportHeight = 1080,
            shadowDetail = 2,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.STANDARD,
        )
        val tile0 = resolveGlesSunShadowTileRect(layout, cascadeIndex = 0)
        val tile1 = resolveGlesSunShadowTileRect(layout, cascadeIndex = 1)

        // Left tile [0, 0, tileSize, tileSize], right tile [tileSize, 0, tileSize, tileSize].
        assertEquals(0, tile0.x)
        assertEquals(0, tile0.y)
        assertEquals(layout.tileSize, tile0.width)
        assertEquals(layout.tileSize, tile0.height)
        assertEquals(0f, tile0.minU, 0f)
        assertEquals(0.5f, tile0.maxU, 0f)

        assertEquals(layout.tileSize, tile1.x)
        assertEquals(0, tile1.y)
        assertEquals(layout.tileSize, tile1.width)
        assertEquals(layout.tileSize, tile1.height)
        assertEquals(0.5f, tile1.minU, 0f)
        assertEquals(1f, tile1.maxU, 0f)

        // Interior UV clamp keeps a full 1.5-texel safety margin on both sides of the u = 0.5 seam.
        val expectedPadU = 1.5f * layout.invAtlasWidth
        val expectedPadV = 1.5f * layout.invAtlasHeight
        assertEquals(expectedPadU, tile0.clampedMinU, 1e-6f)
        assertEquals(0.5f - expectedPadU, tile0.clampedMaxU, 1e-6f)
        assertEquals(0.5f + expectedPadU, tile1.clampedMinU, 1e-6f)
        assertEquals(1f - expectedPadU, tile1.clampedMaxU, 1e-6f)
        assertEquals(expectedPadV, tile0.clampedMinV, 1e-6f)
        assertEquals(1f - expectedPadV, tile0.clampedMaxV, 1e-6f)
        assertTrue(
            "Tile 0 clamped max U plus bilinear half-texel must remain strictly below 0.5 seam",
            tile0.clampedMaxU + 0.5f * layout.invAtlasWidth < 0.5f,
        )
        assertTrue(
            "Tile 1 clamped min U minus bilinear half-texel must remain strictly above 0.5 seam",
            tile1.clampedMinU - 0.5f * layout.invAtlasWidth > 0.5f,
        )

        // Single-cascade tile covers [0, 1] with interior clamp.
        val singleLayout = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 1920,
            viewportHeight = 1080,
            shadowDetail = 2,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 4096,
            deviceTier = DeviceTier.CONSTRAINED,
        )
        val singleTile = resolveGlesSunShadowTileRect(singleLayout, cascadeIndex = 0)
        assertEquals(0, singleTile.x)
        assertEquals(singleLayout.tileSize, singleTile.width)
        assertEquals(0f, singleTile.minU, 0f)
        assertEquals(1f, singleTile.maxU, 0f)
        assertEquals(1.5f * singleLayout.invAtlasWidth, singleTile.clampedMinU, 1e-6f)
        assertEquals(1f - 1.5f * singleLayout.invAtlasWidth, singleTile.clampedMaxU, 1e-6f)
    }

    @Test
    fun perCascadeBoundingSphereCullingSeparatesNearAndFarCasters() {
        val nearView = FloatArray(16)
        val farView = FloatArray(16)
        val nearLightDist = resolveGlesSunShadowLightDist(GLES_SUN_SHADOW_NEAR_HALF_EXTENT)
        val farLightDist = resolveGlesSunShadowLightDist(GLES_SUN_SHADOW_FAR_HALF_EXTENT)
        val nearFarPlane = resolveGlesSunShadowFarPlane(nearLightDist)
        val farFarPlane = resolveGlesSunShadowFarPlane(farLightDist)

        buildGlesSunShadowLightView(
            focusX = 128f,
            focusY = 128f,
            focusZ = 25f,
            dirX = 0f,
            dirY = 0f,
            dirZ = 1f,
            shadowSize = 1024,
            outLightView = nearView,
            halfExtent = GLES_SUN_SHADOW_NEAR_HALF_EXTENT,
            lightDist = nearLightDist,
        )
        buildGlesSunShadowLightView(
            focusX = 128f,
            focusY = 128f,
            focusZ = 25f,
            dirX = 0f,
            dirY = 0f,
            dirZ = 1f,
            shadowSize = 1024,
            outLightView = farView,
            halfExtent = GLES_SUN_SHADOW_FAR_HALF_EXTENT,
            lightDist = farLightDist,
        )

        // Object at 8m from focus is inside both near (16m) and far (96m) cascades.
        assertTrue(
            isSphereInGlesSunShadowVolume(
                lightView = nearView,
                centerX = 136f,
                centerY = 128f,
                centerZ = 25f,
                radius = 1f,
                halfExtent = GLES_SUN_SHADOW_NEAR_HALF_EXTENT,
                near = GLES_SUN_SHADOW_NEAR,
                far = nearFarPlane,
            ),
        )
        assertTrue(
            isSphereInGlesSunShadowVolume(
                lightView = farView,
                centerX = 136f,
                centerY = 128f,
                centerZ = 25f,
                radius = 1f,
                halfExtent = GLES_SUN_SHADOW_FAR_HALF_EXTENT,
                near = GLES_SUN_SHADOW_NEAR,
                far = farFarPlane,
            ),
        )

        // Object at 64m from focus is culled from near (16m) cascade but included in far (96m) cascade.
        assertFalse(
            isSphereInGlesSunShadowVolume(
                lightView = nearView,
                centerX = 192f,
                centerY = 128f,
                centerZ = 25f,
                radius = 2f,
                halfExtent = GLES_SUN_SHADOW_NEAR_HALF_EXTENT,
                near = GLES_SUN_SHADOW_NEAR,
                far = nearFarPlane,
            ),
        )
        assertTrue(
            isSphereInGlesSunShadowVolume(
                lightView = farView,
                centerX = 192f,
                centerY = 128f,
                centerZ = 25f,
                radius = 2f,
                halfExtent = GLES_SUN_SHADOW_FAR_HALF_EXTENT,
                near = GLES_SUN_SHADOW_NEAR,
                far = farFarPlane,
            ),
        )

        // Object at 120m from focus is culled from both cascades.
        assertFalse(
            isSphereInGlesSunShadowVolume(
                lightView = farView,
                centerX = 248f,
                centerY = 128f,
                centerZ = 25f,
                radius = 2f,
                halfExtent = GLES_SUN_SHADOW_FAR_HALF_EXTENT,
                near = GLES_SUN_SHADOW_NEAR,
                far = farFarPlane,
            ),
        )
    }

    @Test
    fun es3ShadersDeclareSampler2dShadowAtlasClampAndNormalBiasWhileEs2RemainsClean() {
        val shadowReceivers = listOf(
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.WATER,
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_LIT_EXT,
            GlesShaderProgramId.RIGGED_MESH,
            GlesShaderProgramId.RIGGED_MESH_EXT,
        )
        for (id in shadowReceivers) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue(
                "${id.name} ES3 must declare uniform highp sampler2DShadow uShadowMap",
                es3Fs.contains("uniform highp sampler2DShadow uShadowMap;"),
            )
            assertTrue(
                "${id.name} ES3 must declare uLightViewProjFar, uShadowCascadeBounds, and uShadowBiasParams",
                es3Fs.contains("uniform highp mat4 uLightViewProjFar;") &&
                    es3Fs.contains("uniform highp vec4 uShadowCascadeBounds;") &&
                    es3Fs.contains("uniform highp vec4 uShadowBiasParams;"),
            )
            assertTrue(
                "${id.name} ES3 must clamp PCF taps inside [tileU.x + 1.5 * invW, tileU.y - 1.5 * invW]",
                es3Fs.contains("highp float minU = tileU.x + 1.5 * invW;") &&
                    es3Fs.contains("highp float maxU = tileU.y - 1.5 * invW;"),
            )
            assertTrue(
                "${id.name} ES3 must apply world-space normal-offset bias",
                es3Fs.contains("highp vec3 biasedPos = worldPos + worldNormal * normalOffset;"),
            )
            assertTrue(
                "${id.name} ES3 must sample hardware PCF via texture(uShadowMap, vec3(...))",
                es3Fs.contains("texture(uShadowMap, vec3(tap0, refZ))"),
            )
            assertTrue(
                "${id.name} ES3 must blend across the near-to-far cascade transition",
                es3Fs.contains("float blend = smoothstep(0.8, 1.0, nearEdge);"),
            )

            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse("${id.name} ES2 must not declare uShadowMap", es2Fs.contains("uShadowMap"))
            assertFalse("${id.name} ES2 must not declare uLightViewProj", es2Fs.contains("uLightViewProj"))
            assertFalse("${id.name} ES2 must not declare uShadowParams", es2Fs.contains("uShadowParams"))
            assertFalse("${id.name} ES2 must not declare uShadowCascadeBounds", es2Fs.contains("uShadowCascadeBounds"))
            assertFalse("${id.name} ES2 must not declare uShadowBiasParams", es2Fs.contains("uShadowBiasParams"))
            assertFalse("${id.name} ES2 must not reference sampler2DShadow", es2Fs.contains("sampler2DShadow"))
        }

        assertFalse(
            "ES 2.0 must never enable sun shadow rendering",
            shouldRenderGlesSunShadowMap(
                isEs3 = false,
                shadowDetail = 3,
                batterySaverEnabled = false,
                deviceTier = DeviceTier.HIGH_END,
            ),
        )
    }

    @Test
    fun shadowTargetBytesAccountsForTwoCascadeAtlasWidth() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fetcher = TextureFetcher(
            http = object : Http {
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
            },
            scope = scope,
            capability = { null },
        )
        val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, maxTextureSize = 4096)
        try {
            val env = GlesEnvironmentPasses(cache, isEs3 = true)
            GlesEnvironmentPasses::class.java.getDeclaredField("shadowDepthTex").apply {
                isAccessible = true
                setInt(env, 42)
            }
            GlesEnvironmentPasses::class.java.getDeclaredField("shadowSize").apply {
                isAccessible = true
                setInt(env, 1024)
            }
            GlesEnvironmentPasses::class.java.getDeclaredField("shadowAtlasWidth").apply {
                isAccessible = true
                setInt(env, 2048)
            }
            GlesEnvironmentPasses::class.java.getDeclaredField("shadowDepthBytesPerPixel").apply {
                isAccessible = true
                setInt(env, 3)
            }
            assertEquals(2048L * 1024L * 3L, env.shadowTargetBytes)
        } finally {
            cache.destroy()
            scope.cancel()
        }
    }

    private data class GlPassStateSnapshot(
        val boundFramebuffer: Int,
        val colorMaskR: Boolean,
        val colorMaskG: Boolean,
        val colorMaskB: Boolean,
        val colorMaskA: Boolean,
        val polygonOffsetFill: Boolean,
        val scissorTest: Boolean,
        val cullFace: Boolean,
        val viewportX: Int,
        val viewportY: Int,
        val viewportWidth: Int,
        val viewportHeight: Int,
    )

    private class RecordingShadowPassGlOps : GlesShadowPassGlOps {
        var boundFramebuffer: Int = 0
        var colorMaskR: Boolean = true
        var colorMaskG: Boolean = true
        var colorMaskB: Boolean = true
        var colorMaskA: Boolean = true
        var polygonOffsetFill: Boolean = false
        var scissorTest: Boolean = false
        var cullFace: Boolean = true
        var viewportX: Int = 0
        var viewportY: Int = 0
        var viewportWidth: Int = 0
        var viewportHeight: Int = 0

        val boundFramebufferHistory = ArrayList<Int>()
        val clearSnapshots = ArrayList<GlPassStateSnapshot>()
        val disableCullSnapshots = ArrayList<GlPassStateSnapshot>()
        var throwOnClearCall: Int = -1
        var throwOnDisableCullCall: Int = -1
        private var clearCalls = 0
        private var disableCullCalls = 0

        private fun snapshot(): GlPassStateSnapshot = GlPassStateSnapshot(
            boundFramebuffer = boundFramebuffer,
            colorMaskR = colorMaskR,
            colorMaskG = colorMaskG,
            colorMaskB = colorMaskB,
            colorMaskA = colorMaskA,
            polygonOffsetFill = polygonOffsetFill,
            scissorTest = scissorTest,
            cullFace = cullFace,
            viewportX = viewportX,
            viewportY = viewportY,
            viewportWidth = viewportWidth,
            viewportHeight = viewportHeight,
        )

        override fun glBindFramebuffer(target: Int, framebuffer: Int) {
            boundFramebuffer = framebuffer
            val _ = boundFramebufferHistory.add(framebuffer)
        }

        override fun glColorMask(red: Boolean, green: Boolean, blue: Boolean, alpha: Boolean) {
            colorMaskR = red
            colorMaskG = green
            colorMaskB = blue
            colorMaskA = alpha
        }

        override fun glEnable(cap: Int) {
            when (cap) {
                GLES20.GL_POLYGON_OFFSET_FILL -> polygonOffsetFill = true
                GLES20.GL_SCISSOR_TEST -> scissorTest = true
                GLES20.GL_CULL_FACE -> cullFace = true
            }
        }

        override fun glDisable(cap: Int) {
            when (cap) {
                GLES20.GL_POLYGON_OFFSET_FILL -> polygonOffsetFill = false

                GLES20.GL_SCISSOR_TEST -> scissorTest = false

                GLES20.GL_CULL_FACE -> {
                    cullFace = false
                    disableCullCalls++
                    val _ = disableCullSnapshots.add(snapshot())
                    if (disableCullCalls == throwOnDisableCullCall) {
                        throw IllegalStateException("Injected failure while face culling is disabled")
                    }
                }
            }
        }

        override fun glDepthMask(flag: Boolean) = Unit

        override fun glDepthFunc(func: Int) = Unit

        override fun glPolygonOffset(factor: Float, units: Float) = Unit

        override fun glCullFace(mode: Int) = Unit

        override fun glViewport(x: Int, y: Int, width: Int, height: Int) {
            viewportX = x
            viewportY = y
            viewportWidth = width
            viewportHeight = height
        }

        override fun glScissor(x: Int, y: Int, width: Int, height: Int) = Unit

        override fun glClearBufferfv(buffer: Int, drawbuffer: Int, value: FloatArray, offset: Int) {
            clearCalls++
            val _ = clearSnapshots.add(snapshot())
            if (clearCalls == throwOnClearCall) {
                throw IllegalStateException("Injected failure during shadow depth clear #$clearCalls")
            }
        }

        override fun glActiveTexture(texture: Int) = Unit

        override fun glBindTexture(target: Int, texture: Int) = Unit
    }

    private fun createEnvForShadowStateTest(
        deviceTier: DeviceTier,
        shadowFbo: Int,
        glOps: GlesShadowPassGlOps,
    ): Triple<CoroutineScope, GlesTextureCache, GlesEnvironmentPasses> {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fetcher = TextureFetcher(
            http = object : Http {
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
            },
            scope = scope,
            capability = { null },
        )
        val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, maxTextureSize = 4096)
        val env = GlesEnvironmentPasses(cache, isEs3 = true, deviceTier = deviceTier)
        val layout = resolveGlesSunShadowAtlasLayout(
            viewportWidth = 1920,
            viewportHeight = 1080,
            shadowDetail = 2,
            shadowResolutionScale = 1.0f,
            maxTextureSize = 4096,
            deviceTier = deviceTier,
        )
        env.shadowPassGlOps = glOps
        env.shadowFbo = shadowFbo
        env.shadowDepthTex = shadowFbo + 1
        env.shadowSize = layout.tileSize
        env.shadowAtlasWidth = layout.atlasWidth
        env.shadowCascadeCount = layout.cascadeCount
        return Triple(scope, cache, env)
    }

    private fun doubleSidedCasterNearFocus(focus: Vec3): GlesDrawItem<GlesMeshBuffer> {
        val mesh = GlesMeshBuffer(
            vbo = 11,
            ibo = 12,
            indexCount = 3,
            indexType = GLES20.GL_UNSIGNED_SHORT,
            vertexCount = 3,
            faceIndex = 0,
            isRigged = false,
            boundsCenter = Vec3(0f, 0f, 0f),
            boundsHalfExtents = Vec3(1f, 1f, 1f),
        )
        val modelMatrix = floatArrayOf(
            1f, 0f, 0f, 0f,
            0f, 1f, 0f, 0f,
            0f, 0f, 1f, 0f,
            focus.x + 2f, focus.y, focus.z, 1f,
        )
        return GlesDrawItem(
            localId = 101L,
            mesh = mesh,
            modelMatrix = modelMatrix,
            textureGlId = 0,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            colorA = 1f,
            doubleSided = true,
        )
    }

    private fun sampleSpotProjector(localId: Long, originX: Float): SpotProjector = SpotProjector(
        localId = localId,
        texture = UUID(0L, localId),
        origin = Vec3(originX, 128f, 30f),
        axis = Vec3(0f, 0f, -1f),
        right = Vec3(1f, 0f, 0f),
        up = Vec3(0f, 1f, 0f),
        tanHalfFov = 0.5f,
        aspect = 1f,
        near = 0.5f,
        far = 20f,
        range = 19.5f,
        focus = 1f,
        ambiance = 0f,
        projLod = 0f,
        colorR = 1f,
        colorG = 1f,
        colorB = 1f,
        falloff = 0.5f,
        size = 20f,
        center = Vec3(originX, 128f, 30f),
    )

    private fun assertCleanExitGlState(glOps: RecordingShadowPassGlOps) {
        assertEquals("Framebuffer 0 must be bound on pass exit", 0, glOps.boundFramebuffer)
        assertTrue("Color mask R must be restored", glOps.colorMaskR)
        assertTrue("Color mask G must be restored", glOps.colorMaskG)
        assertTrue("Color mask B must be restored", glOps.colorMaskB)
        assertTrue("Color mask A must be restored", glOps.colorMaskA)
        assertFalse("GL_POLYGON_OFFSET_FILL must be disabled on pass exit", glOps.polygonOffsetFill)
        assertFalse("GL_SCISSOR_TEST must be disabled on pass exit", glOps.scissorTest)
        assertTrue("GL_CULL_FACE must be enabled on pass exit", glOps.cullFace)
    }

    @Test
    fun multiCascadeSunShadowPassKeepsFboAndDepthOnlyStateAcrossCascadesAndRestoresOnExit() {
        val shadowFbo = 77
        val glOps = RecordingShadowPassGlOps()
        val (scope, cache, env) = createEnvForShadowStateTest(
            deviceTier = DeviceTier.STANDARD,
            shadowFbo = shadowFbo,
            glOps = glOps,
        )
        try {
            val focus = Vec3(128f, 128f, 25f)
            val depthProgram = GlesProgram(
                id = GlesShaderProgramId.SHADOW_DEPTH,
                handle = 1,
                glslVersionLabel = "300 es",
                maxBones = 0,
            )
            env.renderSunShadowMapImpl(
                depthProgram = depthProgram,
                riggedDepthProgram = null,
                uniformBuffers = GlesUniformBuffers(),
                uboReady = false,
                opaqueItems = listOf(doubleSidedCasterNearFocus(focus)),
                lighting = Lighting(lightDir = floatArrayOf(0f, 0f, 1f)),
                focusPos = focus,
                viewportWidth = 1920,
                viewportHeight = 1080,
                shadowDetail = 2,
                shadowResolutionScale = 1.0f,
                batterySaverEnabled = false,
                renderTerrain = false,
                deviceTier = DeviceTier.STANDARD,
            )

            assertEquals("Both near and far cascades must clear depth", 2, glOps.clearSnapshots.size)
            assertEquals("Cascade 0 must clear left tile", 0, glOps.clearSnapshots[0].viewportX)
            assertEquals("Cascade 1 must clear right tile", env.shadowSize, glOps.clearSnapshots[1].viewportX)
            for ((index, snap) in glOps.clearSnapshots.withIndex()) {
                assertEquals("Cascade $index must keep shadowFbo bound", shadowFbo, snap.boundFramebuffer)
                assertFalse("Cascade $index must keep color writes disabled", snap.colorMaskR || snap.colorMaskG || snap.colorMaskB || snap.colorMaskA)
                assertTrue("Cascade $index must keep polygon offset enabled", snap.polygonOffsetFill)
                assertTrue("Cascade $index must keep scissor test enabled", snap.scissorTest)
            }

            assertEquals("Double-sided caster must toggle culling in both cascades", 2, glOps.disableCullSnapshots.size)
            for ((index, snap) in glOps.disableCullSnapshots.withIndex()) {
                assertEquals("Caster draw in cascade $index must target shadowFbo", shadowFbo, snap.boundFramebuffer)
                assertFalse("Caster draw in cascade $index must keep color writes disabled", snap.colorMaskR)
                assertTrue("Caster draw in cascade $index must keep polygon offset enabled", snap.polygonOffsetFill)
            }

            assertEquals(
                "Shadow pass must bind shadowFbo once at start and framebuffer 0 once in finally",
                listOf(shadowFbo, 0),
                glOps.boundFramebufferHistory,
            )
            assertTrue("Near cascade cache should be valid after redraw", env.shadowCacheValid)
            assertTrue("Far cascade cache should be valid after redraw", env.shadowFarCacheValid)
            assertCleanExitGlState(glOps)
        } finally {
            cache.destroy()
            scope.cancel()
        }
    }

    @Test
    fun singleCascadeSunShadowPassRestoresExitGlState() {
        val shadowFbo = 81
        val glOps = RecordingShadowPassGlOps()
        val (scope, cache, env) = createEnvForShadowStateTest(
            deviceTier = DeviceTier.CONSTRAINED,
            shadowFbo = shadowFbo,
            glOps = glOps,
        )
        try {
            val focus = Vec3(128f, 128f, 25f)
            val depthProgram = GlesProgram(
                id = GlesShaderProgramId.SHADOW_DEPTH,
                handle = 1,
                glslVersionLabel = "300 es",
                maxBones = 0,
            )
            env.renderSunShadowMapImpl(
                depthProgram = depthProgram,
                riggedDepthProgram = null,
                uniformBuffers = GlesUniformBuffers(),
                uboReady = false,
                opaqueItems = listOf(doubleSidedCasterNearFocus(focus)),
                lighting = Lighting(lightDir = floatArrayOf(0f, 0f, 1f)),
                focusPos = focus,
                viewportWidth = 1920,
                viewportHeight = 1080,
                shadowDetail = 2,
                shadowResolutionScale = 1.0f,
                batterySaverEnabled = false,
                renderTerrain = false,
                deviceTier = DeviceTier.CONSTRAINED,
            )

            assertEquals(1, glOps.clearSnapshots.size)
            assertEquals(shadowFbo, glOps.clearSnapshots[0].boundFramebuffer)
            assertEquals(listOf(shadowFbo, 0), glOps.boundFramebufferHistory)
            assertCleanExitGlState(glOps)
        } finally {
            cache.destroy()
            scope.cancel()
        }
    }

    @Test
    fun sunShadowPassRestoresGlStateOnExceptionMidPass() {
        val shadowFbo = 85
        val glOps = RecordingShadowPassGlOps().apply {
            throwOnDisableCullCall = 1
        }
        val (scope, cache, env) = createEnvForShadowStateTest(
            deviceTier = DeviceTier.STANDARD,
            shadowFbo = shadowFbo,
            glOps = glOps,
        )
        try {
            val focus = Vec3(128f, 128f, 25f)
            val depthProgram = GlesProgram(
                id = GlesShaderProgramId.SHADOW_DEPTH,
                handle = 1,
                glslVersionLabel = "300 es",
                maxBones = 0,
            )
            try {
                env.renderSunShadowMapImpl(
                    depthProgram = depthProgram,
                    riggedDepthProgram = null,
                    uniformBuffers = GlesUniformBuffers(),
                    uboReady = false,
                    opaqueItems = listOf(doubleSidedCasterNearFocus(focus)),
                    lighting = Lighting(lightDir = floatArrayOf(0f, 0f, 1f)),
                    focusPos = focus,
                    viewportWidth = 1920,
                    viewportHeight = 1080,
                    shadowDetail = 2,
                    shadowResolutionScale = 1.0f,
                    batterySaverEnabled = false,
                    renderTerrain = false,
                    deviceTier = DeviceTier.STANDARD,
                )
                fail("Expected injected exception to propagate")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message?.contains("Injected failure") == true)
            }

            assertEquals(listOf(shadowFbo, 0), glOps.boundFramebufferHistory)
            assertCleanExitGlState(glOps)
        } finally {
            cache.destroy()
            scope.cancel()
        }
    }

    @Test
    fun projectorShadowPassKeepsFboAcrossBothSlotsAndRestoresOnNormalAndExceptionExit() {
        val projectorFbo = 91
        val slotSize = resolveGlesProjectorShadowSlotSize(
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 2,
            shadowResolutionScale = 1.0f,
            gpuOverloaded = false,
            batterySaverEnabled = false,
        )
        val depthProgram = GlesProgram(
            id = GlesShaderProgramId.SHADOW_DEPTH,
            handle = 2,
            glslVersionLabel = "300 es",
            maxBones = 0,
        )
        val primary = sampleSpotProjector(localId = 1L, originX = 128f)
        val secondary = sampleSpotProjector(localId = 2L, originX = 140f)

        fun createPass(glOps: GlesShadowPassGlOps): GlesProjectorShadowPass = GlesProjectorShadowPass(isEs3 = true, glOps = glOps).also { pass ->
            GlesProjectorShadowPass::class.java.getDeclaredField("fbo").apply {
                isAccessible = true
                setInt(pass, projectorFbo)
            }
            GlesProjectorShadowPass::class.java.getDeclaredField("depthTex").apply {
                isAccessible = true
                setInt(pass, projectorFbo + 1)
            }
            GlesProjectorShadowPass::class.java.getDeclaredField("allocatedSlotSize").apply {
                isAccessible = true
                setInt(pass, slotSize)
            }
        }

        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val fetcher = TextureFetcher(
            http = object : Http {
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
            },
            scope = scope,
            capability = { null },
        )
        val cache = GlesTextureCache(fetcher = fetcher, isEs3 = true, maxTextureSize = 4096)
        val env = GlesEnvironmentPasses(cache, isEs3 = true, deviceTier = DeviceTier.STANDARD)
        try {
            // Normal multi-slot render path.
            val normalGlOps = RecordingShadowPassGlOps()
            val normalPass = createPass(normalGlOps)
            normalPass.render(
                depthProgram = depthProgram,
                riggedDepthProgram = null,
                maskedDepthProgram = null,
                maskedRiggedDepthProgram = null,
                whiteTextureId = 0,
                elapsedSeconds = 0f,
                nowNanos = 0L,
                uniformBuffers = GlesUniformBuffers(),
                uboReady = false,
                opaqueItems = emptyList(),
                primaryProjector = primary,
                secondaryProjector = secondary,
                shadowDetail = 2,
                shadowResolutionScale = 1.0f,
                batterySaverEnabled = false,
                renderTerrain = false,
                isTerrainReady = false,
                terrainIdentity = env.terrainIdentity,
                terrainChunkUpdater = env.terrainChunkUpdater,
                shadowDepthClear = env.shadowDepthClear,
                sunShadowDrawState = GlesDrawShadowState(),
                shadowUvScratch = env.shadowUvScratch,
                shadowCastersScratch = ArrayList(),
                allowSpotShadows = true,
                sunCascadeReduction = 0,
                gpuOverloaded = false,
                deviceTier = DeviceTier.STANDARD,
                structuralVersion = 1L,
                hasDynamicSceneMotion = false,
            )

            assertEquals("Both projector slots must clear depth", 2, normalGlOps.clearSnapshots.size)
            assertEquals(0, normalGlOps.clearSnapshots[0].viewportX)
            assertEquals(slotSize, normalGlOps.clearSnapshots[1].viewportX)
            for ((slot, snap) in normalGlOps.clearSnapshots.withIndex()) {
                assertEquals("Slot $slot must keep projector FBO bound", projectorFbo, snap.boundFramebuffer)
                assertFalse("Slot $slot must keep color writes disabled", snap.colorMaskR || snap.colorMaskG || snap.colorMaskB || snap.colorMaskA)
                assertTrue("Slot $slot must keep polygon offset enabled", snap.polygonOffsetFill)
                assertTrue("Slot $slot must keep scissor test enabled", snap.scissorTest)
            }
            assertEquals(listOf(projectorFbo, 0), normalGlOps.boundFramebufferHistory)
            assertCleanExitGlState(normalGlOps)

            // Exception mid-pass during slot 1.
            val failingGlOps = RecordingShadowPassGlOps().apply {
                throwOnClearCall = 2
            }
            val failingPass = createPass(failingGlOps)
            try {
                failingPass.render(
                    depthProgram = depthProgram,
                    riggedDepthProgram = null,
                    maskedDepthProgram = null,
                    maskedRiggedDepthProgram = null,
                    whiteTextureId = 0,
                    elapsedSeconds = 0f,
                    nowNanos = 0L,
                    uniformBuffers = GlesUniformBuffers(),
                    uboReady = false,
                    opaqueItems = emptyList(),
                    primaryProjector = primary,
                    secondaryProjector = secondary,
                    shadowDetail = 2,
                    shadowResolutionScale = 1.0f,
                    batterySaverEnabled = false,
                    renderTerrain = false,
                    isTerrainReady = false,
                    terrainIdentity = env.terrainIdentity,
                    terrainChunkUpdater = env.terrainChunkUpdater,
                    shadowDepthClear = env.shadowDepthClear,
                    sunShadowDrawState = GlesDrawShadowState(),
                    shadowUvScratch = env.shadowUvScratch,
                    shadowCastersScratch = ArrayList(),
                    allowSpotShadows = true,
                    sunCascadeReduction = 0,
                    gpuOverloaded = false,
                    deviceTier = DeviceTier.STANDARD,
                    structuralVersion = 2L,
                    hasDynamicSceneMotion = false,
                )
                fail("Expected injected exception to propagate")
            } catch (expected: IllegalStateException) {
                assertTrue(expected.message?.contains("Injected failure") == true)
            }

            assertEquals(listOf(projectorFbo, 0), failingGlOps.boundFramebufferHistory)
            assertCleanExitGlState(failingGlOps)
        } finally {
            cache.destroy()
            scope.cancel()
        }
    }
}
