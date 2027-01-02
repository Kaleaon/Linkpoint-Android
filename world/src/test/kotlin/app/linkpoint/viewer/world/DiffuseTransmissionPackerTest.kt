package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.viewer.MemoryBudgetProfile
import app.linkpoint.viewer.world.shared.ClearcoatIridescencePackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionChannelMask
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackCache
import app.linkpoint.viewer.world.shared.DiffuseTransmissionPackKey
import app.linkpoint.viewer.world.shared.RenderMemoryBudget
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.TextureColorSpace
import app.linkpoint.viewer.world.shared.canPackDiffuseTransmissionTransforms
import app.linkpoint.viewer.world.shared.packDiffuseTransmissionRgba
import app.linkpoint.viewer.world.shared.resolveProgressiveSheenOrDiffuseTransmission
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.Timeout
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

class DiffuseTransmissionPackerTest {
    @get:Rule
    val timeoutRule: Timeout = Timeout.seconds(30)
    private val defaultApp = FaceAppearance(
        textureId = UUID(0L, 0L),
        color = floatArrayOf(1f, 1f, 1f, 1f),
        repeatU = 1f,
        repeatV = 1f,
        glow = 0f,
    )
    private val identity = TextureTransform()
    private val dtFactorId = UUID.fromString("dddd0001-0001-4000-8000-000000000001")
    private val dtColorId = UUID.fromString("dddd0001-0001-4000-8000-000000000002")
    private val sheenColorId = UUID.fromString("dddd0001-0001-4000-8000-000000000003")

