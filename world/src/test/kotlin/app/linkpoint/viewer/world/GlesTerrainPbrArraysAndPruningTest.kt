package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.viewer.world.gles.GlesAnisotropyPolicy
import app.linkpoint.viewer.world.gles.GlesCompressedSrgbCaps
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesShaderCatalog
import app.linkpoint.viewer.world.gles.GlesShaderLibrary
import app.linkpoint.viewer.world.gles.GlesShaderProgramId
import app.linkpoint.viewer.world.gles.GlesTerrainArrayGlOps
import app.linkpoint.viewer.world.gles.GlesTerrainChunkUpdater
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesTextureCompressionPolicy
import app.linkpoint.viewer.world.gles.GlesTextureGlOps
import app.linkpoint.viewer.world.gles.createCheckedImmutableArrayTexture
import app.linkpoint.viewer.world.gles.ensureDefaultTerrainArrays
import app.linkpoint.viewer.world.gles.resolveGlesSoftwareRendererCapabilities
import app.linkpoint.viewer.world.gles.shouldApplyTerrainArrayAnisotropyOnCreate
import app.linkpoint.viewer.world.shared.FilamentPreparationConfig
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureStreamer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral JVM unit tests for the OpenGL ES 3.0 4-layer GL_TEXTURE_2D_ARRAY terrain PBR
 * pipeline and zero-weight / unloaded-slot fetch pruning across ES 3.0 and ES 2.0.
 */
class GlesTerrainPbrArraysAndPruningTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    private val stubHttp = object : Http {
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

    private data class UploadedSlice(
        val handle: Int,
        val dim: Int,
        val layer: Int,
        val bytes: ByteArray,
        val level: Int = 0,
        val height: Int = dim,
    )

    private data class CreatedCompressedArray(
        val handle: Int,
        val dim: Int,
        val levels: Int,
        val internalFormat: Int,
        val anisotropy: Float,
    )

    private data class UploadedCompressedSlice(
        val handle: Int,
        val layer: Int,
        val level: Int,
        val width: Int,
        val height: Int,
        val internalFormat: Int,
        val sizeInBytes: Int,
        val bytes: ByteArray,
    )

    private class FakeTerrainArrayGlOps(
        var throwOnCompressedUpload: Boolean = false,
    ) : GlesTerrainArrayGlOps {
        private val nextId = AtomicInteger(500)
        val created = ArrayList<Triple<Int, Int, Boolean>>() // (handle, dimension, isSrgb)
        val createdLevels = ArrayList<Int>()
        val createdAnisotropy = ArrayList<Pair<Int, Float>>() // (handle, anisotropy)
        val createdCompressed = ArrayList<CreatedCompressedArray>()
        val anisotropyUpdates = ArrayList<Pair<Int, Float>>() // (handle, anisotropy)
        val deleted = ArrayList<Int>()
        val uploads = ArrayList<UploadedSlice>()
        val compressedUploads = ArrayList<UploadedCompressedSlice>()
        val mipmapped = ArrayList<Int>()

        override fun createArrayTexture(
            dim: Int,
            levels: Int,
            srgb: Boolean,
            anisotropy: Float,
        ): Int {
            val handle = nextId.getAndIncrement()
            created += Triple(handle, dim, srgb)
            createdLevels += levels
            createdAnisotropy += handle to anisotropy
            return handle
        }

        override fun createCompressedArrayTexture(
            dim: Int,
            levels: Int,
            internalFormat: Int,
            anisotropy: Float,
        ): Int {
            val handle = nextId.getAndIncrement()
            createdCompressed += CreatedCompressedArray(handle, dim, levels, internalFormat, anisotropy)
            return handle
        }

        override fun setArrayTextureAnisotropy(
            textureId: Int,
            anisotropy: Float,
        ) {
            anisotropyUpdates += textureId to anisotropy
        }

        override fun uploadSlice(
            textureId: Int,
            layer: Int,
            level: Int,
            width: Int,
            height: Int,
            buffer: ByteBuffer,
        ) {
            val dup = buffer.duplicate()
            val copy = ByteArray(dup.remaining())
            dup.get(copy)
            uploads += UploadedSlice(textureId, width, layer, copy, level = level, height = height)
        }

        override fun uploadCompressedSlice(
            textureId: Int,
            layer: Int,
            level: Int,
            width: Int,
            height: Int,
            internalFormat: Int,
            sizeInBytes: Int,
            buffer: ByteBuffer,
        ) {
            if (throwOnCompressedUpload) {
                throw IllegalStateException("Simulated GL error during glCompressedTexSubImage3D")
            }
            val dup = buffer.duplicate()
            val copy = ByteArray(dup.remaining())
            dup.get(copy)
            compressedUploads += UploadedCompressedSlice(
                handle = textureId,
                layer = layer,
                level = level,
                width = width,
                height = height,
                internalFormat = internalFormat,
                sizeInBytes = sizeInBytes,
                bytes = copy,
            )
        }

        override fun generateMipmaps(textureId: Int) {
            mipmapped += textureId
        }

        override fun deleteTexture(textureId: Int) {
            deleted += textureId
        }
    }

    private data class CacheHarness(
        val scope: CoroutineScope,
        val pool: SharedRenderResourcePool,
        val fetcher: TextureFetcher,
        val cache: GlesTextureCache,
    ) {
        fun close() {
            pool.shutdown()
            scope.cancel()
        }
    }

