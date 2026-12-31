package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_FAR_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_NEAR
import app.linkpoint.viewer.world.gles.GLES_SUN_SHADOW_NEAR_HALF_EXTENT
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.buildGlesSunShadowLightView
import app.linkpoint.viewer.world.gles.isSphereInGlesSunShadowVolume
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
import org.junit.Rule
import org.junit.Test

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
}