    @Test
    fun `packDiffuseTransmissionRgba packs sRGB RGB and linear A with sRGB-aware RGB mips and linear A mips`() {
        // 2x2 color texture (sRGB): two white pixels (255,0,0) and two black pixels (0,0,0)
        // Linear average of (1.0, 0.0) is 0.5 -> sRGB ~188 (not naive 128).
        val colorTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    255.toByte(), 0, 0, 255.toByte(), 0, 0, 0, 255.toByte(),
                    255.toByte(), 0, 0, 255.toByte(), 0, 0, 0, 255.toByte(),
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )
        // 2x2 factor texture: alpha channel has 100 and 200 -> linear average = 150
        val factorTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    0, 0, 0, 100, 0, 0, 0, 200.toByte(),
                    0, 0, 0, 100, 0, 0, 0, 200.toByte(),
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )

        val packed = packDiffuseTransmissionRgba(
            diffuseTransmissionColorData = colorTex,
            diffuseTransmissionData = factorTex,
            maxDimension = 16,
        )
        assertNotNull(packed)
        val data = packed!!.data
        assertEquals(TexturePixelFormat.RGBA8, data.pixelFormat)
        assertFalse(data.isTopDown)
        assertEquals(2, data.width)
        assertEquals(2, data.height)
        assertEquals(identity, packed.outputTransform)

        // Level 0 pixel 0: R=255, G=0, B=0, A=100
        assertEquals(255, data.levels[0][0].toInt() and 0xFF)
        assertEquals(0, data.levels[0][1].toInt() and 0xFF)
        assertEquals(0, data.levels[0][2].toInt() and 0xFF)
        assertEquals(100, data.levels[0][3].toInt() and 0xFF)
        // Level 0 pixel 1: R=0, G=0, B=0, A=200
        assertEquals(0, data.levels[0][4].toInt() and 0xFF)
        assertEquals(200, data.levels[0][7].toInt() and 0xFF)

        // Level 1 (1x1): sRGB-aware R ~ 188 (linear 0.5), linear A = 150
        assertEquals(2, data.levels.size)
        val mipR = data.levels[1][0].toInt() and 0xFF
        val mipA = data.levels[1][3].toInt() and 0xFF
        assertTrue("Expected sRGB-aware R mip near 188, got $mipR", mipR in 185..190)
        assertEquals(150, mipA)
    }

    @Test
    fun `packDiffuseTransmissionRgba bakes compatible differing transforms and rejects rotated mismatch`() {
        val shifted = TextureTransform(offsetU = 0.5f, offsetV = 0f, scaleU = 1f, scaleV = 1f)
        val rotated = TextureTransform(rotation = 0.5f)
        assertTrue(canPackDiffuseTransmissionTransforms(colorTransform = identity, factorTransform = shifted))
        assertFalse(canPackDiffuseTransmissionTransforms(colorTransform = identity, factorTransform = rotated))

        val colorTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    200.toByte(), 100, 50, 255.toByte(), 200.toByte(), 100, 50, 255.toByte(),
                    200.toByte(), 100, 50, 255.toByte(), 200.toByte(), 100, 50, 255.toByte(),
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )
        val factorTex = TextureData(
            width = 2,
            height = 2,
            hasAlpha = true,
            levels = listOf(
                byteArrayOf(
                    0, 0, 0, 64, 0, 0, 0, 192.toByte(),
                    0, 0, 0, 64, 0, 0, 0, 192.toByte(),
                ),
            ),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )

        val baked = packDiffuseTransmissionRgba(
            diffuseTransmissionColorData = colorTex,
            diffuseTransmissionColorTransform = identity,
            diffuseTransmissionData = factorTex,
            diffuseTransmissionTransform = shifted,
            maxDimension = 16,
        )
        assertNotNull(baked)
        assertEquals(identity, baked!!.outputTransform)
        // Pixel 0 at u=0.25 -> shifted u=0.75 -> samples column 1 (A=192)
        assertEquals(192, baked.data.levels[0][3].toInt() and 0xFF)
        // Pixel 1 at u=0.75 -> shifted u=1.25 -> wraps to 0.25 -> samples column 0 (A=64)
        assertEquals(64, baked.data.levels[0][7].toInt() and 0xFF)

        val rejected = packDiffuseTransmissionRgba(
            diffuseTransmissionColorData = colorTex,
            diffuseTransmissionColorTransform = identity,
            diffuseTransmissionData = factorTex,
            diffuseTransmissionTransform = rotated,
            maxDimension = 16,
        )
        assertNull(rejected)
    }

    @Test
    fun `resolveProgressiveSheenOrDiffuseTransmission handles direct shared packed and deterministic sheen conflict`() {
        val scaled = TextureTransform(scaleU = 2f, scaleV = 2f)

        // 1. Single-slot factor only -> linear sampling
        val factorOnly = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = identity,
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = dtFactorId,
            diffuseTransmissionTransform = scaled,
            diffuseTransmissionTexture = "dtFactor",
            diffuseTransmissionColorId = null,
            diffuseTransmissionColorTransform = identity,
            diffuseTransmissionColorTexture = null,
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("dtFactor", factorOnly.texture)
        assertEquals(0f, factorOnly.sheenChannelMask, 0f)
        assertFalse(factorOnly.usesSrgb)
        assertEquals(DiffuseTransmissionChannelMask.FACTOR, factorOnly.diffuseTransmissionChannelMask, 0f)
        assertEquals(scaled, factorOnly.diffuseTransmissionTransform)
        assertFalse(factorOnly.usingPackedTexture)
        assertFalse(factorOnly.sheenConflictFallback)

        // 2. Single-slot color only -> sRGB sampling
        val colorOnly = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = identity,
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = null,
            diffuseTransmissionTransform = identity,
            diffuseTransmissionTexture = null,
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorTransform = scaled,
            diffuseTransmissionColorTexture = "dtColor",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("dtColor", colorOnly.texture)
        assertTrue(colorOnly.usesSrgb)
        assertEquals(DiffuseTransmissionChannelMask.COLOR, colorOnly.diffuseTransmissionChannelMask, 0f)
        assertEquals(scaled, colorOnly.diffuseTransmissionTransform)

        // 3. Shared UUID + identical transform -> direct FACTOR_AND_COLOR without CPU packing
        val sharedDirect = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = identity,
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = dtColorId,
            diffuseTransmissionTransform = scaled,
            diffuseTransmissionTexture = "dtSharedLinear",
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorTransform = scaled,
            diffuseTransmissionColorTexture = "dtSharedSrgb",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("dtSharedSrgb", sharedDirect.texture)
        assertTrue(sharedDirect.usesSrgb)
        assertEquals(DiffuseTransmissionChannelMask.FACTOR_AND_COLOR, sharedDirect.diffuseTransmissionChannelMask, 0f)
        assertFalse(sharedDirect.usingPackedTexture)

        // 4. Dual-slot distinct UUIDs: progressive fallback before packed ready, then packed RGBA8
        val progressivePending = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = identity,
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = dtFactorId,
            diffuseTransmissionTransform = identity,
            diffuseTransmissionTexture = "dtFactor",
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorTransform = scaled,
            diffuseTransmissionColorTexture = "dtColor",
            packedTexture = null,
            packedTransform = null,
        )
        assertEquals("dtColor", progressivePending.texture)
        assertEquals(DiffuseTransmissionChannelMask.COLOR, progressivePending.diffuseTransmissionChannelMask, 0f)
        assertFalse(progressivePending.usingPackedTexture)

        val packedReady = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = null,
            sheenTransform = identity,
            sheenChannelMask = 0f,
            sheenUsesSrgb = false,
            sheenTexture = null,
            diffuseTransmissionId = dtFactorId,
            diffuseTransmissionTransform = identity,
            diffuseTransmissionTexture = "dtFactor",
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorTransform = scaled,
            diffuseTransmissionColorTexture = "dtColor",
            packedTexture = "dtPackedRgba",
            packedTransform = identity,
        )
        assertEquals("dtPackedRgba", packedReady.texture)
        assertTrue(packedReady.usesSrgb)
        assertEquals(DiffuseTransmissionChannelMask.FACTOR_AND_COLOR, packedReady.diffuseTransmissionChannelMask, 0f)
        assertEquals(identity, packedReady.diffuseTransmissionTransform)
        assertTrue(packedReady.usingPackedTexture)

        // 5. Deterministic sheen-conflict fallback: sheen owns uSheenMap, diffuse transmission falls back to scalar
        val conflict = resolveProgressiveSheenOrDiffuseTransmission(
            sheenId = sheenColorId,
            sheenTransform = scaled,
            sheenChannelMask = 1f,
            sheenUsesSrgb = true,
            sheenTexture = "sheenTex",
            diffuseTransmissionId = dtFactorId,
            diffuseTransmissionTransform = identity,
            diffuseTransmissionTexture = "dtFactor",
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorTransform = identity,
            diffuseTransmissionColorTexture = "dtColor",
            packedTexture = "dtPackedRgba",
            packedTransform = identity,
        )
        assertEquals("sheenTex", conflict.texture)
        assertEquals(1f, conflict.sheenChannelMask, 0f)
        assertEquals(scaled, conflict.sheenTransform)
        assertTrue(conflict.usesSrgb)
        assertEquals(DiffuseTransmissionChannelMask.NONE, conflict.diffuseTransmissionChannelMask, 0f)
        assertFalse(conflict.usingPackedTexture)
        assertTrue(conflict.sheenConflictFallback)
    }

    @Test
    fun `ExtendedPbrPlan buildDiffuseTransmissionPackKey respects sheen conflict shared slots and incompatible transforms`() {
        val scaled = TextureTransform(scaleU = 2f, scaleV = 2f)
        val rotated = TextureTransform(rotation = 0.25f)

        val dualPlan = ExtendedPbrPlan(
            diffuseTransmissionId = dtFactorId,
            diffuseTransmissionKhr = identity,
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorKhr = scaled,
        )
        assertNotNull(dualPlan.buildDiffuseTransmissionPackKey(targetDim = 512))

        val sheenConflictPlan = dualPlan.copy(
            sheenId = sheenColorId,
            sheenChannelMask = 1f,
            sheenUsesSrgb = true,
        )
        assertNull(sheenConflictPlan.buildDiffuseTransmissionPackKey(targetDim = 512))

        val sharedPlan = ExtendedPbrPlan(
            diffuseTransmissionId = dtColorId,
            diffuseTransmissionKhr = scaled,
            diffuseTransmissionColorId = dtColorId,
            diffuseTransmissionColorKhr = scaled,
        )
        assertNull(sharedPlan.buildDiffuseTransmissionPackKey(targetDim = 512))

        val singleSlotPlan = ExtendedPbrPlan(
            diffuseTransmissionId = dtFactorId,
            diffuseTransmissionKhr = identity,
        )
        assertNull(singleSlotPlan.buildDiffuseTransmissionPackKey(targetDim = 512))

        val incompatiblePlan = dualPlan.copy(diffuseTransmissionKhr = rotated)
        assertNull(incompatiblePlan.buildDiffuseTransmissionPackKey(targetDim = 512))
    }

    @Test
    fun `LitMaterialKey folds diffuseTransmissionChannelMask and khrDiffuseTransmission without aliasing`() {
        val pbr = ResolvedPbr.resolve(
            GltfMaterial(
                textures = mapOf(
                    TextureSlot.DIFFUSE_TRANSMISSION to dtFactorId,
                    TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorId,
                ),
                diffuseTransmissionFactor = 0.7f,
                diffuseTransmissionColorFactor = floatArrayOf(0.8f, 0.4f, 0.2f),
            ),
            null,
        )
        val keyScalar = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = false,
            sheenNative = 42L,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
        )
        val keyExtFactor = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = true,
            sheenNative = 42L,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR,
        )
        val keyExtBoth = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = true,
            sheenNative = 42L,
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
        )
        val keyExtXform = LitMaterialKey.ofOpaque(
            app = defaultApp,
            textureNative = 1L,
            resolved = pbr,
            khrBase = identity,
            normalNative = 0L,
            khrNormal = identity,
            mrNative = 0L,
            khrMr = identity,
            emissiveNative = 0L,
            khrEmissive = identity,
            useExtendedPbr = true,
            sheenNative = 42L,
            khrDiffuseTransmission = TextureTransform(scaleU = 3f, scaleV = 3f),
            diffuseTransmissionChannelMask = DiffuseTransmissionChannelMask.FACTOR_AND_COLOR,
        )

        assertEquals(DiffuseTransmissionChannelMask.NONE, keyScalar.diffuseTransmissionChannelMask, 0f)
        assertEquals(DiffuseTransmissionChannelMask.FACTOR, keyExtFactor.diffuseTransmissionChannelMask, 0f)
        assertEquals(DiffuseTransmissionChannelMask.FACTOR_AND_COLOR, keyExtBoth.diffuseTransmissionChannelMask, 0f)
        assertNotEquals(keyExtFactor, keyExtBoth)
        assertNotEquals(keyExtBoth, keyExtXform)
    }

    @Test
    fun `BuildStudio slot color space plan and binding route diffuse transmission with tier gating and sheen fallback`() {
        assertEquals(
            TextureColorSpace.SRGB,
            buildStudioColorSpaceForPbrSlot(TextureSlot.DIFFUSE_TRANSMISSION_COLOR, deviceTier = DeviceTier.STANDARD),
        )
        assertEquals(
            TextureColorSpace.LINEAR,
            buildStudioColorSpaceForPbrSlot(TextureSlot.DIFFUSE_TRANSMISSION, deviceTier = DeviceTier.STANDARD),
        )
        assertNull(buildStudioColorSpaceForPbrSlot(TextureSlot.DIFFUSE_TRANSMISSION_COLOR, deviceTier = DeviceTier.CONSTRAINED))
        assertNull(buildStudioColorSpaceForPbrSlot(TextureSlot.DIFFUSE_TRANSMISSION, deviceTier = DeviceTier.CONSTRAINED))

        val pbr = ResolvedPbr.resolve(
            GltfMaterial(
                textures = mapOf(
                    TextureSlot.DIFFUSE_TRANSMISSION to dtFactorId,
                    TextureSlot.DIFFUSE_TRANSMISSION_COLOR to dtColorId,
                ),
                diffuseTransmissionFactor = 0.6f,
                diffuseTransmissionColorFactor = floatArrayOf(0.5f, 0.9f, 0.4f),
            ),
            null,
        )
        val plan = resolveBuildStudioExtendedPbrPlan(pbr, allowExtendedPbr = true)
        assertEquals(dtFactorId, plan.diffuseTransmissionId)
        assertEquals(dtColorId, plan.diffuseTransmissionColorId)

        val standardBinding = resolveBuildStudioExtendedPbrBinding(
            plan = plan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.STANDARD,
            colorTexture = { id -> if (id == dtColorId) "dtColorGpu" else null },
            linearTexture = { id -> if (id == dtFactorId) "dtFactorGpu" else null },
            packedDiffuseTransmission = { "dtPackedGpu" to identity },
            colorRequiresShaderSrgbDecode = true,
        )
        assertEquals("dtPackedGpu", standardBinding.sheenTexture)
        assertTrue(standardBinding.sheenTextureRequiresShaderSrgbDecode)
        assertEquals(0f, standardBinding.sheenChannelMask, 0f)
        assertEquals(DiffuseTransmissionChannelMask.FACTOR_AND_COLOR, standardBinding.diffuseTransmissionChannelMask, 0f)

        val constrainedBinding = resolveBuildStudioExtendedPbrBinding(
            plan = plan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.CONSTRAINED,
            colorTexture = { "dtColorGpu" },
            linearTexture = { "dtFactorGpu" },
            packedDiffuseTransmission = { "dtPackedGpu" to identity },
        )
        assertNull(constrainedBinding.sheenTexture)
        assertEquals(DiffuseTransmissionChannelMask.NONE, constrainedBinding.diffuseTransmissionChannelMask, 0f)
    }

    @Test
    fun `DiffuseTransmissionPackCache packs asynchronously and evicts by source texture ID`() {
        val cache = DiffuseTransmissionPackCache(maxEntries = 4, maxBytes = 1024L * 1024L)
        try {
            val key = DiffuseTransmissionPackKey(
                diffuseTransmissionColorTextureId = dtColorId,
                diffuseTransmissionColorTransform = identity,
                diffuseTransmissionTextureId = dtFactorId,
                diffuseTransmissionTransform = identity,
                targetMaxDimension = 16,
            )
            val tex = TextureData(
                width = 2,
                height = 2,
                hasAlpha = true,
                levels = listOf(ByteArray(16) { 127 }),
                pixelFormat = TexturePixelFormat.RGBA8,
                isTopDown = true,
            )
            val ready = CountDownLatch(1)
            val initial = cache.getOrEnqueue(
                key = key,
                fetchUncompressed = { _, _ -> tex },
                onReady = { ready.countDown() },
            )
            assertNull(initial)
            assertTrue("Expected async pack to complete", ready.await(5, TimeUnit.SECONDS))
            val packed = cache.get(key)
            assertNotNull(packed)
            assertEquals(1, cache.size)

            val evicted = cache.evictBySourceTextureId(dtFactorId)
            assertEquals(1, evicted)
            assertEquals(0, cache.size)
            assertNull(cache.get(key))
        } finally {
            cache.close()
        }
    }

    @Test
    fun `clearcoatIridescence and diffuseTransmission caches use dedicated defaults and SharedRenderResourcePool budget fields`() {
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_ENTRIES,
            ClearcoatIridescencePackCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_CLEARCOAT_IRIDESCENCE_PACK_BYTES,
            ClearcoatIridescencePackCache.DEFAULT_MAX_BYTES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_ENTRIES,
            DiffuseTransmissionPackCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_DIFFUSE_TRANSMISSION_PACK_BYTES,
            DiffuseTransmissionPackCache.DEFAULT_MAX_BYTES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_ENTRIES,
            FilamentClearcoatIridescenceCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_CLEARCOAT_IRIDESCENCE_BYTES,
            FilamentClearcoatIridescenceCache.DEFAULT_MAX_BYTES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_ENTRIES,
            FilamentDiffuseTransmissionCache.DEFAULT_MAX_ENTRIES,
        )
        assertEquals(
            RenderMemoryBudget.DEFAULT_MAX_GPU_DIFFUSE_TRANSMISSION_BYTES,
            FilamentDiffuseTransmissionCache.DEFAULT_MAX_BYTES,
        )

        val baseProfile = MemoryBudgetProfile.forDevice(
            maxHeapBytes = 512L * 1024L * 1024L,
            totalDeviceRamBytes = 8L * 1024L * 1024L * 1024L,
            vramBudgetMb = 256,
            deviceTier = DeviceTier.STANDARD,
        )
        val distinctProfile = baseProfile.copy(
            ormRepackPackCacheEntries = 14,
            ormRepackPackCacheBytes = 7L * 1024L * 1024L,
            splitSpecularPackCacheEntries = 28,
            splitSpecularPackCacheBytes = 14L * 1024L * 1024L,
            clearcoatIridescencePackCacheEntries = 9,
            clearcoatIridescencePackCacheBytes = 3L * 1024L * 1024L,
            diffuseTransmissionPackCacheEntries = 13,
            diffuseTransmissionPackCacheBytes = 5L * 1024L * 1024L,
        )
        val pool = SharedRenderResourcePool()
        try {
            pool.applyBudgetProfile(distinctProfile)
            assertEquals(14, pool.ormRepackPackCache.maxEntries)
            assertEquals(7L * 1024L * 1024L, pool.ormRepackPackCache.maxBytes)
            assertEquals(28, pool.splitSpecularPackCache.maxEntries)
            assertEquals(14L * 1024L * 1024L, pool.splitSpecularPackCache.maxBytes)
            assertEquals(9, pool.clearcoatIridescencePackCache.maxEntries)
            assertEquals(3L * 1024L * 1024L, pool.clearcoatIridescencePackCache.maxBytes)
            assertEquals(13, pool.diffuseTransmissionPackCache.maxEntries)
            assertEquals(5L * 1024L * 1024L, pool.diffuseTransmissionPackCache.maxBytes)
        } finally {
            pool.shutdown()
        }
    }
}