    private fun createCacheHarness(
        isEs3: Boolean,
        http: Http = stubHttp,
        capability: () -> String? = { null },
        maxTextureAnisotropy: Float = GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY,
        compressionProfile: TextureCompressionProfile = TextureCompressionProfile.UNCOMPRESSED,
        blockCompressor: TextureBlockCompressor? = null,
        compressedSrgbCaps: GlesCompressedSrgbCaps = GlesCompressedSrgbCaps.ALL_ASTC,
    ): CacheHarness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val fetcher = TextureFetcher(http, scope, capability)
        val nextGlId = AtomicInteger(100)
        val cache = GlesTextureCache(
            fetcher = fetcher,
            isEs3 = isEs3,
            sharedPool = pool,
            compressionProfile = compressionProfile,
            blockCompressor = blockCompressor,
            uploadOverride = { _, data ->
                GlesTexture(
                    glId = nextGlId.getAndIncrement(),
                    hasAlpha = data.hasAlpha,
                    width = data.width,
                    height = data.height,
                    isFullyTransparent = data.isFullyTransparent,
                    isPreviewMip = data.isPreviewMip,
                    targetMaxDimension = data.targetMaxDimension,
                )
            },
            deleteOverride = {},
            clockNs = { 1_000_000L },
            maxTextureAnisotropy = maxTextureAnisotropy,
            compressedSrgbCaps = compressedSrgbCaps,
        )
        return CacheHarness(scope, pool, fetcher, cache)
    }

    private fun solidRgba(
        size: Int,
        r: Int,
        g: Int,
        b: Int,
        a: Int = 255,
    ): TextureData {
        val bytes = ByteArray(size * size * 4)
        var i = 0
        while (i < bytes.size) {
            bytes[i] = r.toByte()
            bytes[i + 1] = g.toByte()
            bytes[i + 2] = b.toByte()
            bytes[i + 3] = a.toByte()
            i += 4
        }
        return TextureData(
            width = size,
            height = size,
            hasAlpha = a < 255,
            levels = listOf(bytes),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = size,
            pixelFormat = TexturePixelFormat.RGBA8,
        )
    }

    private fun terrainInfo(
        detailTextureIds: List<UUID> = List(4) { UUID(0L, 0L) },
        materialIds: List<UUID?> = List(4) { null },
    ): TerrainInfo = TerrainInfo(
        detailTextureIds = detailTextureIds,
        startHeights = floatArrayOf(10f, 10f, 10f, 10f),
        heightRanges = floatArrayOf(20f, 20f, 20f, 20f),
        materialIds = materialIds,
    )

    private fun samplerDeclarations(fragmentSource: String): List<String> = Regex("""uniform\s+(?:(?:lowp|mediump|highp)\s+)?sampler\w+\s+(\w+)\s*;""")
        .findAll(fragmentSource)
        .map { it.groupValues[1] }
        .toList()

    @Test
    fun es3TerrainShaderUsesFourTextureArraysPreBranchDerivativesAndAnalyticTbn() {
        val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true)
        val fs = pair.fragmentSource

        assertTrue(fs.contains("#version 300 es"))
        assertTrue(fs.contains("precision mediump sampler2DArray;"))

        val samplers = samplerDeclarations(fs)
        assertTrue(
            "ES 3.0 terrain must bind <= 11 sampler units (6 terrain/shadow + 2 projectors + 1 projector shadow + 2 IBL, within ES 3.0 min 16), got $samplers",
            samplers.size <= 11,
        )
        assertEquals(
            setOf(
                "uComposition",
                "uDetailArray",
                "uNormalArray",
                "uMrArray",
                "uEmissiveArray",
                "uShadowMap",
                "uProjMap0",
                "uProjMap1",
                "uProjShadowMap",
                "uIblEnvMap",
                "uBrdfLut",
            ),
            samplers.toSet(),
        )
        assertFalse(fs.contains("uDetail0"))
        assertFalse(fs.contains("uDetailFlipY"))

        // Pre-branch derivatives + textureGrad pruning inside main().
        val mainBody = fs.substringAfter("void main()")
        val dfdxIdx = mainBody.indexOf("dFdx(")
        val dfdyIdx = mainBody.indexOf("dFdy(")
        val firstBranchIdx = mainBody.indexOf("if (")
        assertTrue("ES 3.0 terrain must call dFdx", dfdxIdx > 0)
        assertTrue("ES 3.0 terrain must call dFdy", dfdyIdx > 0)
        assertTrue("ES 3.0 terrain must compute dFdx before first dynamic branch", dfdxIdx < firstBranchIdx)
        assertTrue("ES 3.0 terrain must compute dFdy before first dynamic branch", dfdyIdx < firstBranchIdx)
        assertTrue("ES 3.0 terrain must sample detail arrays via sampleTerrainArray", Regex("""sampleTerrainArray\(\s*uDetailArray\b""").containsMatchIn(fs))
        assertTrue("ES 3.0 terrain must sample normal arrays via sampleTerrainArray", Regex("""sampleTerrainArray\(\s*uNormalArray\b""").containsMatchIn(fs))
        assertTrue("ES 3.0 terrain must reconstruct normal Z from .rg", fs.contains("sampleTerrainArray(uNormalArray, nuv, layer, nddx, nddy).rg * 2.0 - 1.0"))
        assertTrue("ES 3.0 terrain must reconstruct normal Z via sqrt(max(1.0 - dot(xy, xy), 0.0))", fs.contains("sqrt(max(1.0 - dot(xy, xy), 0.0))"))
        assertFalse("ES 3.0 terrain must not decode normal .rgb directly", fs.contains("sampleTerrainArray(uNormalArray, nuv, layer, nddx, nddy).rgb"))
        assertTrue("ES 3.0 terrain must sample MR arrays via sampleTerrainArray", Regex("""sampleTerrainArray\(\s*uMrArray\b""").containsMatchIn(fs))
        assertTrue("ES 3.0 terrain must sample emissive arrays via sampleTerrainArray", Regex("""sampleTerrainArray\(\s*uEmissiveArray\b""").containsMatchIn(fs))
        assertTrue("ES 3.0 terrain sampleTerrainArray must delegate to textureGrad", fs.contains("textureGrad("))

        // Pruning thresholds matching materials/terrain.mat.
        assertTrue(fs.contains("const float layerWeightEps = 0.01;"))
        assertTrue(fs.contains("const float triWeightEps = 0.05;"))
        assertTrue(fs.contains("if (triW.x <= triW.y && triW.x <= triW.z)"))
        assertTrue(fs.contains("else if (triW.y <= triW.z)"))
        assertTrue(fs.contains("const float slopeThreshold = 0.90;"))
        assertTrue(fs.contains("uUseTriplanar > 0.5"))
        assertTrue(fs.contains("uniform vec2 uTriplanarFadeParams;"))
        assertTrue(fs.contains("if (triFadeEnd <= 0.0 || camDist >= triFadeEnd)"))
        assertTrue(fs.contains("triW = mix(vec3(0.0, 0.0, 1.0), triW, distFade);"))
        assertTrue(fs.contains("float computeHeightBlendWeight("))
        assertTrue(fs.contains("smoothstep(0.0, 0.15, linearF) * (1.0 - smoothstep(0.85, 1.0, linearF))"))
        assertTrue(fs.contains("if (sampleLower && sampleUpper && bothDetailsLoaded)"))
        assertTrue(fs.contains("f = computeHeightBlendWeight(f, lower, lowerMrAo.z, upper, upperMrAo.z, heightBlendStrength);"))

        // Analytic heightfield tangent frame from vNormal + Cook-Torrance PBR.
        assertTrue(fs.contains("mat3 worldTbn = mat3(hT, hB, worldGeoNormal);"))
        assertTrue(fs.contains("evalPbrLightF0("))
        assertTrue(fs.contains("srgbToLinear("))
        assertTrue(fs.contains("acesFilm("))
        assertTrue(fs.contains("linearToSrgb("))
    }

    @Test
    fun es3TerrainShaderFlipsVAndVerticalDerivativesForAllTopDownPbrArraySamplers() {
        val fs = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = true).fragmentSource

        // Shared helper flips V and negates the vertical components of ddx/ddy for top-down GL_TEXTURE_2D_ARRAY slices.
        val helperRegex = Regex(
            """vec4\s+sampleTerrainArray\(\s*sampler2DArray\s+texArray\s*,\s*vec2\s+uv\s*,\s*float\s+layer\s*,\s*vec2\s+ddx\s*,\s*vec2\s+ddy\s*\)\s*\{\s*return\s+textureGrad\(\s*texArray\s*,\s*vec3\(\s*uv\.x\s*,\s*1\.0\s*-\s*uv\.y\s*,\s*layer\s*\)\s*,\s*vec2\(\s*ddx\.x\s*,\s*-ddx\.y\s*\)\s*,\s*vec2\(\s*ddy\.x\s*,\s*-ddy\.y\s*\)\s*\)\s*;\s*\}""",
        )
        assertTrue(
            "ES 3.0 terrain shader must define sampleTerrainArray with V-flip (1.0 - uv.y) and negated ddx.y/ddy.y",
            helperRegex.containsMatchIn(fs),
        )

        // All four PBR terrain arrays must be routed exclusively through sampleTerrainArray.
        val expectedCallCounts = mapOf(
            "uDetailArray" to 4,
            "uEmissiveArray" to 4,
            "uNormalArray" to 1,
            "uMrArray" to 2,
        )
        for ((sampler, expectedCount) in expectedCallCounts) {
            val helperCalls = Regex("""sampleTerrainArray\(\s*$sampler\b""").findAll(fs).count()
            assertEquals(
                "Expected $expectedCount sampleTerrainArray calls for $sampler",
                expectedCount,
                helperCalls,
            )
            assertFalse(
                "Direct textureGrad call on $sampler must not remain outside sampleTerrainArray",
                Regex("""textureGrad\(\s*$sampler\b""").containsMatchIn(fs),
            )
        }

        // Only the single textureGrad call inside sampleTerrainArray should exist in the fragment shader.
        assertEquals(
            "ES 3.0 terrain shader must only call textureGrad inside sampleTerrainArray",
            1,
            Regex("""\btextureGrad\(""").findAll(fs).count(),
        )
    }

    @Test
    fun es2TerrainShaderPrunesUnusedAndZeroWeightDetailFetchesWithoutEs3Features() {
        val pair = GlesShaderCatalog.shaderPair(GlesShaderProgramId.TERRAIN, useEs3 = false)
        val fs = pair.fragmentSource

        assertFalse(fs.contains("#version 300 es"))
        assertFalse(fs.contains("sampler2DArray"))
        assertFalse(fs.contains("textureGrad("))
        assertFalse(fs.contains("dFdx("))
        assertFalse(fs.contains("dFdy("))

        val samplers = samplerDeclarations(fs)
        assertEquals(5, samplers.size)
        assertEquals(setOf("uComposition", "uDetail0", "uDetail1", "uDetail2", "uDetail3"), samplers.toSet())

        // Zero-weight and unloaded-slot pruning inside the height-band branch.
        assertTrue(fs.contains("const float layerWeightEps = 0.004;"))
        val baseBranchIdx = fs.indexOf("if (base < 1)")
        val firstDetailFetchIdx = fs.indexOf("texture2D(uDetail0")
        assertTrue("ES 2.0 detail0 fetch must be inside the base branch", firstDetailFetchIdx > baseBranchIdx)
        assertTrue(fs.contains("uDetailUse.x > 0.5"))
        assertTrue(fs.contains("uDetailUse.y > 0.5"))
        assertTrue(fs.contains("uDetailUse.z > 0.5"))
        assertTrue(fs.contains("uDetailUse.w > 0.5"))

        // Scalar PBR factors applied on ES 2.0 fallback.
        assertTrue(fs.contains("uBaseColorFactor0"))
        assertTrue(fs.contains("uBaseColorFactor3"))
        assertTrue(fs.contains("uEmissiveFactor0"))
        assertTrue(fs.contains("uEmissiveFactor3"))
    }

    @Test
    fun es3ReconcilesFullGltfMaterialPacksSeparateOcclusionAndReleasesSecondaryArraysOnLegacyRegion() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )
            val matId = UUID.randomUUID()
            val baseId = UUID.randomUUID()
            val normId = UUID.randomUUID()
            val mrId = UUID.randomUUID()
            val occId = UUID.randomUUID()
            val emId = UUID.randomUUID()

            harness.pool.putTexture(baseId, solidRgba(8, 200, 100, 50))
            harness.pool.putTexture(normId, solidRgba(8, 128, 128, 255))
            harness.pool.putTexture(mrId, solidRgba(8, 255, 180, 64, 255))
            harness.pool.putTexture(occId, solidRgba(8, 96, 96, 96, 255))
            harness.pool.putTexture(emId, solidRgba(8, 220, 40, 10))

            val pbrMaterial = GltfMaterial(
                baseColor = floatArrayOf(0.8f, 0.7f, 0.6f, 1f),
                metallicFactor = 0.25f,
                roughnessFactor = 0.65f,
                normalScale = 1.2f,
                occlusionStrength = 0.85f,
                emissive = floatArrayOf(0.5f, 0.2f, 0.1f),
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseId,
                    TextureSlot.NORMAL to normId,
                    TextureSlot.METALLIC_ROUGHNESS to mrId,
                    TextureSlot.OCCLUSION to occId,
                    TextureSlot.EMISSIVE to emId,
                ),
            )
            val pbrRegion = terrainInfo(
                materialIds = listOf(matId, null, null, null),
            )

            env.updateTerrain(
                h = Heightmap(),
                info = pbrRegion,
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000L,
                requestMaterial = {},
                peekMaterial = { id -> if (id == matId) pbrMaterial else null },
                pbrEnabled = true,
            )

            // Four 4-slice arrays created: baseColor (sRGB), normal (linear), MR+AO (linear), emissive (sRGB).
            assertEquals(4, glOps.created.size)
            assertEquals(true, glOps.created[0].third)
            assertEquals(false, glOps.created[1].third)
            assertEquals(false, glOps.created[2].third)
            assertEquals(true, glOps.created[3].third)
            // Detail, MR, and emissive use GPU glGenerateMipmap; normal uploads explicit renormalized mips and skips it.
            assertEquals(3, glOps.mipmapped.distinct().size)
            assertFalse(glOps.created[1].first in glOps.mipmapped)

            // Verify separate occlusion red channel (96) was packed into the MR array alpha channel.
            val mrHandle = glOps.created[2].first
            val mrUpload = glOps.uploads.last { it.handle == mrHandle && it.layer == 0 }
            assertEquals(96, mrUpload.bytes[3].toInt() and 0xFF)
            assertEquals(180, mrUpload.bytes[1].toInt() and 0xFF)
            assertEquals(64, mrUpload.bytes[2].toInt() and 0xFF)

            // Switch to a legacy diffuse-only region: secondary arrays (normal, MR, emissive) must be released.
            val legacyTexId = UUID.randomUUID()
            harness.pool.putTexture(legacyTexId, solidRgba(8, 120, 150, 80))
            val legacyRegion = terrainInfo(
                detailTextureIds = listOf(legacyTexId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)),
            )
            env.updateTerrain(
                h = Heightmap(),
                info = legacyRegion,
                gridX = 1001,
                gridY = 1000,
                nowNanos = 2_000_000L,
                requestMaterial = {},
                peekMaterial = { null },
                pbrEnabled = true,
            )

            val secondaryHandles = setOf(glOps.created[1].first, glOps.created[2].first, glOps.created[3].first)
            assertTrue(
                "Legacy region must release unused normal/MR/emissive arrays",
                glOps.deleted.toSet().containsAll(secondaryHandles),
            )
            assertFalse(
                "Legacy region must keep baseColor array handle",
                glOps.deleted.contains(glOps.created[0].first),
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3LifecycleHandlesTrimContextLossRegionResetDeviceTierResizeAndDestroy() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )
            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, solidRgba(8, 90, 140, 70))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))

            // Initial upload creates baseColor array at STANDARD tier dimension.
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertEquals(1, glOps.created.size)
            assertEquals(resolveTerrainPbrArrayDimension(DeviceTier.STANDARD, 1024), glOps.created[0].second)
            val firstHandle = glOps.created[0].first

            // NORMAL trim keeps array handle alive (only clears slice cache & staging pool).
            env.trimTerrainMemory(MemoryTrimTier.NORMAL)
            assertTrue(glOps.deleted.isEmpty())

            // AGGRESSIVE trim deletes array handle; next updateTerrain cleanly recreates & re-uploads.
            env.trimTerrainMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(listOf(firstHandle), glOps.deleted)
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L)
            assertEquals(2, glOps.created.size)
            val secondHandle = glOps.created[1].first

            // EGL context loss must NOT invoke glDeleteTextures, and next updateTerrain recreates cleanly.
            val deletesBeforeLoss = glOps.deleted.size
            env.handleContextLost()
            assertEquals(deletesBeforeLoss, glOps.deleted.size)
            env.updateTerrain(Heightmap(), region, 1000, 1000, 3_000_000L)
            assertEquals(3, glOps.created.size)
            val thirdHandle = glOps.created[2].first

            // Region change teardown destroys current array handle.
            env.resetTerrainForRegionChange()
            assertTrue(glOps.deleted.contains(thirdHandle))
            env.updateTerrain(Heightmap(), region, 1001, 1000, 4_000_000L)
            assertEquals(4, glOps.created.size)
            val fourthHandle = glOps.created[3].first

            // Downgrading to CONSTRAINED releases the ES 3.0 PBR array and switches to the lightweight ES 2.0 path.
            env.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertFalse(env.useTerrainPbrArrays)
            assertTrue(glOps.deleted.contains(fourthHandle))
            val createdBeforeConstrainedUpdate = glOps.created.size
            env.updateTerrain(Heightmap(), region, 1001, 1000, 5_000_000L)
            assertEquals("CONSTRAINED must not allocate ES 3.0 PBR arrays", createdBeforeConstrainedUpdate, glOps.created.size)

            // Upgrading back to STANDARD re-enables ES 3.0 PBR arrays, creates 4 1x1 fallback arrays, and allocates a fresh array.
            env.updateDeviceTier(DeviceTier.STANDARD)
            assertTrue(env.useTerrainPbrArrays)
            assertEquals(createdBeforeConstrainedUpdate + 4, glOps.created.size)
            env.updateTerrain(Heightmap(), region, 1001, 1000, 6_000_000L)
            assertEquals(createdBeforeConstrainedUpdate + 5, glOps.created.size)
            assertEquals(resolveTerrainPbrArrayDimension(DeviceTier.STANDARD, 1024), glOps.created.last().second)
            val fifthHandle = glOps.created.last().first

            // Destroy releases active array handle.
            env.destroy()
            assertTrue(glOps.deleted.contains(fifthHandle))
            assertFalse(glOps.deleted.contains(secondHandle))
        } finally {
            harness.close()
        }
    }

    @Test
    fun es2FallbackNeverCreatesTextureArraysAndRetainsMaterialBaseColorAndFactors() {
        val harness = createCacheHarness(isEs3 = false)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = false,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = glOps,
            )
            val matId = UUID.randomUUID()
            val baseId = UUID.randomUUID()
            harness.pool.putTexture(baseId, solidRgba(8, 160, 120, 80))
            val material = GltfMaterial(
                baseColor = floatArrayOf(0.5f, 0.6f, 0.7f, 1f),
                emissive = floatArrayOf(0.2f, 0.3f, 0.4f),
                textures = mapOf(TextureSlot.BASE_COLOR to baseId),
            )
            val region = terrainInfo(
                materialIds = listOf(matId, null, null, null),
            )

            env.updateTerrain(
                h = Heightmap(),
                info = region,
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000L,
                requestMaterial = {},
                peekMaterial = { id -> if (id == matId) material else null },
                pbrEnabled = true,
            )

            assertTrue("ES 2.0 must never create GL_TEXTURE_2D_ARRAY handles", glOps.created.isEmpty())
            val active = HashSet<UUID>()
            env.collectActiveTextures(active)
            assertTrue("ES 2.0 active texture collector must protect resolved material baseColor UUID", active.contains(baseId))
        } finally {
            harness.close()
        }
    }

    @Test
    fun softwareOpenGlEsCapabilitiesGateHeavyPassesWhilePreservingHardwareGpus() {
        val hw = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = false,
            maxTextureSize = 4096,
        )
        assertTrue(hw.allowGpuMipmapGeneration)
        assertTrue(hw.allowShadowMaps)
        assertTrue(hw.allowOffscreenPostProcessing)
        assertTrue(hw.allowShaderWarmup)
        assertTrue(hw.allowTerrainPbrArrays)
        assertTrue(hw.allowEs3ShaderPipeline)
        assertTrue(hw.allowEagerCoreShaderCompile)
        assertEquals(4096, hw.maxTerrainArrayDimension)
        assertEquals(GlesShaderLibrary.DEFAULT_FRAME_COMPILE_BUDGET, hw.maxShaderCompilesPerFrame)
        assertEquals(Int.MAX_VALUE, hw.maxTerrainChunksPerFrame)

        val sw = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = true,
            maxTextureSize = 4096,
        )
        assertFalse(sw.allowGpuMipmapGeneration)
        assertFalse(sw.allowShadowMaps)
        assertFalse(sw.allowOffscreenPostProcessing)
        assertFalse(sw.allowShaderWarmup)
        assertFalse(sw.allowTerrainPbrArrays)
        assertFalse(sw.allowEs3ShaderPipeline)
        assertFalse(sw.allowEagerCoreShaderCompile)
        assertEquals(TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED, sw.maxTerrainArrayDimension)
        assertEquals(1, sw.maxShaderCompilesPerFrame)
        assertEquals(GlesTerrainChunkUpdater.CONSTRAINED_MAX_CHUNKS_PER_FRAME, sw.maxTerrainChunksPerFrame)

        val swSmall = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = true,
            maxTextureSize = 128,
        )
        assertEquals(128, swSmall.maxTerrainArrayDimension)
    }

    @Test
    fun softwareOpenGlEsLazyShaderBudgetCompilesAtMostOneCoreShaderPerFrame() {
        val compiled = ArrayList<GlesShaderProgramId>()
        val lib = app.linkpoint.viewer.world.gles.GlesShaderLibrary(
            preferEs3 = false,
            deviceTier = DeviceTier.STANDARD,
            shadowDetail = 0,
            compilerDelegate = { id ->
                compiled += id
                app.linkpoint.viewer.world.gles.GlesProgram(
                    id = id,
                    handle = compiled.size,
                    glslVersionLabel = "gles20",
                    maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
                ) to app.linkpoint.core.diagnostics.MaterialCompileRecord(
                    name = id.programName,
                    source = "gles20",
                    sizeBytes = 128,
                    compileMs = 1L,
                    error = null,
                )
            },
        )
        val caps = resolveGlesSoftwareRendererCapabilities(
            isSoftwareRenderer = true,
            maxTextureSize = 4096,
        )
        assertFalse(caps.allowEagerCoreShaderCompile)
        assertTrue("No shaders should compile before first frame when eager compileCore is disabled", compiled.isEmpty())

        // Frame 1: requesting all 4 core shaders compiles only 1 within the software budget.
        lib.beginFrame(caps.maxShaderCompilesPerFrame)
        assertTrue(lib[GlesShaderProgramId.SKY] != null)
        assertEquals(null, lib[GlesShaderProgramId.TERRAIN])
        assertEquals(null, lib[GlesShaderProgramId.PRIM_LIT])
        assertEquals(null, lib[GlesShaderProgramId.PRIM_UNLIT])
        assertEquals(listOf(GlesShaderProgramId.SKY), compiled)

        // Frame 2: next core shader compiles without stalling on the remaining two.
        lib.beginFrame(caps.maxShaderCompilesPerFrame)
        assertTrue(lib[GlesShaderProgramId.SKY] != null)
        assertTrue(lib[GlesShaderProgramId.TERRAIN] != null)
        assertEquals(null, lib[GlesShaderProgramId.PRIM_LIT])
        assertEquals(listOf(GlesShaderProgramId.SKY, GlesShaderProgramId.TERRAIN), compiled)
    }

    @Test
    fun softwareOpenGlEsDisablesTerrainArrayMipmapsAndCapsArrayDimension() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                allowGpuMipmapGeneration = false,
                maxTerrainArrayDimension = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
            )
            assertEquals(TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED, env.terrainPbrArrayDimension)

            val detail0 = UUID.randomUUID()
            harness.pool.putTexture(detail0, solidRgba(64, 180, 140, 100))
            val region = terrainInfo(detailTextureIds = listOf(detail0, UUID(0, 0), UUID(0, 0), UUID(0, 0)))

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)

            assertEquals(1, glOps.created.size)
            assertEquals(TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED, glOps.created[0].second)
            assertEquals(
                "Software OpenGL ES must allocate single-level (levels = 1) terrain arrays",
                listOf(1),
                glOps.createdLevels,
            )
            assertTrue(
                "Software OpenGL ES must never invoke glGenerateMipmap(GL_TEXTURE_2D_ARRAY)",
                glOps.mipmapped.isEmpty(),
            )

            // Upgrading DeviceTier must still respect the software-GL dimension ceiling.
            env.updateDeviceTier(DeviceTier.HIGH_END)
            assertEquals(TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED, env.terrainPbrArrayDimension)
        } finally {
            harness.close()
        }
    }

    @Test
    fun softwareOpenGlEsDisables2dTextureGpuMipmapGeneration() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val fetcher = TextureFetcher(stubHttp, scope, { null })
        val nextGlId = AtomicInteger(300)
        var generateMipmapCalls = 0
        var lastMinFilter = -1
        val recordingGlOps = object : GlesTextureGlOps {
            override fun glGenTexture(): Int = nextGlId.getAndIncrement()
            override fun glDeleteTexture(glId: Int) = Unit
            override fun glActiveTexture(texture: Int) = Unit
            override fun glBindTexture(target: Int, texture: Int) = Unit
            override fun glPixelStorei(pname: Int, param: Int) = Unit
            override fun glTexParameteri(target: Int, pname: Int, param: Int) {
                if (pname == 0x2801) { // GL_TEXTURE_MIN_FILTER
                    lastMinFilter = param
                }
            }
            override fun glTexParameterf(target: Int, pname: Int, param: Float) = Unit
            override fun glTexImage2D(
                target: Int,
                level: Int,
                internalFormat: Int,
                width: Int,
                height: Int,
                border: Int,
                format: Int,
                type: Int,
                pixels: ByteBuffer,
            ) = Unit
            override fun glCompressedTexImage2D(
                target: Int,
                level: Int,
                internalFormat: Int,
                width: Int,
                height: Int,
                border: Int,
                imageSize: Int,
                data: ByteBuffer,
            ) = Unit
            override fun glGenerateMipmap(target: Int) {
                generateMipmapCalls++
            }
            override fun glGetError(): Int = 0
        }
        try {
            val cache = GlesTextureCache(
                fetcher = fetcher,
                isEs3 = true,
                sharedPool = pool,
                maxTextureSize = 1024,
                blockCompressor = null,
                glOps = recordingGlOps,
                allowGpuMipmapGeneration = false,
            )
            val texId = UUID.randomUUID()
            pool.putTexture(texId, solidRgba(64, 200, 150, 100))
            val uploaded = cache.get(texId)
            assertTrue("Expected texture upload to succeed", uploaded != null && uploaded.glId != 0)
            assertEquals("Software OpenGL ES must not call glGenerateMipmap(GL_TEXTURE_2D)", 0, generateMipmapCalls)
            assertEquals("Expected GL_LINEAR min filter when GPU mipmaps are disabled", 0x2601, lastMinFilter)
        } finally {
            pool.shutdown()
            scope.cancel()
        }
    }

    @Test
    fun softwareOpenGlEsSelectsLightweightTerrainShaderWhileKeepingEs3ForOtherPrograms() {
        val swLib = GlesShaderLibrary(
            preferEs3 = true,
            allowTerrainPbrArrays = false,
        )
        assertFalse(
            "Software OpenGL ES must use lightweight 4-sampler2D terrain shader to avoid SwiftShader LLVM JIT wedge",
            swLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN),
        )
        assertTrue(swLib.shouldUseEs3Program(GlesShaderProgramId.SKY))
        assertTrue(swLib.shouldUseEs3Program(GlesShaderProgramId.PRIM_LIT))
        assertTrue(swLib.shouldUseEs3Program(GlesShaderProgramId.PRIM_UNLIT))
        assertTrue(swLib.shouldUseEs3Program(GlesShaderProgramId.RIGGED_MESH))

        val hwLib = GlesShaderLibrary(
            preferEs3 = true,
            allowTerrainPbrArrays = true,
        )
        assertTrue(hwLib.shouldUseEs3Program(GlesShaderProgramId.TERRAIN))
    }

    @Test
    fun softwareOpenGlEsUsesLightweight4Sampler2dTerrainPathInsteadOfTexture2dArrays() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                allowGpuMipmapGeneration = false,
                maxTerrainArrayDimension = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
                allowTerrainPbrArrays = false,
            )
            assertFalse("Software OpenGL ES must disable terrain PBR 2D arrays", env.useTerrainPbrArrays)

            val detail0 = UUID.randomUUID()
            harness.pool.putTexture(detail0, solidRgba(64, 180, 140, 100))
            val region = terrainInfo(detailTextureIds = listOf(detail0, UUID(0, 0), UUID(0, 0), UUID(0, 0)))

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)

            assertTrue(
                "Software OpenGL ES terrain fallback must never allocate GL_TEXTURE_2D_ARRAY handles",
                glOps.created.isEmpty(),
            )
            assertTrue(
                "Software OpenGL ES terrain fallback must never call glGenerateMipmap(GL_TEXTURE_2D_ARRAY)",
                glOps.mipmapped.isEmpty(),
            )
            val active = HashSet<UUID>()
            env.collectActiveTextures(active)
            assertTrue("Lightweight 4-sampler2D fallback must still track active detail UUID", active.contains(detail0))
        } finally {
            harness.close()
        }
    }

    @Test
    fun resetTerrainPbrCachesDeletesEs3ArraysClearsSlicesAndReuploadsFreshData() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )

            // Safe no-op before any array texture is allocated.
            env.resetTerrainPbrCaches()
            assertTrue("resetTerrainPbrCaches before allocation must not delete GL textures", glOps.deleted.isEmpty())

            val matId = UUID.randomUUID()
            val baseId = UUID.randomUUID()
            val normalId = UUID.randomUUID()
            harness.pool.putTexture(baseId, solidRgba(8, 40, 80, 120))
            harness.pool.putTexture(normalId, solidRgba(8, 128, 128, 255))
            val material = GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseId,
                    TextureSlot.NORMAL to normalId,
                ),
            )
            val region = terrainInfo(materialIds = listOf(matId, null, null, null))

            env.updateTerrain(
                h = Heightmap(),
                info = region,
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000L,
                peekMaterial = { if (it == matId) material else null },
                requestMaterial = {},
            )
            assertEquals("Expected baseColor and normal array textures to be created", 2, glOps.created.size)
            val firstHandles = glOps.created.map { it.first }.toSet()
            assertTrue("Expected terrain PBR state to mark detail slot 0 applied", env.terrainPbrState.detailApplied[0])
            assertTrue("Expected terrain PBR state to mark normal slot 0 applied", env.terrainPbrState.normalApplied[0])

            // Reset PBR caches as triggered by GPU texture flush.
            env.resetTerrainPbrCaches()
            assertTrue(
                "resetTerrainPbrCaches must delete all allocated ES 3.0 array handles",
                glOps.deleted.toSet().containsAll(firstHandles),
            )
            assertFalse("resetTerrainPbrCaches must clear detailApplied", env.terrainPbrState.detailApplied[0])
            assertFalse("resetTerrainPbrCaches must clear normalApplied", env.terrainPbrState.normalApplied[0])
            assertEquals("resetTerrainPbrCaches must clear cached slices", 0, env.terrainSliceCache.readyCount)
            assertEquals(
                "resetTerrainPbrCaches must trim staging pool",
                0L,
                env.terrainPbrUploader.stagingPool.pooledBytes,
            )

            // Replace underlying texture bytes in the shared pool and verify fresh data is re-uploaded.
            val uploadsBeforeFlushReupload = glOps.uploads.size
            harness.pool.putTexture(baseId, solidRgba(8, 210, 150, 30))
            env.updateTerrain(
                h = Heightmap(),
                info = region,
                gridX = 1000,
                gridY = 1000,
                nowNanos = 2_000_000L,
                peekMaterial = { if (it == matId) material else null },
                requestMaterial = {},
            )
            assertEquals("Next updateTerrain must allocate fresh array handles", 4, glOps.created.size)
            val reuploadedBaseHandle = glOps.created[2].first
            val freshBaseUpload = glOps.uploads.drop(uploadsBeforeFlushReupload)
                .lastOrNull { it.handle == reuploadedBaseHandle && it.layer == 0 }
            assertTrue("Expected fresh baseColor slice upload after resetTerrainPbrCaches", freshBaseUpload != null)
            assertEquals(210.toByte(), freshBaseUpload!!.bytes[0])
            assertEquals(150.toByte(), freshBaseUpload.bytes[1])
            assertEquals(30.toByte(), freshBaseUpload.bytes[2])

            // Calling resetTerrainPbrCaches after EGL context loss must not issue invalid GL deletes.
            val deletesBeforeContextLoss = glOps.deleted.size
            env.handleContextLost()
            env.resetTerrainPbrCaches()
            assertEquals(
                "resetTerrainPbrCaches after handleContextLost must not delete GL textures",
                deletesBeforeContextLoss,
                glOps.deleted.size,
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun resetTerrainPbrCachesIsNoOpOnEs2AndSoftwareGles() {
        val es2Harness = createCacheHarness(isEs3 = false)
        val es2GlOps = FakeTerrainArrayGlOps()
        val swHarness = createCacheHarness(isEs3 = true)
        val swGlOps = FakeTerrainArrayGlOps()
        try {
            val es2Env = GlesEnvironmentPasses(
                textures = es2Harness.cache,
                isEs3 = false,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = es2GlOps,
            )
            val swEnv = GlesEnvironmentPasses(
                textures = swHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = swGlOps,
                allowTerrainPbrArrays = false,
            )
            es2Env.resetTerrainPbrCaches()
            swEnv.resetTerrainPbrCaches()
            assertTrue("ES 2.0 resetTerrainPbrCaches must not delete GL textures", es2GlOps.deleted.isEmpty())
            assertTrue("Software GLES resetTerrainPbrCaches must not delete GL textures", swGlOps.deleted.isEmpty())
        } finally {
            es2Harness.close()
            swHarness.close()
        }
    }

    @Test
    fun fallbackEs2AndSoftwareGlesTerrainDetailFetchesPassConstrained256PxCap() {
        val pendingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = CompletableDeferred<HttpResponse>().await()

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val es2Harness = createCacheHarness(
            isEs3 = false,
            http = pendingHttp,
            capability = { "https://example.test/cap" },
        )
        val swHarness = createCacheHarness(
            isEs3 = true,
            http = pendingHttp,
            capability = { "https://example.test/cap" },
        )
        try {
            assertTrue(
                "Test requires fetcher.maxDimension > 256 to verify explicit targetMaxDimension cap",
                es2Harness.fetcher.maxDimension > RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
            )
            val es2Env = GlesEnvironmentPasses(
                textures = es2Harness.cache,
                isEs3 = false,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = FakeTerrainArrayGlOps(),
            )
            assertFalse(es2Env.useTerrainPbrArrays)
            assertEquals(
                RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
                es2Env.terrainPbrArrayDimension,
            )
            val es2Detail0 = UUID.randomUUID()
            es2Env.updateTerrain(
                h = Heightmap(),
                info = terrainInfo(detailTextureIds = listOf(es2Detail0, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L))),
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000L,
            )
            assertEquals(
                "ES 2.0 fallback terrain detail fetch must pass 256 px cap on CONSTRAINED",
                RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
                es2Harness.fetcher.requestedTargetDimension(es2Detail0),
            )

            val swEnv = GlesEnvironmentPasses(
                textures = swHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = FakeTerrainArrayGlOps(),
                allowTerrainPbrArrays = false,
            )
            assertFalse(swEnv.useTerrainPbrArrays)
            assertEquals(
                RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
                swEnv.terrainPbrArrayDimension,
            )
            val swDetail0 = UUID.randomUUID()
            swEnv.updateTerrain(
                h = Heightmap(),
                info = terrainInfo(detailTextureIds = listOf(swDetail0, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L))),
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000L,
            )
            assertEquals(
                "Software GLES fallback terrain detail fetch must pass 256 px cap on CONSTRAINED",
                RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
                swHarness.fetcher.requestedTargetDimension(swDetail0),
            )
        } finally {
            es2Harness.close()
            swHarness.close()
        }
    }

    @Test
    fun updateDeviceTierDowngradeFreesTerrainStagingBuffersEvictsOversizedEs2DetailAndResetsSlots() {
        val pendingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = CompletableDeferred<HttpResponse>().await()

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val harness = createCacheHarness(
            isEs3 = false,
            http = pendingHttp,
            capability = { "https://example.test/cap" },
        )
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = false,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = FakeTerrainArrayGlOps(),
            )
            assertEquals(
                RenderTierPolicy.STANDARD_TERRAIN_PBR_ARRAY_DIMENSION,
                env.terrainPbrArrayDimension,
            )

            val oversizedId = UUID.randomUUID()
            val withinCapId = UUID.randomUUID()
            harness.pool.putTexture(oversizedId, solidRgba(512, 200, 120, 80))
            harness.pool.putTexture(withinCapId, solidRgba(128, 80, 160, 120))
            val region = terrainInfo(
                detailTextureIds = listOf(oversizedId, withinCapId, UUID(0L, 0L), UUID(0L, 0L)),
            )

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertNotNull(harness.cache.peekResident(oversizedId))
            assertNotNull(harness.cache.peekResident(withinCapId))
            val activeBefore = HashSet<UUID>()
            env.collectActiveTextures(activeBefore)
            assertEquals(setOf(oversizedId, withinCapId), activeBefore)

            // Remove oversized entry from shared pool so post-eviction updateTerrain re-fetches via fetcher.
            val _ = harness.pool.removeTexture(oversizedId)

            // Seed terrainCompUploadBuffer and terrainUploadPool before tier downgrade.
            env.seedTerrainStagingBuffersForTest(compUploadBytes = 2048, uploadPoolSlabBytes = 8 * 1024)
            assertTrue(
                "Expected seeded terrain staging buffers to report > 0 pooled bytes",
                env.terrainStagingPoolPooledBytes >= 10_240L,
            )

            // Downgrade tier to CONSTRAINED (512 -> 256).
            env.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertEquals(
                RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
                env.terrainPbrArrayDimension,
            )
            assertEquals(
                "Tier downgrade must free terrainCompUploadBuffer and terrainUploadPool",
                0L,
                env.terrainStagingPoolPooledBytes,
            )
            assertNull(
                "Oversized 512 px ES 2.0 detail texture must be evicted on downgrade to 256 px",
                harness.cache.peekResident(oversizedId),
            )
            assertNotNull(
                "Within-cap 128 px ES 2.0 detail texture must remain resident on downgrade to 256 px",
                harness.cache.peekResident(withinCapId),
            )
            val activeAfterDowngrade = HashSet<UUID>()
            env.collectActiveTextures(activeAfterDowngrade)
            assertTrue(
                "ES 2.0 detail slots must be reset on downgrade so next frame rebinds at new cap",
                activeAfterDowngrade.isEmpty(),
            )

            // Next updateTerrain re-fetches oversized texture at 256 px and rebinds within-cap texture.
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L)
            assertEquals(
                RenderTierPolicy.CONSTRAINED_TERRAIN_PBR_ARRAY_DIMENSION,
                harness.fetcher.requestedTargetDimension(oversizedId),
            )
            val activeAfterRebind = HashSet<UUID>()
            env.collectActiveTextures(activeAfterRebind)
            assertEquals(setOf(withinCapId), activeAfterRebind)
        } finally {
            harness.close()
        }
    }

    @Test
    fun updateDeviceTierOnEs3FreesTerrainStagingBuffersEvenWhenDimensionUnchanged() {
        val harness = createCacheHarness(isEs3 = true)
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.HIGH_END,
                terrainArrayGlOps = FakeTerrainArrayGlOps(),
            )
            env.seedTerrainStagingBuffersForTest(compUploadBytes = 2048, uploadPoolSlabBytes = 8 * 1024)
            assertTrue(env.terrainStagingPoolPooledBytes >= 10_240L)

            env.updateDeviceTier(DeviceTier.STANDARD)
            assertEquals(0L, env.terrainStagingPoolPooledBytes)
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3TerrainSliceReusesStrippedLosslessPreparedRgba8WithTopDownOrientationWithoutSliceCacheFetch() {
        val httpGets = AtomicInteger(0)
        val countingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = httpGets.incrementAndGet()
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val harness = createCacheHarness(
            isEs3 = true,
            http = countingHttp,
            capability = { "http://127.0.0.1:9999/asset" },
        )
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                maxTerrainArrayDimension = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
            )
            val dim = env.terrainPbrArrayDimension

            // Bottom-up 8x8 RGBA8: y=0..3 (bottom half in image) is blue, y=4..7 (top half in image) is red.
            val w = 8
            val h = 8
            val bottomUpBytes = ByteArray(w * h * 4)
            for (y in 0 until h) {
                val isTopHalfInImage = y >= h / 2
                for (x in 0 until w) {
                    val i = (y * w + x) * 4
                    bottomUpBytes[i] = (if (isTopHalfInImage) 220 else 10).toByte()
                    bottomUpBytes[i + 1] = (if (isTopHalfInImage) 20 else 40).toByte()
                    bottomUpBytes[i + 2] = (if (isTopHalfInImage) 30 else 230).toByte()
                    bottomUpBytes[i + 3] = 255.toByte()
                }
            }
            val raw = TextureData(
                width = w,
                height = h,
                hasAlpha = false,
                levels = listOf(bottomUpBytes),
                isFullyTransparent = false,
                isPreviewMip = false,
                targetMaxDimension = w,
                pixelFormat = TexturePixelFormat.RGBA8,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = false,
            )
            // Off-thread preparation flips rows to top-down (y=0..3 red, y=4..7 blue) and strips raw levels.
            val prepared = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = false,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = false,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertFalse(prepared.isCompactedRgb565)
            val stripped = SharedTextureStreamer.stripRawLevels(raw)
            assertTrue(stripped.levels.isEmpty())

            val detail0 = UUID.randomUUID()
            val _ = harness.pool.putTexture(detail0, stripped, prepared)
            val region = terrainInfo(detailTextureIds = listOf(detail0, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)

            assertEquals(1, glOps.created.size)
            val baseHandle = glOps.created[0].first
            val detail0Upload = glOps.uploads.last { it.handle == baseHandle && it.layer == 0 }
            val uploadedBytes = detail0Upload.bytes
            assertEquals(dim * dim * 4, uploadedBytes.size)
            // Top row (y=0) must remain red (flipVertical = false), bottom row (y=dim-1) must remain blue.
            assertEquals("Top row R must remain red (flipVertical = false)", 220, uploadedBytes[0].toInt() and 0xFF)
            assertEquals("Top row B must remain red (flipVertical = false)", 30, uploadedBytes[2].toInt() and 0xFF)
            val bottomRowOffset = (dim - 1) * dim * 4
            assertEquals("Bottom row R must remain blue (flipVertical = false)", 10, uploadedBytes[bottomRowOffset].toInt() and 0xFF)
            assertEquals("Bottom row B must remain blue (flipVertical = false)", 230, uploadedBytes[bottomRowOffset + 2].toInt() and 0xFF)
            assertEquals("Must not fall back to terrainSliceCache/HTTP when prepared RGBA8 is pooled", 0, httpGets.get())
            assertNull("Must not enqueue duplicate fetch via terrainSliceCache.requestOrGet", harness.fetcher.requestedTargetDimension(detail0))
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3TerrainSliceRejectsStrippedLossyRgb565PreparedBuffer() {
        val fallbackFetchRequested = CompletableDeferred<Unit>()
        val countingHttp = object : Http {
            override suspend fun get(
                url: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse {
                val _ = fallbackFetchRequested.complete(Unit)
                return HttpResponse(404, ByteArray(0))
            }

            override suspend fun post(
                url: String,
                body: ByteArray,
                contentType: String,
                headers: Map<String, String>,
                timeoutMs: Int,
                maxResponseBytes: Int,
            ): HttpResponse = HttpResponse(404, ByteArray(0))
        }
        val harness = createCacheHarness(
            isEs3 = true,
            http = countingHttp,
            capability = { "http://127.0.0.1:9999/asset" },
        )
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                maxTerrainArrayDimension = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
            )
            val solid = solidRgba(8, 200, 140, 80)
            val raw = TextureData(
                width = solid.width,
                height = solid.height,
                hasAlpha = solid.hasAlpha,
                levels = solid.levels,
                isFullyTransparent = solid.isFullyTransparent,
                isPreviewMip = solid.isPreviewMip,
                targetMaxDimension = solid.targetMaxDimension,
                pixelFormat = solid.pixelFormat,
                usage = TextureUsage.SRGB_COLOR,
                isTopDown = false,
            )
            val preparedRgb565 = SharedTextureStreamer.prepareFilamentTexture(
                decoded = raw,
                allowCompactRgb565 = true,
                config = FilamentPreparationConfig(
                    preferCompactOpaqueRgb565 = true,
                    supportsSrgb8A8 = true,
                    supportsRgb565 = true,
                    enabled = true,
                ),
            )!!
            assertTrue(preparedRgb565.isCompactedRgb565)
            val stripped = SharedTextureStreamer.stripRawLevels(raw)
            val detail0 = UUID.randomUUID()
            val _ = harness.pool.putTexture(detail0, stripped, preparedRgb565)

            assertNull(
                "peekPooledRgba8Level0 must reject lossy RGB565 prepared buffers",
                harness.cache.peekPooledRgba8Level0(detail0),
            )

            val region = terrainInfo(detailTextureIds = listOf(detail0, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)

            assertTrue(
                "ES 3.0 terrain must not upload lossy RGB565 prepared pixels as an RGBA8 slice",
                glOps.uploads.isEmpty(),
            )
            val requested = kotlinx.coroutines.runBlocking {
                kotlinx.coroutines.withTimeoutOrNull(2_000L) {
                    fallbackFetchRequested.await()
                    true
                } == true
            }
            assertTrue(
                "ES 3.0 terrain must fall back to terrainSliceCache.requestOrGet when only lossy RGB565 is pooled",
                requested,
            )
        } finally {
            harness.close()
        }
    }

    @Test
    fun runtimeConstrainedDowngradeAndUpgradeTogglesTerrainPbrArraysAndKeepsSoftwareImmutable() {
        val hwHarness = createCacheHarness(isEs3 = true)
        val hwGlOps = FakeTerrainArrayGlOps()
        val swHarness = createCacheHarness(isEs3 = true)
        val swGlOps = FakeTerrainArrayGlOps()
        val es2Harness = createCacheHarness(isEs3 = false)
        val es2GlOps = FakeTerrainArrayGlOps()
        try {
            // 1. Hardware ES 3.0 initialized on CONSTRAINED starts with PBR arrays disabled.
            val env = GlesEnvironmentPasses(
                textures = hwHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = hwGlOps,
                allowTerrainPbrArrays = true,
            )
            assertFalse("CONSTRAINED startup must disable useTerrainPbrArrays", env.useTerrainPbrArrays)

            val detail0 = UUID.randomUUID()
            hwHarness.pool.putTexture(detail0, solidRgba(8, 120, 160, 90))
            val region = terrainInfo(detailTextureIds = listOf(detail0, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))

            // Drawing on CONSTRAINED uses ES 2.0 detail slots and allocates zero 2D arrays.
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertTrue("CONSTRAINED must not allocate GL_TEXTURE_2D_ARRAY handles", hwGlOps.created.isEmpty())
            val activeConstrained = HashSet<UUID>()
            env.collectActiveTextures(activeConstrained)
            assertEquals(setOf(detail0), activeConstrained)

            // 2. Runtime upgrade to STANDARD enables PBR arrays, allocates 4 1x1 fallback arrays, and resets ES 2.0 detail slots.
            env.updateDeviceTier(DeviceTier.STANDARD)
            assertTrue("Upgrade to STANDARD must enable useTerrainPbrArrays", env.useTerrainPbrArrays)
            assertEquals(
                "Upgrade from CONSTRAINED must allocate 4 1x1 default fallback arrays",
                4,
                hwGlOps.created.size,
            )
            assertTrue("All 4 default fallback arrays must be 1x1", hwGlOps.created.all { it.second == 1 })
            val activeAfterUpgrade = HashSet<UUID>()
            env.collectActiveTextures(activeAfterUpgrade)
            assertTrue("Upgrade must reset ES 2.0 detail slots", activeAfterUpgrade.isEmpty())

            // Next updateTerrain uploads into ES 3.0 PBR detail array.
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L)
            assertEquals(5, hwGlOps.created.size)
            val pbrDetailHandle = hwGlOps.created[4].first
            assertEquals(RenderTierPolicy.STANDARD_TERRAIN_PBR_ARRAY_DIMENSION, hwGlOps.created[4].second)
            assertTrue(env.terrainPbrState.detailApplied[0])

            // 3. Runtime downgrade back to CONSTRAINED releases PBR array handles and clears PBR state & slice cache.
            env.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertFalse("Downgrade to CONSTRAINED must disable useTerrainPbrArrays", env.useTerrainPbrArrays)
            assertTrue(
                "Downgrade to CONSTRAINED must delete allocated PBR array texture",
                hwGlOps.deleted.contains(pbrDetailHandle),
            )
            assertFalse("Downgrade must clear terrainPbrState.detailApplied", env.terrainPbrState.detailApplied[0])
            assertEquals("Downgrade must clear terrainSliceCache", 0, env.terrainSliceCache.readyCount)
            assertEquals("Downgrade must trim staging pool", 0L, env.terrainPbrUploader.stagingPool.pooledBytes)

            // Subsequent updateTerrain on CONSTRAINED does not allocate new arrays and rebinds ES 2.0 detail slot.
            val createdAfterDowngrade = hwGlOps.created.size
            env.updateTerrain(Heightmap(), region, 1000, 1000, 3_000_000L)
            assertEquals(createdAfterDowngrade, hwGlOps.created.size)
            val activeAfterDowngrade = HashSet<UUID>()
            env.collectActiveTextures(activeAfterDowngrade)
            assertEquals(setOf(detail0), activeAfterDowngrade)

            // 4. Software renderer (allowTerrainPbrArrays = false) remains false across all tier transitions.
            val swEnv = GlesEnvironmentPasses(
                textures = swHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = swGlOps,
                allowTerrainPbrArrays = false,
            )
            assertFalse(swEnv.useTerrainPbrArrays)
            swEnv.updateDeviceTier(DeviceTier.STANDARD)
            assertFalse(swEnv.useTerrainPbrArrays)
            swEnv.updateDeviceTier(DeviceTier.HIGH_END)
            assertFalse(swEnv.useTerrainPbrArrays)
            assertTrue("Software renderer must never create default or PBR terrain arrays", swGlOps.created.isEmpty())

            // 5. ES 2.0 context (isEs3 = false) remains false across all tier transitions.
            val es2Env = GlesEnvironmentPasses(
                textures = es2Harness.cache,
                isEs3 = false,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = es2GlOps,
                allowTerrainPbrArrays = true,
            )
            assertFalse(es2Env.useTerrainPbrArrays)
            es2Env.updateDeviceTier(DeviceTier.HIGH_END)
            assertFalse(es2Env.useTerrainPbrArrays)
            assertTrue("ES 2.0 must never create default or PBR terrain arrays", es2GlOps.created.isEmpty())
        } finally {
            hwHarness.close()
            swHarness.close()
            es2Harness.close()
        }
    }

    @Test
    fun es3DowngradeToConstrainedTearsDownPbrArraysAndSwitchesToEs2DetailPath() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )
            assertTrue(env.useTerrainPbrArrays)

            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, solidRgba(8, 90, 140, 70))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertEquals(1, glOps.created.size)
            val detailArrayHandle = glOps.created[0].first
            assertTrue(env.hasAllocatedTerrainPbrArrays)
            val activeEs3 = HashSet<UUID>()
            env.collectActiveTextures(activeEs3)
            assertEquals(setOf(texId), activeEs3)

            // Downgrade STANDARD -> CONSTRAINED tears down PBR arrays and disables useTerrainPbrArrays.
            env.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertFalse("CONSTRAINED tier must disable useTerrainPbrArrays", env.useTerrainPbrArrays)
            assertTrue("Downgrade must delete resident PBR array texture", glOps.deleted.contains(detailArrayHandle))
            assertFalse("Downgrade with current GL context must release all PBR arrays", env.hasAllocatedTerrainPbrArrays)
            val activeAfterDowngrade = HashSet<UUID>()
            env.collectActiveTextures(activeAfterDowngrade)
            assertTrue("Active textures must be cleared on tier downgrade", activeAfterDowngrade.isEmpty())

            // Next updateTerrain uses ES 2.0 single-albedo path without creating new 2D array textures.
            val createdBeforeEs2 = glOps.created.size
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L)
            assertEquals("CONSTRAINED terrain must not allocate GL_TEXTURE_2D_ARRAY handles", createdBeforeEs2, glOps.created.size)
            val activeEs2 = HashSet<UUID>()
            env.collectActiveTextures(activeEs2)
            assertEquals("ES 2.0 detail slot must bind and track detail texture", setOf(texId), activeEs2)
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3DowngradeWithoutCurrentGlContextDefersArrayDeleteUntilDestroyOrContextLost() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )
            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, solidRgba(8, 110, 150, 90))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertEquals(1, glOps.created.size)
            val handle = glOps.created[0].first

            // Downgrade without a current EGL context must NOT call glDeleteTextures yet.
            env.updateDeviceTier(DeviceTier.CONSTRAINED, hasCurrentGlContext = false)
            assertFalse(env.useTerrainPbrArrays)
            assertTrue("No GL deletes may run without a current EGL context", glOps.deleted.isEmpty())
            assertTrue("Deferred PBR array handle must still report allocated", env.hasAllocatedTerrainPbrArrays)

            // destroy() must still clean up the non-zero array handle even though useTerrainPbrArrays is false.
            env.destroy()
            assertEquals(listOf(handle), glOps.deleted)
            assertFalse(env.hasAllocatedTerrainPbrArrays)
        } finally {
            harness.close()
        }

        // Verify handleContextLost() detaches leftover handles without GL deletes even when useTerrainPbrArrays is false.
        val lostHarness = createCacheHarness(isEs3 = true)
        val lostGlOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = lostHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = lostGlOps,
            )
            val texId = UUID.randomUUID()
            lostHarness.pool.putTexture(texId, solidRgba(8, 110, 150, 90))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)

            env.updateDeviceTier(DeviceTier.CONSTRAINED, hasCurrentGlContext = false)
            assertTrue(env.hasAllocatedTerrainPbrArrays)
            env.handleContextLost()
            assertTrue("handleContextLost must never issue glDeleteTextures", lostGlOps.deleted.isEmpty())
            assertFalse("handleContextLost must detach leftover array handles even when useTerrainPbrArrays is false", env.hasAllocatedTerrainPbrArrays)
        } finally {
            lostHarness.close()
        }
    }

    @Test
    fun softwareRendererPreservesDisabledTerrainPbrArraysWhenUpgradingFromConstrainedToStandard() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = glOps,
                allowTerrainPbrArrays = false,
            )
            assertFalse(env.useTerrainPbrArrays)

            env.updateDeviceTier(DeviceTier.STANDARD)
            assertFalse("Software renderer must keep useTerrainPbrArrays = false on STANDARD", env.useTerrainPbrArrays)

            env.updateDeviceTier(DeviceTier.HIGH_END)
            assertFalse("Software renderer must keep useTerrainPbrArrays = false on HIGH_END", env.useTerrainPbrArrays)

            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, solidRgba(8, 100, 120, 140))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertTrue("Software renderer must never allocate terrain PBR 2D arrays", glOps.created.isEmpty())
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3TerrainInitRespectsTextureFetcherMaxDimensionOnStandardAndHighEnd() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            harness.fetcher.updateMaxDimension(256)
            val standardEnv = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )
            val highEndEnv = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.HIGH_END,
                terrainArrayGlOps = FakeTerrainArrayGlOps(),
                maxTerrainArrayDimension = harness.fetcher.maxDimension,
            )

            assertEquals(256, standardEnv.terrainPbrArrayDimension)
            assertEquals(256, standardEnv.terrainSliceCache.currentDim)
            assertEquals(256, standardEnv.terrainPbrUploader.dim)
            assertEquals(256, highEndEnv.terrainPbrArrayDimension)
            assertEquals(256, highEndEnv.terrainSliceCache.currentDim)
            assertEquals(256, highEndEnv.terrainPbrUploader.dim)

            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, solidRgba(8, 120, 150, 90))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))
            standardEnv.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)

            assertEquals(1, glOps.created.size)
            assertEquals(256, glOps.created[0].second)
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3TerrainFlushResizesArraysFrom512To256AndBackOnCapChange() {
        val harness = createCacheHarness(isEs3 = true)
        val glOps = FakeTerrainArrayGlOps()
        try {
            harness.fetcher.updateMaxDimension(512)
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                maxTerrainArrayDimension = harness.fetcher.maxDimension,
            )
            assertEquals(512, env.terrainPbrArrayDimension)
            assertEquals(512, env.terrainSliceCache.currentDim)
            assertEquals(512, env.terrainPbrUploader.dim)

            val texId = UUID.randomUUID()
            harness.pool.putTexture(texId, solidRgba(8, 80, 130, 60))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))

            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertEquals(1, glOps.created.size)
            val initialHandle = glOps.created[0].first
            assertEquals(512, glOps.created[0].second)

            // Simulate lowering maxTextureDimension to 256 and processing request.flushTextures.
            harness.fetcher.updateMaxDimension(256)
            env.resetTerrainPbrCaches()
            env.updateDeviceTier(
                tier = DeviceTier.STANDARD,
                maxTextureDimension = harness.fetcher.maxDimension,
            )

            assertTrue("Flush must delete prior 512px terrain array", glOps.deleted.contains(initialHandle))
            assertEquals(256, env.terrainPbrArrayDimension)
            assertEquals(256, env.terrainSliceCache.currentDim)
            assertEquals(256, env.terrainPbrUploader.dim)

            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L)
            assertEquals(2, glOps.created.size)
            val resizedHandle = glOps.created[1].first
            assertEquals(256, glOps.created[1].second)
            assertEquals(256 * 256 * 4, glOps.uploads.last().bytes.size)

            // Raising maxTextureDimension back to 512 and flushing reallocates at 512px.
            harness.fetcher.updateMaxDimension(512)
            env.resetTerrainPbrCaches()
            env.updateDeviceTier(
                tier = DeviceTier.STANDARD,
                maxTextureDimension = harness.fetcher.maxDimension,
            )
            assertTrue("Second flush must delete 256px terrain array", glOps.deleted.contains(resizedHandle))
            assertEquals(512, env.terrainPbrArrayDimension)
            assertEquals(512, env.terrainSliceCache.currentDim)
            assertEquals(512, env.terrainPbrUploader.dim)

            env.updateTerrain(Heightmap(), region, 1000, 1000, 3_000_000L)
            assertEquals(3, glOps.created.size)
            assertEquals(512, glOps.created[2].second)
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3TerrainAnisotropyClampsUpdatesResidentArraysAndAppliesToFutureArrays() {
        val harness = createCacheHarness(isEs3 = true, maxTextureAnisotropy = 8.0f)
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )

            // 1x1 non-mipmapped fallback arrays must never receive anisotropy > 1.0f.
            assertTrue(env.setAnisotropy(16.0f))
            assertEquals(8.0f, env.currentTerrainAnisotropy, 0.0001f)
            assertFalse("Unchanged clamped anisotropy must be a no-op", env.setAnisotropy(16.0f))
            assertTrue("No resident PBR arrays yet; no anisotropy updates expected", glOps.anisotropyUpdates.isEmpty())

            env.ensureDefaultTerrainArrays()
            assertEquals(4, glOps.created.size)
            assertTrue("Fallback arrays must be 1x1 non-mipmapped", glOps.createdLevels.all { it == 1 })
            assertTrue(
                "Fallback arrays must use default 1.0f anisotropy",
                glOps.createdAnisotropy.all { it.second == GlesAnisotropyPolicy.DEFAULT_MAX_ANISOTROPY },
            )

            // Allocate all four mipmapped terrain PBR arrays; each must receive clamped 8.0f on creation.
            val matId = UUID.randomUUID()
            val baseId = UUID.randomUUID()
            val normId = UUID.randomUUID()
            val mrId = UUID.randomUUID()
            val emId = UUID.randomUUID()
            harness.pool.putTexture(baseId, solidRgba(8, 120, 140, 100))
            harness.pool.putTexture(normId, solidRgba(8, 128, 128, 255))
            harness.pool.putTexture(mrId, solidRgba(8, 255, 180, 64))
            harness.pool.putTexture(emId, solidRgba(8, 200, 60, 20))
            val material = GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to baseId,
                    TextureSlot.NORMAL to normId,
                    TextureSlot.METALLIC_ROUGHNESS to mrId,
                    TextureSlot.EMISSIVE to emId,
                ),
            )
            val region = terrainInfo(
                detailTextureIds = listOf(baseId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)),
                materialIds = listOf(matId, null, null, null),
            )
            env.updateTerrain(
                h = Heightmap(),
                info = region,
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000L,
                requestMaterial = {},
                peekMaterial = { id -> if (id == matId) material else null },
                pbrEnabled = true,
            )

            val pbrCreated = glOps.createdAnisotropy.drop(4)
            assertEquals(4, pbrCreated.size)
            assertTrue(
                "All 4 mipmapped PBR arrays must inherit current anisotropy (8.0f) on creation",
                pbrCreated.all { it.second == 8.0f },
            )
            val residentHandles = listOfNotNull(
                env.terrainPbrUploader.detailArrayTex,
                env.terrainPbrUploader.normalArrayTex,
                env.terrainPbrUploader.mrArrayTex,
                env.terrainPbrUploader.emissiveArrayTex,
            )
            assertEquals(4, residentHandles.size)

            // Runtime anisotropy update modifies all 4 resident array handles without recreating them.
            assertTrue(env.setAnisotropy(4.0f))
            assertEquals(4.0f, env.currentTerrainAnisotropy, 0.0001f)
            assertEquals(residentHandles.map { it to 4.0f }, glOps.anisotropyUpdates)

            // Redundant update is a strict no-op.
            assertFalse(env.setAnisotropy(4.0f))
            assertEquals(4, glOps.anisotropyUpdates.size)

            // Thermal/battery throttle down to 0.0f clamps to 1.0f and updates all 4 resident handles.
            glOps.anisotropyUpdates.clear()
            assertTrue(env.setAnisotropy(0.0f))
            assertEquals(1.0f, env.currentTerrainAnisotropy, 0.0001f)
            assertEquals(residentHandles.map { it to 1.0f }, glOps.anisotropyUpdates)
        } finally {
            harness.close()
        }
    }

    @Test
    fun terrainAnisotropyIsSafeNoOpWhenUnsupportedOrPbrArraysDisabled() {
        assertFalse(shouldApplyTerrainArrayAnisotropyOnCreate(levels = 1, anisotropy = 8.0f))
        assertFalse(shouldApplyTerrainArrayAnisotropyOnCreate(levels = 9, anisotropy = 1.0f))
        assertFalse(shouldApplyTerrainArrayAnisotropyOnCreate(levels = 9, anisotropy = Float.NaN))
        assertFalse(shouldApplyTerrainArrayAnisotropyOnCreate(levels = 9, anisotropy = Float.POSITIVE_INFINITY))
        assertTrue(shouldApplyTerrainArrayAnisotropyOnCreate(levels = 9, anisotropy = 4.0f))

        // Unsupported hardware anisotropy (maxTextureAnisotropy = 1.0f): setAnisotropy is a no-op.
        val unsupportedHarness = createCacheHarness(isEs3 = true, maxTextureAnisotropy = 1.0f)
        val unsupportedGlOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = unsupportedHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = unsupportedGlOps,
            )
            assertFalse(env.setAnisotropy(8.0f))
            assertEquals(1.0f, env.currentTerrainAnisotropy, 0.0001f)
            assertTrue(unsupportedGlOps.anisotropyUpdates.isEmpty())

            val texId = UUID.randomUUID()
            unsupportedHarness.pool.putTexture(texId, solidRgba(8, 100, 110, 120))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            assertEquals(1, unsupportedGlOps.createdAnisotropy.size)
            assertEquals(1.0f, unsupportedGlOps.createdAnisotropy[0].second, 0.0001f)
        } finally {
            unsupportedHarness.close()
        }

        // ES 2.0 and CONSTRAINED tier (useTerrainPbrArrays = false): zero GL anisotropy calls.
        val es2Harness = createCacheHarness(isEs3 = false, maxTextureAnisotropy = 8.0f)
        val es2GlOps = FakeTerrainArrayGlOps()
        val constrainedHarness = createCacheHarness(isEs3 = true, maxTextureAnisotropy = 8.0f)
        val constrainedGlOps = FakeTerrainArrayGlOps()
        try {
            val es2Env = GlesEnvironmentPasses(
                textures = es2Harness.cache,
                isEs3 = false,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = es2GlOps,
            )
            assertTrue(es2Env.setAnisotropy(4.0f))
            assertTrue(es2GlOps.anisotropyUpdates.isEmpty())

            val constrainedEnv = GlesEnvironmentPasses(
                textures = constrainedHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.CONSTRAINED,
                terrainArrayGlOps = constrainedGlOps,
            )
            assertFalse(constrainedEnv.useTerrainPbrArrays)
            assertTrue(constrainedEnv.setAnisotropy(4.0f))
            assertTrue(constrainedGlOps.anisotropyUpdates.isEmpty())

            // Upgrading from CONSTRAINED to STANDARD applies stored 4.0f to newly created PBR arrays.
            constrainedEnv.updateDeviceTier(DeviceTier.STANDARD)
            assertTrue(constrainedEnv.useTerrainPbrArrays)
            val texId = UUID.randomUUID()
            constrainedHarness.pool.putTexture(texId, solidRgba(8, 130, 120, 110))
            val region = terrainInfo(detailTextureIds = listOf(texId, UUID(0L, 0L), UUID(0L, 0L), UUID(0L, 0L)))
            constrainedEnv.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L)
            val mipmappedCreated = constrainedGlOps.createdAnisotropy.filterIndexed { index, _ ->
                constrainedGlOps.createdLevels[index] > 1
            }
            assertEquals(1, mipmappedCreated.size)
            assertEquals(4.0f, mipmappedCreated[0].second, 0.0001f)
        } finally {
            es2Harness.close()
            constrainedHarness.close()
        }
    }

    private class FakeTerrainBlockCompressor : TextureBlockCompressor {
        val calls = ArrayList<Pair<TexturePixelFormat, TextureUsage>>()
        val capturedFirstPixels = ArrayList<IntArray>()

        override fun compressMipChain(
            rgbaTopDown: ByteArray,
            width: Int,
            height: Int,
            format: TexturePixelFormat,
            usage: TextureUsage,
        ): List<ByteArray> {
            calls += format to usage
            if (rgbaTopDown.size >= 4) {
                capturedFirstPixels += intArrayOf(
                    rgbaTopDown[0].toInt() and 0xFF,
                    rgbaTopDown[1].toInt() and 0xFF,
                    rgbaTopDown[2].toInt() and 0xFF,
                    rgbaTopDown[3].toInt() and 0xFF,
                )
            }
            val levels = ArrayList<ByteArray>()
            var w = width
            var h = height
            while (true) {
                val byteCount = format.mipLevelBytes(w, h).toInt()
                levels += ByteArray(byteCount) { (levels.size + 1).toByte() }
                if (w == 1 && h == 1) break
                w = (w shr 1).coerceAtLeast(1)
                h = (h shr 1).coerceAtLeast(1)
            }
            return levels
        }
    }

    @Test
    fun selectGlesTerrainPbrArrayFormatProfilePrioritizesAstcThenEtc2EacAndNeverEtc2Rgb8() {
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val astcResolved = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = true,
            compressionProfile = astcProfile,
            compressorAvailable = true,
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, astcResolved.srgbFormat)
        assertTrue(astcResolved.srgbHardwareDecode)
        assertEquals(TexturePixelFormat.EAC_RG11, astcResolved.normalFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, astcResolved.mrFormat)
        assertEquals(1f, resolveTerrainSrgbUseFlag(applied = true, supportsSrgb8A8 = astcResolved.srgbHardwareDecode), 0.0001f)

        // ES 3.0 ETC2 context: opaqueFormat is ETC2_RGB8, alphaFormat is ETC2_EAC_RGBA8.
        // Detail/MR/Emissive pick 1.0 B/px ETC2_EAC_RGBA8, never ETC2_RGB8, while normal uses EAC_RG11.
        val etc2Profile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ETC2_RGB8,
            alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
        )
        val etc2Resolved = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = true,
            compressionProfile = etc2Profile,
            compressorAvailable = true,
        )
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2Resolved.srgbFormat)
        assertTrue(etc2Resolved.srgbHardwareDecode)
        assertEquals(TexturePixelFormat.EAC_RG11, etc2Resolved.normalFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2Resolved.mrFormat)

        // ES 3.0 normals still select EAC_RG11 regardless of legacy allowEtc2NormalCompression flag.
        val etc2WithLegacyFlag = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = true,
            compressionProfile = etc2Profile,
            compressorAvailable = true,
            allowEtc2NormalCompression = false,
        )
        assertEquals(TexturePixelFormat.EAC_RG11, etc2WithLegacyFlag.normalFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, etc2WithLegacyFlag.mrFormat)

        // Linear sRGB fallback when supportsSrgb8A8 = false emits uDetailUse / uEmissiveUse = 2f.
        val linearAstc = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = false,
            compressionProfile = astcProfile,
            compressorAvailable = true,
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, linearAstc.srgbFormat)
        assertFalse(linearAstc.srgbHardwareDecode)
        assertEquals(2f, resolveTerrainSrgbUseFlag(applied = true, supportsSrgb8A8 = linearAstc.srgbHardwareDecode), 0.0001f)

        // ETC2_RGB8-only profile must never be selected for terrain PBR arrays (color/MR fall back to RGBA8; ES 3.0 normal uses EAC_RG11).
        val etc2RgbOnly = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = true,
            compressionProfile = TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ETC2_RGB8,
                alphaFormat = TexturePixelFormat.RGBA8,
            ),
            compressorAvailable = true,
        )
        assertEquals(
            TerrainPbrArrayFormatProfile(
                srgbFormat = TexturePixelFormat.RGBA8,
                srgbHardwareDecode = true,
                normalFormat = TexturePixelFormat.EAC_RG11,
                mrFormat = TexturePixelFormat.RGBA8,
            ),
            etc2RgbOnly,
        )

        // Compressor unavailable or ES 2.0 falls back cleanly to uncompressed RGBA8.
        val noCompressor = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = true,
            compressionProfile = astcProfile,
            compressorAvailable = false,
        )
        assertEquals(TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = true), noCompressor)

        val es2Fallback = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = false,
            supportsSrgb8A8 = false,
            compressionProfile = astcProfile,
            compressorAvailable = true,
        )
        assertEquals(TerrainPbrArrayFormatProfile.uncompressed(supportsSrgb8A8 = false), es2Fallback)
    }

    @Test
    fun es3AstcTerrainPbrArraysUpload10CompressedMipsWithZeroGenerateMipmapAnd4xVramSavings() {
        val compressor = FakeTerrainBlockCompressor()
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val harness = createCacheHarness(
            isEs3 = true,
            compressionProfile = astcProfile,
            blockCompressor = compressor,
        )
        val glOps = FakeTerrainArrayGlOps()
        val detailId = UUID.randomUUID()
        val normalId = UUID.randomUUID()
        val mrId = UUID.randomUUID()
        val emissiveId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        val texturesById = mapOf(
            detailId to solidRgba(4, 200, 100, 50),
            normalId to solidRgba(4, 128, 128, 255),
            mrId to solidRgba(4, 255, 180, 30),
            emissiveId to solidRgba(4, 40, 80, 120),
        )
        // Seed pooled RGBA8 level0 to verify compressed mode bypasses synchronous render-thread resampling.
        harness.pool.putTexture(detailId, texturesById.getValue(detailId))
        val stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD)
        val sliceCache = TerrainPbrSliceCache(
            dim = 512,
            maxEntries = 8,
            dispatcher = Dispatchers.Unconfined,
            fetchTexture = { _, id, _ -> texturesById[id] },
            blockCompressor = compressor,
            stagingPool = stagingPool,
        )
        val material = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to detailId,
                TextureSlot.NORMAL to normalId,
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.EMISSIVE to emissiveId,
            ),
        )
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                terrainSliceCacheOverride = sliceCache,
                maxTerrainArrayDimension = 512,
                blockCompressor = compressor,
            )
            assertEquals(512, env.terrainPbrArrayDimension)
            assertEquals(TexturePixelFormat.ASTC_4X4, env.terrainPbrFormatProfile.srgbFormat)
            assertTrue(env.terrainPbrFormatProfile.srgbHardwareDecode)

            val region = terrainInfo(materialIds = listOf(matId, null, null, null))
            // Tick 1 kicks off off-thread compression (Dispatchers.Unconfined completes immediately into readyPrepared).
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            assertTrue("Compressed path must bypass synchronous uncompressed uploadSlice", glOps.uploads.isEmpty())
            assertEquals(4, sliceCache.readyPreparedCount)

            // Tick 2 uploads all 4 compressed 512x512 arrays (detail, EAC_RG11 normal, MR, emissive)
            // and evicts all 4 prepared cache entries.
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            assertEquals(0, sliceCache.readyPreparedCount)
            assertTrue("Zero glGenerateMipmap calls on compressed terrain arrays", glOps.mipmapped.isEmpty())
            assertTrue("No uncompressed array textures created when all 4 channels are compressed", glOps.created.isEmpty())
            assertEquals(4, glOps.createdCompressed.size)
            assertEquals(
                listOf(
                    GlesTextureCompressionPolicy.GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR,
                    GlesTextureCompressionPolicy.GL_COMPRESSED_RG11_EAC,
                    GlesTextureCompressionPolicy.GL_COMPRESSED_RGBA_ASTC_4x4_KHR,
                    GlesTextureCompressionPolicy.GL_COMPRESSED_SRGB8_ALPHA8_ASTC_4x4_KHR,
                ),
                glOps.createdCompressed.map { it.internalFormat },
            )
            assertTrue(glOps.createdCompressed.all { it.dim == 512 && it.levels == 10 })
            assertEquals(40, glOps.compressedUploads.size)
            assertEquals((0..9).toList(), glOps.compressedUploads.take(10).map { it.level })
            assertTrue("Zero uncompressed uploads when all 4 channels are compressed", glOps.uploads.isEmpty())
            assertTrue(
                "Normal slice must be routed with EAC_RG11 and TextureUsage.TANGENT_NORMAL",
                (TexturePixelFormat.EAC_RG11 to TextureUsage.TANGENT_NORMAL) in compressor.calls,
            )
            // 4 compressed 1 B/px arrays (3 ASTC 4x4 + 1 EAC_RG11 normal = 1,398,208 B each).
            assertEquals(4L * 1_398_208L, env.estimatedGpuTextureBytes)
        } finally {
            sliceCache.clear()
            harness.close()
        }
    }

    @Test
    fun es3Etc2EacCompositesMrAndOcclusionBeforeOffThreadCompressionWithZeroGenerateMipmap() {
        val compressor = FakeTerrainBlockCompressor()
        val etc2Profile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ETC2_RGB8,
            alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
        )
        val harness = createCacheHarness(
            isEs3 = true,
            compressionProfile = etc2Profile,
            blockCompressor = compressor,
        )
        val glOps = FakeTerrainArrayGlOps()
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        val texturesById = mapOf(
            mrId to solidRgba(4, 10, 180, 40, 255),
            occId to solidRgba(4, 77, 11, 22, 255),
        )
        val stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD)
        val sliceCache = TerrainPbrSliceCache(
            dim = 256,
            maxEntries = 8,
            dispatcher = Dispatchers.Unconfined,
            fetchTexture = { _, id, _ -> texturesById[id] },
            blockCompressor = compressor,
            stagingPool = stagingPool,
        )
        val material = GltfMaterial(
            textures = mapOf(
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.OCCLUSION to occId,
            ),
            occlusionStrength = 0.85f,
        )
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                terrainSliceCacheOverride = sliceCache,
                maxTerrainArrayDimension = 256,
                blockCompressor = compressor,
            )
            assertEquals(256, env.terrainPbrArrayDimension)
            assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, env.terrainPbrFormatProfile.mrFormat)
            val region = terrainInfo(materialIds = listOf(matId, null, null, null))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L, peekMaterial = { id -> if (id == matId) material else null })

            assertTrue(glOps.mipmapped.isEmpty())
            assertEquals(1, glOps.createdCompressed.size)
            assertEquals(
                GlesTextureCompressionPolicy.GL_COMPRESSED_RGBA8_ETC2_EAC,
                glOps.createdCompressed[0].internalFormat,
            )
            assertEquals(9, glOps.createdCompressed[0].levels) // 256 -> ... -> 1
            // The composited MR+AO call packs MR's RGB (10, 180, 40) with occlusion's R (77) into .a.
            assertTrue(
                "Expected composited MR RGB + occlusion .a pixel (10, 180, 40, 77), got ${compressor.capturedFirstPixels.map { it.toList() }}",
                compressor.capturedFirstPixels.any { it.contentEquals(intArrayOf(10, 180, 40, 77)) },
            )
            assertTrue(env.terrainPbrState.mrApplied[0])
            assertTrue(env.terrainPbrState.occlusionApplied[0])
            assertEquals(2f, env.terrainPbrState.appliedOcclusionUse[0], 0.0001f)
        } finally {
            sliceCache.clear()
            harness.close()
        }
    }

    @Test
    fun es3FallsBackToUncompressedRgba8WithGenerateMipmapWhenCompressorUnavailable() {
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val harness = createCacheHarness(
            isEs3 = true,
            compressionProfile = astcProfile,
            blockCompressor = null,
        )
        val glOps = FakeTerrainArrayGlOps()
        val detailId = UUID.randomUUID()
        val normalId = UUID.randomUUID()
        val mrId = UUID.randomUUID()
        val emissiveId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        harness.pool.putTexture(detailId, solidRgba(4, 200, 100, 50))
        harness.pool.putTexture(normalId, solidRgba(4, 128, 128, 255))
        harness.pool.putTexture(mrId, solidRgba(4, 255, 180, 30))
        harness.pool.putTexture(emissiveId, solidRgba(4, 40, 80, 120))
        val material = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to detailId,
                TextureSlot.NORMAL to normalId,
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.EMISSIVE to emissiveId,
            ),
        )
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                maxTerrainArrayDimension = 512,
                blockCompressor = null,
            )
            assertFalse(env.terrainPbrFormatProfile.isAnyCompressed)
            assertTrue(env.terrainPbrFormatProfile.srgbHardwareDecode)

            val region = terrainInfo(materialIds = listOf(matId, null, null, null))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            assertTrue(glOps.createdCompressed.isEmpty())
            assertEquals(4, glOps.created.size)
            assertEquals(listOf(true, false, false, true), glOps.created.map { it.third })
            // Detail, MR, and emissive use GPU glGenerateMipmap; normal uploads explicit renormalized mips and skips it.
            assertEquals(3, glOps.mipmapped.size)
            assertFalse(glOps.created[1].first in glOps.mipmapped)
            assertEquals(22_369_600L, env.estimatedGpuTextureBytes)
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3CompressedArraysReleaseCleanlyOnTrimTierChangeAndUploadError() {
        val compressor = FakeTerrainBlockCompressor()
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val harness = createCacheHarness(
            isEs3 = true,
            compressionProfile = astcProfile,
            blockCompressor = compressor,
        )
        val glOps = FakeTerrainArrayGlOps()
        val detailId = UUID.randomUUID()
        val normalId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        val texturesById = mapOf(
            detailId to solidRgba(4, 200, 100, 50),
            normalId to solidRgba(4, 128, 128, 255),
        )
        val stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD)
        val sliceCache = TerrainPbrSliceCache(
            dim = 256,
            maxEntries = 8,
            dispatcher = Dispatchers.Unconfined,
            fetchTexture = { _, id, _ -> texturesById[id] },
            blockCompressor = compressor,
            stagingPool = stagingPool,
        )
        try {
            val envWithCache = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                supportsSrgb8A8 = false,
                terrainArrayGlOps = glOps,
                terrainSliceCacheOverride = sliceCache,
                maxTerrainArrayDimension = 256,
                blockCompressor = compressor,
            )
            // Verify supportsSrgb8A8 = false uses linear compressed internal format.
            assertFalse(envWithCache.terrainPbrFormatProfile.srgbHardwareDecode)
            val material = GltfMaterial(
                textures = mapOf(
                    TextureSlot.BASE_COLOR to detailId,
                    TextureSlot.NORMAL to normalId,
                ),
            )
            val region = terrainInfo(materialIds = listOf(matId, null, null, null))
            envWithCache.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            envWithCache.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            assertEquals(
                listOf(
                    GlesTextureCompressionPolicy.GL_COMPRESSED_RGBA_ASTC_4x4_KHR,
                    GlesTextureCompressionPolicy.GL_COMPRESSED_RG11_EAC,
                ),
                glOps.createdCompressed.map { it.internalFormat },
            )
            assertTrue(glOps.created.isEmpty())
            assertTrue(glOps.mipmapped.isEmpty())
            assertTrue(envWithCache.estimatedGpuTextureBytes > 0L)

            // NORMAL trim drops secondary compressed array (normal) while keeping detail resident.
            envWithCache.trimTerrainMemory(MemoryTrimTier.NORMAL, nowNanos = 3_000_000L)
            assertNotNull(envWithCache.terrainPbrUploader.detailArrayTex)
            assertNull(envWithCache.terrainPbrUploader.normalArrayTex)
            assertEquals(0L, envWithCache.terrainPbrStagingPool.pooledBytes)

            // Tier downgrade to CONSTRAINED releases remaining compressed arrays and clears prepared cache.
            envWithCache.updateDeviceTier(DeviceTier.CONSTRAINED)
            assertFalse(envWithCache.useTerrainPbrArrays)
            assertEquals(0L, envWithCache.estimatedGpuTextureBytes)
            assertEquals(0, sliceCache.readyPreparedCount)
            assertEquals(0L, envWithCache.terrainPbrStagingPool.pooledBytes)

            // Verify PooledMipBuffer callback releases direct staging buffer in finally on GL upload error.
            envWithCache.updateDeviceTier(DeviceTier.STANDARD)
            glOps.throwOnCompressedUpload = true
            stagingPool.clear()
            envWithCache.updateTerrain(Heightmap(), region, 1000, 1000, 4_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            assertEquals(2, sliceCache.readyPreparedCount)
            var threw = false
            try {
                envWithCache.updateTerrain(Heightmap(), region, 1000, 1000, 5_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            } catch (_: IllegalStateException) {
                threw = true
            }
            assertTrue("Expected simulated GL upload failure to propagate", threw)
            // Evicting/trimming the cache must return every buffer cleanly to the pool without leaks.
            sliceCache.trim()
            assertTrue("Staging buffer must be returned to pool via finally callback", stagingPool.pooledBytes > 0L)
            stagingPool.clear()
            assertEquals(0L, stagingPool.pooledBytes)
            sliceCache.clear()
        } finally {
            harness.close()
        }
    }

    @Test
    fun es3PooledNormalLevel0HitUploadsExplicitRenormalizedMipLevelsWithoutGenerateMipmap() {
        val harness = createCacheHarness(
            isEs3 = true,
            compressionProfile = TextureCompressionProfile.UNCOMPRESSED,
            blockCompressor = null,
        )
        val glOps = FakeTerrainArrayGlOps()
        val normalId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        // Seed pooled level-0 RGBA8 normal map with tilted normals (+0.71, 0, +0.71) and (-0.71, 0, +0.71).
        val srcDim = 8
        val normalBytes = ByteArray(srcDim * srcDim * 4)
        for (i in 0 until srcDim * srcDim) {
            normalBytes[i * 4] = if (i % 2 == 0) 218.toByte() else 37.toByte()
            normalBytes[i * 4 + 1] = 128.toByte()
            normalBytes[i * 4 + 2] = 218.toByte()
            normalBytes[i * 4 + 3] = 255.toByte()
        }
        val _ = harness.pool.putTexture(
            normalId,
            TextureData(
                width = srcDim,
                height = srcDim,
                hasAlpha = true,
                levels = listOf(normalBytes),
                pixelFormat = TexturePixelFormat.RGBA8,
                isTopDown = true,
            ),
        )
        val sliceCache = TerrainPbrSliceCache(
            dim = 8,
            maxEntries = 4,
            dispatcher = Dispatchers.Unconfined,
            fetchTexture = { _, _, _ -> null },
            blockCompressor = null,
            stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD),
        )
        val material = GltfMaterial(
            textures = mapOf(TextureSlot.NORMAL to normalId),
        )
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                terrainSliceCacheOverride = sliceCache,
                maxTerrainArrayDimension = 8,
                blockCompressor = null,
            )
            val region = terrainInfo(materialIds = listOf(matId, null, null, null))
            env.updateTerrain(
                Heightmap(),
                region,
                1000,
                1000,
                1_000_000L,
                peekMaterial = { id -> if (id == matId) material else null },
            )
            assertTrue(
                "Pooled level-0 normal hit must upload explicit renormalized mip levels without glGenerateMipmap",
                glOps.mipmapped.isEmpty(),
            )
            val normalUploads = glOps.uploads.filter { it.handle == env.terrainPbrUploader.normalArrayTex }
            val expectedLevels = resolveTerrainPbrArrayMipLevels(env.terrainPbrArrayDimension)
            // 4 layers * expectedLevels default mip levels + expectedLevels explicit normal mip levels for slot 0.
            assertEquals(expectedLevels * 5, normalUploads.size)
            assertEquals((0 until expectedLevels).toList(), normalUploads.takeLast(expectedLevels).map { it.level })
            assertEquals(env.terrainPbrArrayDimension, normalUploads.takeLast(expectedLevels).first().dim)
            assertEquals(1, normalUploads.last().dim)
        } finally {
            sliceCache.clear()
            harness.close()
        }
    }

    @Test
    fun selectGlesTerrainPbrArrayFormatProfileFallsBackToLinearAstcShaderSrgbOnLinearOnlyAstcDriver() {
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val linearOnlyAstcCaps = GlesCompressedSrgbCaps.NONE
        val resolved = GlesTextureCompressionPolicy.selectTerrainPbrArrayFormatProfile(
            isEs3 = true,
            supportsSrgb8A8 = true,
            compressionProfile = astcProfile,
            compressorAvailable = true,
            isSrgbSupported = { linearOnlyAstcCaps.isSrgbSupported(it, isEs3 = true) },
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, resolved.srgbFormat)
        assertFalse(
            "Linear-only ASTC driver must set srgbHardwareDecode = false even when supportsSrgb8A8 = true",
            resolved.srgbHardwareDecode,
        )
        assertEquals(TexturePixelFormat.EAC_RG11, resolved.normalFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, resolved.mrFormat)
        assertEquals(
            2f,
            resolveTerrainSrgbUseFlag(applied = true, supportsSrgb8A8 = resolved.srgbHardwareDecode),
            0.0001f,
        )
    }

    @Test
    fun es3LinearOnlyAstcTerrainPbrArraysUseLinearAstcFormatAndShaderSrgbDecode() {
        val compressor = FakeTerrainBlockCompressor()
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        val harness = createCacheHarness(
            isEs3 = true,
            compressionProfile = astcProfile,
            blockCompressor = compressor,
            compressedSrgbCaps = GlesCompressedSrgbCaps.NONE,
        )
        val glOps = FakeTerrainArrayGlOps()
        val detailId = UUID.randomUUID()
        val emissiveId = UUID.randomUUID()
        val matId = UUID.randomUUID()
        val texturesById = mapOf(
            detailId to solidRgba(4, 200, 100, 50),
            emissiveId to solidRgba(4, 40, 80, 120),
        )
        val stagingPool = createTerrainPbrStagingPool(DeviceTier.STANDARD)
        val sliceCache = TerrainPbrSliceCache(
            dim = 256,
            maxEntries = 8,
            dispatcher = Dispatchers.Unconfined,
            fetchTexture = { _, id, _ -> texturesById[id] },
            blockCompressor = compressor,
            stagingPool = stagingPool,
        )
        val material = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to detailId,
                TextureSlot.EMISSIVE to emissiveId,
            ),
        )
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                supportsSrgb8A8 = true,
                terrainArrayGlOps = glOps,
                terrainSliceCacheOverride = sliceCache,
                maxTerrainArrayDimension = 256,
                blockCompressor = compressor,
            )
            assertEquals(TexturePixelFormat.ASTC_4X4, env.terrainPbrFormatProfile.srgbFormat)
            assertFalse(env.terrainPbrFormatProfile.srgbHardwareDecode)
            assertEquals(
                2f,
                resolveTerrainSrgbUseFlag(applied = true, supportsSrgb8A8 = env.terrainPbrFormatProfile.srgbHardwareDecode),
                0.0001f,
            )

            val region = terrainInfo(materialIds = listOf(matId, null, null, null))
            env.updateTerrain(Heightmap(), region, 1000, 1000, 1_000_000L, peekMaterial = { id -> if (id == matId) material else null })
            env.updateTerrain(Heightmap(), region, 1000, 1000, 2_000_000L, peekMaterial = { id -> if (id == matId) material else null })

            assertEquals(
                listOf(
                    GlesTextureCompressionPolicy.GL_COMPRESSED_RGBA_ASTC_4x4_KHR,
                    GlesTextureCompressionPolicy.GL_COMPRESSED_RGBA_ASTC_4x4_KHR,
                ),
                glOps.createdCompressed.map { it.internalFormat },
            )
            assertTrue(
                glOps.compressedUploads.all { it.internalFormat == GlesTextureCompressionPolicy.GL_COMPRESSED_RGBA_ASTC_4x4_KHR },
            )
        } finally {
            sliceCache.clear()
            harness.close()
        }
    }

    @Test
    fun createCheckedImmutableArrayTextureDrainsStaleErrorsAndDeletesHandleOnTexStorageError() {
        val staleErrors = ArrayDeque(listOf(GLES20.GL_INVALID_OPERATION))
        var storageError = GLES20.GL_INVALID_ENUM
        val boundIds = ArrayList<Int>()
        val deletedIds = ArrayList<Int>()
        var configuredParams = false

        val failedId = createCheckedImmutableArrayTexture(
            genTexture = { 901 },
            bindTexture = { boundIds += it },
            drainErrors = {
                staleErrors.clear()
                true
            },
            allocateStorage = {},
            getError = { storageError },
            configureParameters = { configuredParams = true },
            deleteTexture = { deletedIds += it },
        )
        assertEquals(0, failedId)
        assertTrue("Stale errors must be drained before glTexStorage3D", staleErrors.isEmpty())
        assertFalse("Parameters must not be configured when glTexStorage3D fails", configuredParams)
        assertEquals(listOf(901, 0), boundIds)
        assertEquals(listOf(901), deletedIds)

        boundIds.clear()
        deletedIds.clear()
        storageError = GLES20.GL_NO_ERROR
        val okId = createCheckedImmutableArrayTexture(
            genTexture = { 902 },
            bindTexture = { boundIds += it },
            drainErrors = { true },
            allocateStorage = {},
            getError = { storageError },
            configureParameters = { configuredParams = true },
            deleteTexture = { deletedIds += it },
        )
        assertEquals(902, okId)
        assertTrue(configuredParams)
        assertEquals(listOf(902, 0), boundIds)
        assertTrue(deletedIds.isEmpty())
    }
}
