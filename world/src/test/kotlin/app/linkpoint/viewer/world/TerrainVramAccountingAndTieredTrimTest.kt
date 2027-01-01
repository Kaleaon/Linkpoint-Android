package app.linkpoint.viewer.world

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.MemoryTrimTier
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.image.KeyedTextureLruTracker
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureFetcher
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.model.TerrainInfo
import app.linkpoint.core.net.Http
import app.linkpoint.core.net.HttpResponse
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.terrain.Heightmap
import app.linkpoint.core.terrain.TerrainComposition
import app.linkpoint.viewer.world.gles.GlesDrawnObject
import app.linkpoint.viewer.world.gles.GlesEnvironmentPasses
import app.linkpoint.viewer.world.gles.GlesGpuMemoryBreakdown
import app.linkpoint.viewer.world.gles.GlesLegacyBumpCache
import app.linkpoint.viewer.world.gles.GlesMeshBuffer
import app.linkpoint.viewer.world.gles.GlesNeighborTerrain
import app.linkpoint.viewer.world.gles.GlesOwnedGeometryTracker
import app.linkpoint.viewer.world.gles.GlesParcelOverlayRenderer
import app.linkpoint.viewer.world.gles.GlesSplitSpecularCache
import app.linkpoint.viewer.world.gles.GlesTerrainArrayGlOps
import app.linkpoint.viewer.world.gles.GlesTerrainChunkSink
import app.linkpoint.viewer.world.gles.GlesTerrainChunkUpdater
import app.linkpoint.viewer.world.gles.GlesTexture
import app.linkpoint.viewer.world.gles.GlesTextureCache
import app.linkpoint.viewer.world.gles.GlesWaterPrimRenderer
import app.linkpoint.viewer.world.gles.GlesWaterRippleField
import app.linkpoint.viewer.world.gles.GlesWaterRippleGlOps
import app.linkpoint.viewer.world.gles.GlesWorldRenderer
import app.linkpoint.viewer.world.gles.computeGpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.FramePacingTelemetry
import app.linkpoint.viewer.world.shared.GpuMemoryBreakdown
import app.linkpoint.viewer.world.shared.OwnedDrawnGeometryTracker
import app.linkpoint.viewer.world.shared.SharedRenderResourcePool
import app.linkpoint.viewer.world.shared.SharedTextureCacheCoordinator
import com.google.android.filament.Box
import com.google.android.filament.Engine
import com.google.android.filament.IndexBuffer
import com.google.android.filament.MaterialInstance
import com.google.android.filament.Texture
import com.google.android.filament.VertexBuffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import sun.misc.Unsafe
import java.nio.ByteBuffer
import java.util.UUID
import java.util.concurrent.atomic.AtomicInteger

/**
 * Behavioral unit tests for terrain PBR texture-array VRAM accounting, GLES water height texture
 * accounting, and three-tier memory trimming with bounded secondary-array suppression cooldowns
 * across both Filament ([TerrainRenderer] / [WorldRenderer]) and OpenGL ES
 * ([GlesEnvironmentPasses] / [GlesWorldRenderer]).
 */
class TerrainVramAccountingAndTieredTrimTest {

    private class FakeArrayTex(
        val id: Int,
        val dim: Int,
        val mipPlan: GpuTextures.Companion.UncompressedMipPlan,
        val isSrgb: Boolean,
    )

    private class FakeTerrainArrayGlOps : GlesTerrainArrayGlOps {
        private val nextId = AtomicInteger(900)
        val created = ArrayList<Triple<Int, Int, Boolean>>()
        val deleted = ArrayList<Int>()
        val uploads = ArrayList<Pair<Int, Int>>()

        override fun createArrayTexture(
            dim: Int,
            levels: Int,
            srgb: Boolean,
            anisotropy: Float,
        ): Int {
            val id = nextId.getAndIncrement()
            created += Triple(id, dim, srgb)
            return id
        }

        override fun uploadSlice(
            textureId: Int,
            layer: Int,
            level: Int,
            width: Int,
            height: Int,
            buffer: ByteBuffer,
        ) {
            uploads += textureId to layer
        }

        override fun generateMipmaps(textureId: Int) = Unit

        override fun deleteTexture(textureId: Int) {
            deleted += textureId
        }
    }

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

    private data class GlesCacheHarness(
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

    private fun createGlesCacheHarness(): GlesCacheHarness {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val pool = SharedRenderResourcePool()
        val fetcher = TextureFetcher(stubHttp, scope, { null })
        val nextTexId = AtomicInteger(10)
        val cache = GlesTextureCache(
            fetcher = fetcher,
            isEs3 = true,
            sharedPool = pool,
            uploadOverride = { _, data ->
                GlesTexture(
                    glId = nextTexId.getAndIncrement(),
                    hasAlpha = data.hasAlpha,
                    width = data.width,
                    height = data.height,
                    isFullyTransparent = data.isFullyTransparent,
                    isPreviewMip = data.isPreviewMip,
                    targetMaxDimension = data.targetMaxDimension,
                )
            },
            deleteOverride = { _ -> },
            clockNs = { 1_000_000L },
        )
        return GlesCacheHarness(scope, pool, fetcher, cache)
    }

    private fun solidRgba(dim: Int, r: Int, g: Int, b: Int, a: Int = 255): TextureData {
        val bytes = ByteArray(dim * dim * 4)
        var i = 0
        while (i < bytes.size) {
            bytes[i] = r.toByte()
            bytes[i + 1] = g.toByte()
            bytes[i + 2] = b.toByte()
            bytes[i + 3] = a.toByte()
            i += 4
        }
        return TextureData(
            width = dim,
            height = dim,
            hasAlpha = a < 255,
            levels = listOf(bytes),
            pixelFormat = TexturePixelFormat.RGBA8,
            isTopDown = true,
        )
    }

    private fun pbrTerrainFixture(
        pool: SharedRenderResourcePool,
        sliceDim: Int = 8,
    ): Pair<TerrainInfo, Map<UUID, GltfMaterial>> {
        val matId = UUID.randomUUID()
        val baseId = UUID.randomUUID()
        val normalId = UUID.randomUUID()
        val mrId = UUID.randomUUID()
        val emissiveId = UUID.randomUUID()

        pool.putTexture(baseId, solidRgba(sliceDim, 120, 160, 90))
        pool.putTexture(normalId, solidRgba(sliceDim, 128, 128, 255))
        pool.putTexture(mrId, solidRgba(sliceDim, 255, 180, 64))
        pool.putTexture(emissiveId, solidRgba(sliceDim, 255, 200, 100))

        val material = GltfMaterial(
            baseColor = floatArrayOf(1f, 1f, 1f, 1f),
            emissive = floatArrayOf(0.5f, 0.4f, 0.2f),
            emissiveStrength = 1f,
            roughnessFactor = 0.7f,
            metallicFactor = 0.1f,
            textures = mapOf(
                TextureSlot.BASE_COLOR to baseId,
                TextureSlot.NORMAL to normalId,
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.EMISSIVE to emissiveId,
            ),
        )
        val info = TerrainInfo(
            detailTextureIds = listOf(
                FaceAppearance.NULL_ID,
                FaceAppearance.NULL_ID,
                FaceAppearance.NULL_ID,
                FaceAppearance.NULL_ID,
            ),
            materialIds = listOf(
                matId,
                FaceAppearance.NULL_ID,
                FaceAppearance.NULL_ID,
                FaceAppearance.NULL_ID,
            ),
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
        )
        return info to mapOf(matId to material)
    }

    private fun unsafeInstance(): Unsafe {
        val field = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        return field.get(null) as Unsafe
    }

    private fun setField(target: Any, name: String, value: Any?) {
        var clazz: Class<*>? = target.javaClass
        while (clazz != null) {
            val found = clazz.declaredFields.firstOrNull { it.name == name }
            if (found != null) {
                found.isAccessible = true
                found.set(target, value)
                return
            }
            clazz = clazz.superclass
        }
        throw NoSuchFieldException("Field '$name' not found on ${target.javaClass.name}")
    }

    @Test
    fun uploaderReportsExactGpuBytesAcrossDimensionsMipPlansDetachAndDestroy() {
        fun createUploader(
            dim: Int,
            supportsRgba8Mipmaps: Boolean = true,
            supportsSrgb8A8Mipmaps: Boolean = supportsRgba8Mipmaps,
        ): TerrainPbrArrayUploader<FakeArrayTex> {
            var nextId = 1
            return TerrainPbrArrayUploader(
                dim = dim,
                supportsRgba8Mipmaps = supportsRgba8Mipmaps,
                supportsSrgb8A8Mipmaps = supportsSrgb8A8Mipmaps,
                createTexture = { d, plan -> FakeArrayTex(nextId++, d, plan, isSrgb = false) },
                createSrgbTexture = { d, plan -> FakeArrayTex(nextId++, d, plan, isSrgb = true) },
                bindTexture = { _, _ -> },
                uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
                generateMipmaps = {},
                destroyTexture = {},
            )
        }

        // 256x256 constrained tier: 4 mipmapped 4-layer arrays = 5,592,384 bytes.
        val uploader256 = createUploader(dim = 256)
        assertEquals(0L, uploader256.estimatedGpuBytes)
        val slice256 = ByteArray(256 * 256 * 4)
        uploader256.uploadDetailSlice(0, slice256)
        assertEquals(1_398_096L, uploader256.estimatedGpuBytes)
        uploader256.uploadNormalSlice(0, slice256)
        uploader256.uploadMrSlice(0, slice256)
        uploader256.uploadEmissiveSlice(0, slice256)
        assertEquals(5_592_384L, uploader256.estimatedGpuBytes)

        // detachSecondaryArrays() keeps only detailArrayTex (25% of full size).
        val detachedSecondary256 = uploader256.detachSecondaryArrays()
        assertNull(detachedSecondary256.detail)
        assertNotNull(detachedSecondary256.normal)
        assertNotNull(detachedSecondary256.mr)
        assertNotNull(detachedSecondary256.emissive)
        assertEquals(5_592_384L / 4L, uploader256.estimatedGpuBytes)

        // detachArrays() drops reported bytes to 0.
        val _ = uploader256.detachArrays()
        assertEquals(0L, uploader256.estimatedGpuBytes)

        // 512x512 standard tier: 4 mipmapped 4-layer arrays = 22,369,600 bytes.
        val uploader512 = createUploader(dim = 512)
        assertEquals(0L, uploader512.estimatedGpuBytes)
        val slice512 = ByteArray(512 * 512 * 4)
        uploader512.uploadDetailSlice(0, slice512)
        uploader512.uploadNormalSlice(0, slice512)
        uploader512.uploadMrSlice(0, slice512)
        uploader512.uploadEmissiveSlice(0, slice512)
        assertEquals(22_369_600L, uploader512.estimatedGpuBytes)

        // detachSecondaryArrays() drops to 25% of 512x512 full size.
        val _ = uploader512.detachSecondaryArrays()
        assertEquals(22_369_600L / 4L, uploader512.estimatedGpuBytes)

        // destroy() drops reported bytes to 0.
        uploader512.destroy()
        assertEquals(0L, uploader512.estimatedGpuBytes)

        // Asymmetric sRGB (1 level) vs linear (full mip chain) uses each plan's own level count.
        val asymmetric = createUploader(dim = 256, supportsRgba8Mipmaps = true, supportsSrgb8A8Mipmaps = false)
        asymmetric.uploadDetailSlice(0, slice256) // 1 level: 256*256*4*4 = 1,048,576
        asymmetric.uploadNormalSlice(0, slice256) // 9 levels: 1,398,096
        assertEquals(1_048_576L + 1_398_096L, asymmetric.estimatedGpuBytes)
        asymmetric.destroy()
        assertEquals(0L, asymmetric.estimatedGpuBytes)
    }

    @Test
    fun glesGpuMemoryBreakdownIncludesTerrainAndWaterHeightBytesAndStaysSourceCompatible() {
        val breakdown = GlesGpuMemoryBreakdown()

        // Default environmentTextureBytes = 0L keeps existing callers source-compatible.
        val withoutEnv = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 250_000L,
            legacyBumpTextureBytes = 65_536L,
            skyIblTextureBytes = 100_000L,
            sharedGeometryCacheBytes = 400_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 64_000L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(1_415_536L, withoutEnv.textureBytes)

        val terrainAndWaterBeforeTrim = 5_592_384L + GlesEnvironmentPasses.WATER_TERRAIN_HEIGHT_BYTES
        val withEnv = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 250_000L,
            legacyBumpTextureBytes = 65_536L,
            skyIblTextureBytes = 100_000L,
            environmentTextureBytes = terrainAndWaterBeforeTrim,
            sharedGeometryCacheBytes = 400_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 64_000L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(1_415_536L + terrainAndWaterBeforeTrim, withEnv.textureBytes)
        assertEquals(withEnv.textureBytes + 464_000L, withEnv.totalBytes)

        // After NORMAL trim: 75% of terrain PBR arrays reclaimed, detail array + 4 KiB water height remain.
        val terrainAfterNormal = (5_592_384L / 4L) + GlesEnvironmentPasses.WATER_TERRAIN_HEIGHT_BYTES
        val afterNormal = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 250_000L,
            legacyBumpTextureBytes = 65_536L,
            skyIblTextureBytes = 100_000L,
            environmentTextureBytes = terrainAfterNormal,
            sharedGeometryCacheBytes = 400_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 64_000L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(1_415_536L + terrainAfterNormal, afterNormal.textureBytes)

        // After AGGRESSIVE trim: terrain PBR arrays + water height texture drop to 0.
        val afterAggressive = GlesGpuMemoryBreakdown.populate(
            out = breakdown,
            cachedTextureBytes = 1_000_000L,
            mediaTextureBytes = 250_000L,
            legacyBumpTextureBytes = 65_536L,
            skyIblTextureBytes = 100_000L,
            environmentTextureBytes = 0L,
            sharedGeometryCacheBytes = 400_000L,
            ownedDrawnGeometryBytes = 0L,
            environmentGeometryBytes = 64_000L,
            waterPrimGeometryBytes = 0L,
            parcelOverlayGeometryBytes = 0L,
            hudGeometryBytes = 0L,
            postPassGeometryBytes = 0L,
            shadowTargetBytes = 0L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 0L,
        )
        assertEquals(1_415_536L, afterAggressive.textureBytes)
    }

    @Test
    fun glesEnvironmentPassesAppliesThreeTierTrimCooldownAndExactGpuByteAccounting() {
        val harness = createGlesCacheHarness()
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )
            assertEquals(0L, env.estimatedGpuTextureBytes)

            val (info, materials) = pbrTerrainFixture(harness.pool)
            val t0 = 1_000_000_000L
            env.updateTerrain(
                h = Heightmap(),
                info = info,
                gridX = 1000,
                gridY = 1000,
                nowNanos = t0,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                pbrEnabled = true,
            )
            val waterHeightTexId = 777
            env.seedWaterTerrainHeightTextureForTest(waterHeightTexId)

            val fullFourArraysBytes = 22_369_600L // 512x512 standard tier
            val waterHeightBytes = 4_096L
            assertEquals(fullFourArraysBytes + waterHeightBytes, env.estimatedGpuTextureBytes)
            assertEquals(4, glOps.created.size)

            // 1. MODERATE trim keeps all 4 PBR arrays and waterTerrainHeightTex resident.
            env.seedTerrainStagingBuffersForTest()
            env.trimTerrainMemory(MemoryTrimTier.MODERATE)
            assertTrue("MODERATE trim must not delete GPU textures", glOps.deleted.isEmpty())
            assertEquals(0L, env.terrainStagingPoolPooledBytes)
            assertEquals(fullFourArraysBytes + waterHeightBytes, env.estimatedGpuTextureBytes)
            assertFalse(env.secondaryTrimCooldown.isActive)

            // 2. NORMAL trim releases only secondary arrays (normal, MR, emissive) and starts cooldown.
            val secondaryHandles = setOf(glOps.created[1].first, glOps.created[2].first, glOps.created[3].first)
            val detailHandle = glOps.created[0].first
            env.trimTerrainMemory(MemoryTrimTier.NORMAL)
            assertEquals(secondaryHandles, glOps.deleted.toSet())
            assertFalse("NORMAL trim must keep detailArrayTex resident", glOps.deleted.contains(detailHandle))
            assertFalse("NORMAL trim must keep waterTerrainHeightTex resident", glOps.deleted.contains(waterHeightTexId))
            assertNotNull(env.terrainPbrUploader.detailArrayTex)
            assertNull(env.terrainPbrUploader.normalArrayTex)
            assertNull(env.terrainPbrUploader.mrArrayTex)
            assertNull(env.terrainPbrUploader.emissiveArrayTex)
            assertTrue(env.secondaryTrimCooldown.isActive)
            assertEquals((fullFourArraysBytes / 4L) + waterHeightBytes, env.estimatedGpuTextureBytes)

            // Active frame within cooldown window must NOT re-upload secondary arrays.
            val createdBeforeCooldownFrame = glOps.created.size
            env.updateTerrain(
                h = Heightmap(),
                info = info,
                gridX = 1000,
                gridY = 1000,
                nowNanos = t0 + 5_000_000_000L,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                pbrEnabled = true,
            )
            assertEquals(
                "Secondary arrays must remain suppressed during NORMAL trim cooldown",
                createdBeforeCooldownFrame,
                glOps.created.size,
            )
            assertNull(env.terrainPbrUploader.normalArrayTex)
            assertNull(env.terrainPbrUploader.mrArrayTex)
            assertNull(env.terrainPbrUploader.emissiveArrayTex)
            assertEquals((fullFourArraysBytes / 4L) + waterHeightBytes, env.estimatedGpuTextureBytes)

            // Once cooldown elapses, secondary arrays restore automatically on the next active frame.
            env.updateTerrain(
                h = Heightmap(),
                info = info,
                gridX = 1000,
                gridY = 1000,
                nowNanos = t0 + TERRAIN_SECONDARY_TRIM_COOLDOWN_NS + 1L,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                pbrEnabled = true,
            )
            assertFalse(env.secondaryTrimCooldown.isActive)
            assertNotNull(env.terrainPbrUploader.normalArrayTex)
            assertNotNull(env.terrainPbrUploader.mrArrayTex)
            assertNotNull(env.terrainPbrUploader.emissiveArrayTex)
            assertEquals(fullFourArraysBytes + waterHeightBytes, env.estimatedGpuTextureBytes)

            // 3. Cooldown clears immediately on region change.
            val t1 = t0 + TERRAIN_SECONDARY_TRIM_COOLDOWN_NS + 1_000_000_000L
            env.trimTerrainMemory(MemoryTrimTier.NORMAL, nowNanos = t1)
            assertTrue(env.secondaryTrimCooldown.isActive)
            env.resetTerrainForRegionChange()
            assertFalse(env.secondaryTrimCooldown.isActive)
            assertEquals(0L, env.estimatedGpuTextureBytes)
            assertTrue(glOps.deleted.contains(waterHeightTexId))

            // Re-upload and verify cooldown clears on runtime DeviceTier upgrade (STANDARD -> HIGH_END).
            env.updateTerrain(
                h = Heightmap(),
                info = info,
                gridX = 1001,
                gridY = 1000,
                nowNanos = t1 + 1_000_000L,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                pbrEnabled = true,
            )
            env.trimTerrainMemory(MemoryTrimTier.NORMAL, nowNanos = t1 + 2_000_000L)
            assertTrue(env.secondaryTrimCooldown.isActive)
            env.updateDeviceTier(DeviceTier.HIGH_END)
            assertFalse("DeviceTier upgrade must clear secondary suppression cooldown", env.secondaryTrimCooldown.isActive)
            env.updateTerrain(
                h = Heightmap(),
                info = info,
                gridX = 1001,
                gridY = 1000,
                nowNanos = t1 + 3_000_000L,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                pbrEnabled = true,
            )
            // Re-uploads all 4 arrays at the 256x256 cap after cooldown clears.
            assertEquals(fullFourArraysBytes, env.estimatedGpuTextureBytes)

            // 4. AGGRESSIVE trim releases all 4 arrays and waterTerrainHeightTex, dropping bytes to 0.
            val waterHeightTexId2 = 778
            env.seedWaterTerrainHeightTextureForTest(waterHeightTexId2)
            assertEquals(fullFourArraysBytes + waterHeightBytes, env.estimatedGpuTextureBytes)
            env.trimTerrainMemory(MemoryTrimTier.AGGRESSIVE)
            assertEquals(0L, env.estimatedGpuTextureBytes)
            assertNull(env.terrainPbrUploader.detailArrayTex)
            assertNull(env.terrainPbrUploader.normalArrayTex)
            assertNull(env.terrainPbrUploader.mrArrayTex)
            assertNull(env.terrainPbrUploader.emissiveArrayTex)
            assertTrue(glOps.deleted.contains(waterHeightTexId2))
        } finally {
            harness.close()
        }
    }

    @Test
    fun filamentTerrainRendererAppliesThreeTierTrimCooldownAndReportsExactGpuBytes() {
        val unsafe = unsafeInstance()
        val terrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        val pbrState = TerrainPbrLayerState()
        val sliceCache = TerrainPbrSliceCache(dim = 256, maxEntries = 8)
        val retiredTextures = ArrayList<Texture>()
        val createdTextures = ArrayList<Texture>()
        val uploader = TerrainPbrArrayUploader<Texture>(
            dim = 256,
            supportsRgba8Mipmaps = true,
            supportsSrgb8A8Mipmaps = true,
            createTexture = { _, _ ->
                (unsafe.allocateInstance(Texture::class.java) as Texture).also { createdTextures += it }
            },
            createSrgbTexture = { _, _ ->
                (unsafe.allocateInstance(Texture::class.java) as Texture).also { createdTextures += it }
            },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = { tex -> retiredTextures += tex },
        )
        val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
        val destroyer = FilamentTextureDestroyer(engine = dummyEngine)
        val dummyMaterialInstance = unsafe.allocateInstance(MaterialInstance::class.java) as MaterialInstance
        val materialOwnership = TerrainMaterialOwnership(
            useLitMaterial = true,
            litInstance = dummyMaterialInstance,
            createUnlitInstance = { dummyMaterialInstance },
        )
        val cooldown = TerrainSecondaryTrimCooldown()

        setField(terrain, "pbrState", pbrState)
        setField(terrain, "currentDeviceTier", DeviceTier.CONSTRAINED)
        setField(terrain, "pbrArrayDimension", 256)
        setField(terrain, "sliceCache", sliceCache)
        setField(terrain, "uploadedSliceIds", HashSet<UUID>(16))
        setField(terrain, "pbrArrayUploader", uploader)
        setField(terrain, "materialOwnership", materialOwnership)
        setField(terrain, "textureDestroyer", destroyer)
        setField(terrain, "secondaryTrimCooldown", cooldown)
        setField(terrain, "lastDetailUpdateNanos", 0L)
        setField(terrain, "hasDetailUpdateNanos", false)

        val slice256 = ByteArray(256 * 256 * 4)
        uploader.uploadDetailSlice(0, slice256)
        uploader.uploadNormalSlice(0, slice256)
        uploader.uploadMrSlice(0, slice256)
        uploader.uploadEmissiveSlice(0, slice256)
        pbrState.detailApplied[0] = true
        pbrState.normalApplied[0] = true
        pbrState.mrApplied[0] = true
        pbrState.emissiveApplied[0] = true

        assertEquals(5_592_384L, terrain.estimatedGpuTextureBytes)

        // 1. MODERATE trim retains all 4 arrays and clears TerrainComposition noise cache.
        val noiseParams = TerrainComposition.Params(
            startHeights = floatArrayOf(10f, 10f, 10f, 10f),
            heightRanges = floatArrayOf(40f, 40f, 40f, 40f),
        )
        val _ = TerrainComposition.compose(FloatArray(32 * 32) { 20f }, 32, noiseParams)
        assertTrue(TerrainComposition.hasCachedNoiseTable)
        terrain.trimMemory(MemoryTrimTier.MODERATE, nowNanos = 1_000_000_000L)
        assertFalse("Terrain.trimMemory must clear TerrainComposition noise cache", TerrainComposition.hasCachedNoiseTable)
        assertEquals(0, destroyer.pendingCount)
        assertEquals(5_592_384L, terrain.estimatedGpuTextureBytes)
        assertFalse(terrain.secondaryTrimCooldown.isActive)

        // 2. NORMAL trim releases only secondary arrays and activates cooldown.
        val tNormal = 2_000_000_000L
        terrain.trimMemory(MemoryTrimTier.NORMAL, nowNanos = tNormal)
        assertNotNull(uploader.detailArrayTex)
        assertNull(uploader.normalArrayTex)
        assertNull(uploader.mrArrayTex)
        assertNull(uploader.emissiveArrayTex)
        assertFalse(pbrState.normalApplied[0])
        assertFalse(pbrState.mrApplied[0])
        assertFalse(pbrState.emissiveApplied[0])
        assertTrue(pbrState.detailApplied[0])
        assertEquals(5_592_384L / 4L, terrain.estimatedGpuTextureBytes)
        assertTrue(terrain.secondaryTrimCooldown.isSuppressed(tNormal + 5_000_000_000L))
        assertFalse(terrain.secondaryTrimCooldown.isSuppressed(tNormal + TERRAIN_SECONDARY_TRIM_COOLDOWN_NS + 1L))

        // 3. Cooldown and TerrainComposition noise cache clear on region change.
        terrain.trimMemory(MemoryTrimTier.NORMAL, nowNanos = tNormal)
        assertTrue(terrain.secondaryTrimCooldown.isActive)
        val _ = TerrainComposition.compose(FloatArray(32 * 32) { 20f }, 32, noiseParams)
        assertTrue(TerrainComposition.hasCachedNoiseTable)
        terrain.onRegionChanged()
        assertFalse(terrain.secondaryTrimCooldown.isActive)
        assertFalse("Terrain.onRegionChanged must clear TerrainComposition noise cache", TerrainComposition.hasCachedNoiseTable)

        // 4. Cooldown clears on DeviceTier upgrade (CONSTRAINED -> STANDARD).
        terrain.trimMemory(MemoryTrimTier.NORMAL, nowNanos = tNormal)
        assertTrue(terrain.secondaryTrimCooldown.isActive)
        terrain.updateDeviceTier(DeviceTier.STANDARD)
        assertFalse(terrain.secondaryTrimCooldown.isActive)

        // Re-upload at 512x512 and verify AGGRESSIVE trim releases all 4 arrays to 0 bytes.
        val slice512 = ByteArray(512 * 512 * 4)
        uploader.uploadDetailSlice(0, slice512)
        uploader.uploadNormalSlice(0, slice512)
        uploader.uploadMrSlice(0, slice512)
        uploader.uploadEmissiveSlice(0, slice512)
        assertEquals(22_369_600L, terrain.estimatedGpuTextureBytes)

        terrain.trimMemory(MemoryTrimTier.AGGRESSIVE, nowNanos = tNormal + 10_000_000_000L)
        assertEquals(0L, terrain.estimatedGpuTextureBytes)
        assertNull(uploader.detailArrayTex)
        assertNull(uploader.normalArrayTex)
        assertNull(uploader.mrArrayTex)
        assertNull(uploader.emissiveArrayTex)
        sliceCache.clear()
    }

    @Test(timeout = 15_000L)
    fun filamentTerrainRendererTrimMemoryClearsCompositionBuffersOnAllTiers() {
        val unsafe = unsafeInstance()
        val terrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        val sliceCache = TerrainPbrSliceCache(dim = 256, maxEntries = 4)
        val uploader = TerrainPbrArrayUploader<Texture>(
            dim = 256,
            supportsRgba8Mipmaps = true,
            supportsSrgb8A8Mipmaps = true,
            createTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            createSrgbTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = {},
        )
        val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
        val dummyMaterialInstance = unsafe.allocateInstance(MaterialInstance::class.java) as MaterialInstance
        val uploadBuffers = TerrainCompositionUploadBuffers()
        setField(terrain, "pbrState", TerrainPbrLayerState())
        setField(terrain, "currentDeviceTier", DeviceTier.CONSTRAINED)
        setField(terrain, "pbrArrayDimension", 256)
        setField(terrain, "sliceCache", sliceCache)
        setField(terrain, "pbrArrayUploader", uploader)
        setField(
            terrain,
            "materialOwnership",
            TerrainMaterialOwnership(true, dummyMaterialInstance) { dummyMaterialInstance },
        )
        setField(terrain, "textureDestroyer", FilamentTextureDestroyer(engine = dummyEngine))
        setField(terrain, "secondaryTrimCooldown", TerrainSecondaryTrimCooldown())
        setField(terrain, "compositionUploadBuffers", uploadBuffers)

        val valuesField = TerrainRenderer::class.java.getDeclaredField("compositionValues").apply { isAccessible = true }
        val bytesField = TerrainRenderer::class.java.getDeclaredField("compositionBytes").apply { isAccessible = true }
        val sampleCount = Heightmap.SIZE * Heightmap.SIZE

        try {
            for (tier in listOf(MemoryTrimTier.MODERATE, MemoryTrimTier.NORMAL, MemoryTrimTier.AGGRESSIVE)) {
                setField(terrain, "compositionValues", FloatArray(sampleCount))
                setField(terrain, "compositionBytes", ByteArray(sampleCount))
                val _ = uploadBuffers.nextBuffer(sampleCount)
                assertNotNull("Seeded compositionValues before $tier", valuesField.get(terrain))
                assertNotNull("Seeded compositionBytes before $tier", bytesField.get(terrain))
                assertTrue("Seeded compositionUploadBuffers before $tier", uploadBuffers.hasAllocatedBuffers)

                terrain.trimMemory(tier, nowNanos = 1_000_000_000L)

                assertNull("trimMemory($tier) must clear compositionValues", valuesField.get(terrain))
                assertNull("trimMemory($tier) must clear compositionBytes", bytesField.get(terrain))
                assertFalse("trimMemory($tier) must clear compositionUploadBuffers", uploadBuffers.hasAllocatedBuffers)
            }
        } finally {
            sliceCache.clear()
        }
    }

    @Test
    fun worldRendererAndGlesWorldRendererMemoryResidencySnapshotsIncludeTerrainAndWaterBytesBeforeAndAfterTrim() {
        val unsafe = unsafeInstance()

        // --- Filament WorldRenderer.memoryResidencySnapshot() ---
        val filamentRenderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val terrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        val terrainUploader = TerrainPbrArrayUploader<Texture>(
            dim = 256,
            supportsRgba8Mipmaps = true,
            supportsSrgb8A8Mipmaps = true,
            createTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            createSrgbTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = {},
        )
        val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
        val dummyMaterialInstance = unsafe.allocateInstance(MaterialInstance::class.java) as MaterialInstance
        val terrainDestroyer = FilamentTextureDestroyer(engine = dummyEngine)
        setField(terrain, "pbrState", TerrainPbrLayerState())
        setField(terrain, "currentDeviceTier", DeviceTier.CONSTRAINED)
        setField(terrain, "pbrArrayDimension", 256)
        setField(terrain, "sliceCache", TerrainPbrSliceCache(dim = 256, maxEntries = 4))
        setField(terrain, "uploadedSliceIds", HashSet<UUID>(8))
        setField(terrain, "pbrArrayUploader", terrainUploader)
        setField(
            terrain,
            "materialOwnership",
            TerrainMaterialOwnership(true, dummyMaterialInstance) { dummyMaterialInstance },
        )
        setField(terrain, "textureDestroyer", terrainDestroyer)
        setField(terrain, "secondaryTrimCooldown", TerrainSecondaryTrimCooldown())

        val slice256 = ByteArray(256 * 256 * 4)
        terrainUploader.uploadDetailSlice(0, slice256)
        terrainUploader.uploadNormalSlice(0, slice256)
        terrainUploader.uploadMrSlice(0, slice256)
        terrainUploader.uploadEmissiveSlice(0, slice256)

        val gpuTextures = unsafe.allocateInstance(GpuTextures::class.java) as GpuTextures
        val coordinator = unsafe.allocateInstance(SharedTextureCacheCoordinator::class.java)
        val lru = KeyedTextureLruTracker<Any>()
        lru.recordInsert("seed-tex", 1_000_000L)
        setField(coordinator, "lru", lru)
        setField(coordinator, "mediaBytesUsed", 0L)
        setField(gpuTextures, "coordinator", coordinator)

        setField(filamentRenderer, "destroyed", false)
        setField(filamentRenderer, "gpuTextures", gpuTextures)
        setField(filamentRenderer, "splitSpecularGpuCacheLazy", lazy(LazyThreadSafetyMode.NONE) { error("unused") })
        setField(
            filamentRenderer,
            "splitTransmissionThicknessGpuCacheLazy",
            lazy(LazyThreadSafetyMode.NONE) { error("unused") },
        )
        setField(
            filamentRenderer,
            "splitClearcoatGpuCacheLazy",
            lazy(LazyThreadSafetyMode.NONE) { error("unused") },
        )
        setField(
            filamentRenderer,
            "splitSheenGpuCacheLazy",
            lazy(LazyThreadSafetyMode.NONE) { error("unused") },
        )
        setField(filamentRenderer, "terrain", terrain)
        setField(filamentRenderer, "primCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "foliageCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "meshCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "riggedMeshCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "sculptCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "ownedDrawnGeometryTracker", OwnedDrawnGeometryTracker())
        setField(filamentRenderer, "pendingTrim", PendingTrimSignal())
        setField(filamentRenderer, "drawn", HashMap<Int, Any>())

        val filamentBefore = filamentRenderer.memoryResidencySnapshot()
        assertEquals(1_000_000L + 5_592_384L, filamentBefore.gpuTextureBytes)

        terrain.trimMemory(MemoryTrimTier.NORMAL, nowNanos = 1_000_000_000L)
        val filamentAfterNormal = filamentRenderer.memoryResidencySnapshot()
        assertEquals(1_000_000L + (5_592_384L / 4L), filamentAfterNormal.gpuTextureBytes)

        terrain.trimMemory(MemoryTrimTier.AGGRESSIVE, nowNanos = 2_000_000_000L)
        val filamentAfterAggressive = filamentRenderer.memoryResidencySnapshot()
        assertEquals(1_000_000L, filamentAfterAggressive.gpuTextureBytes)

        // --- OpenGL ES GlesWorldRenderer.memoryResidencySnapshot() ---
        val glesHarness = createGlesCacheHarness()
        val glOps = FakeTerrainArrayGlOps()
        try {
            val envPasses = GlesEnvironmentPasses(
                textures = glesHarness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
                maxTerrainArrayDimension = TERRAIN_PBR_ARRAY_DIMENSION_CONSTRAINED,
            )
            val (info, materials) = pbrTerrainFixture(glesHarness.pool)
            envPasses.updateTerrain(
                h = Heightmap(),
                info = info,
                gridX = 1000,
                gridY = 1000,
                nowNanos = 1_000_000_000L,
                requestMaterial = {},
                peekMaterial = { materials[it] },
                pbrEnabled = true,
            )
            envPasses.seedWaterTerrainHeightTextureForTest(555)

            val glesRenderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
            setField(glesRenderer, "destroyed", false)
            setField(glesRenderer, "textures", glesHarness.cache)
            setField(glesRenderer, "legacyBumpCache", GlesLegacyBumpCache())
            setField(glesRenderer, "splitSpecularGpuCache", GlesSplitSpecularCache())
            setField(glesRenderer, "skyIblManager", null)
            setField(glesRenderer, "envPasses", envPasses)
            setField(glesRenderer, "primCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
            setField(glesRenderer, "foliageCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
            setField(glesRenderer, "meshCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
            setField(glesRenderer, "riggedMeshCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
            setField(glesRenderer, "sculptCache", BoundedGpuGeometryCache<Any, GlesMeshBuffer>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
            setField(glesRenderer, "ownedDrawnGeometryTracker", GlesOwnedGeometryTracker())
            setField(glesRenderer, "waterPrimRenderer", GlesWaterPrimRenderer())
            setField(glesRenderer, "parcelOverlayRenderer", GlesParcelOverlayRenderer())
            setField(glesRenderer, "hudPass", null)
            setField(glesRenderer, "postBloomPass", null)
            setField(glesRenderer, "waterReflectionPass", null)
            setField(glesRenderer, "localProbeCapturePass", null)
            setField(glesRenderer, "planarMirrorPass", null)
            setField(glesRenderer, "pendingTrim", PendingTrimSignal())
            setField(glesRenderer, "drawn", HashMap<Int, GlesDrawnObject>())

            val glesBefore = glesRenderer.memoryResidencySnapshot()
            assertEquals(5_592_384L + 4_096L, glesBefore.gpuTextureBytes)

            envPasses.trimTerrainMemory(MemoryTrimTier.NORMAL)
            val glesAfterNormal = glesRenderer.memoryResidencySnapshot()
            assertEquals((5_592_384L / 4L) + 4_096L, glesAfterNormal.gpuTextureBytes)

            envPasses.trimTerrainMemory(MemoryTrimTier.AGGRESSIVE)
            val glesAfterAggressive = glesRenderer.memoryResidencySnapshot()
            assertEquals(0L, glesAfterAggressive.gpuTextureBytes)
        } finally {
            glesHarness.close()
        }
    }

    @Test
    fun filamentMemoryResidencySnapshotIncludesMediaAndSubsystemsAndMatchesWorldStatsAndBreakdown() {
        val unsafe = unsafeInstance()
        val filamentRenderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val terrain = unsafe.allocateInstance(TerrainRenderer::class.java) as TerrainRenderer
        val terrainUploader = TerrainPbrArrayUploader<Texture>(
            dim = 256,
            supportsRgba8Mipmaps = true,
            supportsSrgb8A8Mipmaps = true,
            createTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            createSrgbTexture = { _, _ -> unsafe.allocateInstance(Texture::class.java) as Texture },
            bindTexture = { _, _ -> },
            uploadSlice = { _, _, _, _, _, _, _, cb -> cb.run() },
            generateMipmaps = {},
            destroyTexture = {},
        )
        val dummyEngine = unsafe.allocateInstance(Engine::class.java) as Engine
        val dummyMaterialInstance = unsafe.allocateInstance(MaterialInstance::class.java) as MaterialInstance
        val dummyVb = unsafe.allocateInstance(VertexBuffer::class.java) as VertexBuffer
        val dummyIb = unsafe.allocateInstance(IndexBuffer::class.java) as IndexBuffer
        val terrainDestroyer = FilamentTextureDestroyer(engine = dummyEngine)
        val terrainChunkFace = GpuFace(
            vb = dummyVb,
            ib = dummyIb,
            indexOffset = 0,
            indexCount = 600,
            vertexCount = 300,
            bounds = Box(0f, 0f, 0f, 16f, 16f, 4f),
            faceIndex = 0,
        )
        val chunkFaces = arrayOfNulls<GpuFace>(TerrainChunkGrid.CHUNK_COUNT)
        chunkFaces[0] = terrainChunkFace
        setField(terrain, "chunkFaces", chunkFaces)
        setField(terrain, "pbrState", TerrainPbrLayerState())
        setField(terrain, "currentDeviceTier", DeviceTier.CONSTRAINED)
        setField(terrain, "pbrArrayDimension", 256)
        setField(terrain, "sliceCache", TerrainPbrSliceCache(dim = 256, maxEntries = 4))
        setField(terrain, "uploadedSliceIds", HashSet<UUID>(8))
        setField(terrain, "pbrArrayUploader", terrainUploader)
        setField(
            terrain,
            "materialOwnership",
            TerrainMaterialOwnership(true, dummyMaterialInstance) { dummyMaterialInstance },
        )
        setField(terrain, "textureDestroyer", terrainDestroyer)
        setField(terrain, "secondaryTrimCooldown", TerrainSecondaryTrimCooldown())

        val slice256 = ByteArray(256 * 256 * 4)
        terrainUploader.uploadDetailSlice(0, slice256)
        terrainUploader.uploadNormalSlice(0, slice256)
        terrainUploader.uploadMrSlice(0, slice256)
        terrainUploader.uploadEmissiveSlice(0, slice256)

        // Seed GpuTextures with both cached diffuse textures and media textures.
        val gpuTextures = unsafe.allocateInstance(GpuTextures::class.java) as GpuTextures
        val coordinator = unsafe.allocateInstance(SharedTextureCacheCoordinator::class.java)
        val lru = KeyedTextureLruTracker<Any>()
        lru.recordInsert("seed-tex", 2_000_000L)
        lru.recordInsert("media-tex", 1_500_000L)
        setField(coordinator, "lru", lru)
        setField(coordinator, "mediaBytesUsed", 1_500_000L)
        setField(coordinator, "evictedTextureCount", java.util.concurrent.atomic.AtomicLong(0L))
        setField(coordinator, "evictedTextureBytes", java.util.concurrent.atomic.AtomicLong(0L))
        setField(gpuTextures, "coordinator", coordinator)
        assertEquals(2_000_000L, gpuTextures.textureBytesUsed)
        assertEquals(1_500_000L, gpuTextures.mediaTextureBytesUsed)

        // Seed legacy bump cache, reflections sky cubemap, environment renderer, parcel overlay, HUD, and post-pass.
        val legacyBumpCache = unsafe.allocateInstance(FilamentLegacyBumpCache::class.java) as FilamentLegacyBumpCache
        setField(legacyBumpCache, "estimatedGpuBytes", 65_536L)
        val reflections = unsafe.allocateInstance(ReflectionsManager::class.java) as ReflectionsManager
        val skyCubemapBytes = ReflectionsManager.estimateCubemapGpuBytes(size = 64, levels = 7)
        setField(reflections, "activeTextureBytes", skyCubemapBytes)
        setField(reflections, "retiredTextureBytes", 0L)

        val envRenderer = unsafe.allocateInstance(EnvironmentRenderer::class.java) as EnvironmentRenderer
        val rippleField = unsafe.allocateInstance(WaterRippleGpuField::class.java) as WaterRippleGpuField
        val rippleController = WaterRippleFieldController<String>(
            createTexture = { "ripple-tex" },
            uploadTexture = { _, _, _, onComplete -> onComplete.run() },
            retireTextureDeferred = {},
            destroyTextureImmediately = {},
        )
        setField(rippleController, "texture", "ripple-tex")
        setField(rippleController, "allocatedGridSize", 32)
        setField(rippleField, "controller", rippleController)
        val waterMeshState = RegionWaterMeshTierState<Any>(DeviceTier.CONSTRAINED)
        setField(envRenderer, "rippleField", rippleField)
        setField(envRenderer, "waterMeshState", waterMeshState)
        setField(envRenderer, "skyGeometryBytes", 16_384L)
        setField(envRenderer, "cloudGeometryBytes", 8_192L)
        setField(envRenderer, "starGeometryBytes", 4_096L)
        setField(envRenderer, "auroraSkyGeometryBytes", 0L)
        setField(envRenderer, "godRaysGeometryBytes", 0L)

        val parcelFace = GpuFace(
            vb = dummyVb,
            ib = dummyIb,
            indexOffset = 0,
            indexCount = 120,
            vertexCount = 60,
            bounds = Box(0f, 0f, 0f, 8f, 8f, 2f),
            faceIndex = 0,
        )
        val parcelFaces = arrayListOf(parcelFace)

        val hudRenderer = unsafe.allocateInstance(HudRenderer::class.java) as HudRenderer
        setField(hudRenderer, "estimatedGeometryBytes", 12_288L)

        val sceneDepthPass = unsafe.allocateInstance(SceneDepthPass::class.java) as SceneDepthPass
        val depthTargetState = SceneDepthTargetState<String, String, String>()
        setField(depthTargetState, "renderTarget", "rt")
        setField(depthTargetState, "targetWidth", 640)
        setField(depthTargetState, "targetHeight", 360)
        setField(depthTargetState, "fallbackColor", null)
        setField(sceneDepthPass, "targetState", depthTargetState)

        val frameTelemetry = FramePacingTelemetry()
        val diagnosticsDelegate = WorldRendererDiagnosticsDelegate(filamentRenderer)

        setField(filamentRenderer, "destroyed", false)
        setField(filamentRenderer, "gpuTextures", gpuTextures)
        setField(filamentRenderer, "legacyBumpCacheLazy", lazyOf(legacyBumpCache))
        setField(filamentRenderer, "reflections", reflections)
        setField(filamentRenderer, "environmentRenderer", envRenderer)
        setField(filamentRenderer, "splitSpecularGpuCacheLazy", lazy(LazyThreadSafetyMode.NONE) { error("unused") })
        setField(
            filamentRenderer,
            "splitTransmissionThicknessGpuCacheLazy",
            lazy(LazyThreadSafetyMode.NONE) { error("unused") },
        )
        setField(
            filamentRenderer,
            "splitClearcoatGpuCacheLazy",
            lazy(LazyThreadSafetyMode.NONE) { error("unused") },
        )
        setField(
            filamentRenderer,
            "splitSheenGpuCacheLazy",
            lazy(LazyThreadSafetyMode.NONE) { error("unused") },
        )
        setField(filamentRenderer, "terrain", terrain)
        setField(filamentRenderer, "primCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "foliageCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "meshCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "riggedMeshCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "sculptCache", BoundedGpuGeometryCache<Any, GpuFace>(16, 1024L * 1024L) { it.estimatedGpuBytes() })
        setField(filamentRenderer, "ownedDrawnGeometryTracker", OwnedDrawnGeometryTracker())
        setField(filamentRenderer, "parcelOverlayFaces", parcelFaces)
        setField(filamentRenderer, "hudRenderer", hudRenderer)
        setField(filamentRenderer, "sceneDepthPass", sceneDepthPass)
        setField(filamentRenderer, "frameTelemetry", frameTelemetry)
        setField(filamentRenderer, "skipFrameStats", FilamentSkipFrameStatsTracker())
        setField(filamentRenderer, "stats", WorldStats())
        setField(filamentRenderer, "pendingTrim", PendingTrimSignal())
        setField(filamentRenderer, "drawn", HashMap<Int, Any>())
        setField(filamentRenderer, "_diagnosticsDelegate", diagnosticsDelegate)

        val expectedTextureBytes =
            2_000_000L + // cachedTextureBytes
                1_500_000L + // mediaTextureBytesUsed
                65_536L + // legacyBumpTextureBytes
                skyCubemapBytes + // skyIblTextureBytes
                5_592_384L + // terrain PBR arrays
                4_096L // 32x32 RGBA8 water ripple field
        val expectedGeometryBytes =
            terrainChunkFace.estimatedGpuBytes() +
                (16_384L + 8_192L + 4_096L) +
                parcelFace.estimatedGpuBytes() +
                12_288L
        val expectedPassBufferBytes = 640L * 360L * 4L

        val breakdown = filamentRenderer.computeGpuMemoryBreakdown()
        assertSame(filamentRenderer.gpuMemoryBreakdown, breakdown)
        assertEquals(expectedTextureBytes, breakdown.textureBytes)
        assertEquals(expectedGeometryBytes, breakdown.geometryBytes)
        assertEquals(expectedPassBufferBytes, breakdown.passBufferBytes)

        val residency = filamentRenderer.memoryResidencySnapshot()
        assertEquals(breakdown.textureBytes, residency.gpuTextureBytes)
        assertEquals(breakdown.geometryBytes, residency.gpuGeometryBytes)
        assertEquals(breakdown.textureBytes, filamentRenderer.totalTrackedGpuTextureBytes())
        assertEquals(breakdown.geometryBytes, filamentRenderer.totalTrackedGeometryBytes())
        assertEquals(breakdown.passBufferBytes, filamentRenderer.estimateShadowAndPassBufferBytes())

        // refreshGpuMemoryStatsAfterTrim() populates WorldStats from the exact same breakdown.
        diagnosticsDelegate.refreshGpuMemoryStatsAfterTrim()
        val statsBefore = filamentRenderer.stats
        assertEquals(FramePacingTelemetry.bytesToMb(residency.gpuTextureBytes), statsBefore.textureMemoryMb)
        assertEquals(FramePacingTelemetry.bytesToMb(residency.gpuGeometryBytes), statsBefore.geometryMemoryMb)
        assertEquals(FramePacingTelemetry.bytesToMb(expectedPassBufferBytes), statsBefore.shadowBufferMemoryMb)
        assertEquals(FramePacingTelemetry.bytesToMb(breakdown.totalBytes), statsBefore.trackedGpuMemoryMb)

        // Simulate aggressive trim releasing terrain arrays and media textures; verify residency & WorldStats stay aligned.
        terrain.trimMemory(MemoryTrimTier.AGGRESSIVE, nowNanos = 3_000_000_000L)
        lru.remove("media-tex")
        setField(coordinator, "mediaBytesUsed", 0L)
        setField(depthTargetState, "renderTarget", null)
        setField(depthTargetState, "targetWidth", 0)
        setField(depthTargetState, "targetHeight", 0)

        val residencyAfter = filamentRenderer.memoryResidencySnapshot()
        val breakdownAfter = filamentRenderer.computeGpuMemoryBreakdown()
        assertEquals(expectedTextureBytes - 5_592_384L - 1_500_000L, residencyAfter.gpuTextureBytes)
        assertEquals(breakdownAfter.textureBytes, residencyAfter.gpuTextureBytes)
        assertEquals(breakdownAfter.geometryBytes, residencyAfter.gpuGeometryBytes)
        assertEquals(0L, breakdownAfter.passBufferBytes)

        diagnosticsDelegate.refreshGpuMemoryStatsAfterTrim()
        val statsAfter = filamentRenderer.stats
        assertEquals(FramePacingTelemetry.bytesToMb(residencyAfter.gpuTextureBytes), statsAfter.textureMemoryMb)
        assertEquals(FramePacingTelemetry.bytesToMb(residencyAfter.gpuGeometryBytes), statsAfter.geometryMemoryMb)
        assertEquals(0, statsAfter.shadowBufferMemoryMb)
        assertEquals(FramePacingTelemetry.bytesToMb(breakdownAfter.totalBytes), statsAfter.trackedGpuMemoryMb)
    }

    @Test
    fun sharedGpuMemoryBreakdownClampsNegativeInputsAndReusesInstanceZeroAllocation() {
        val reused = GpuMemoryBreakdown()
        val result = GpuMemoryBreakdown.populate(
            out = reused,
            cachedTextureBytes = -100L,
            mediaTextureBytes = 512L,
            legacyBumpTextureBytes = -50L,
            skyIblTextureBytes = 1_024L,
            splitSpecularTextureBytes = -1L,
            splitTransmissionThicknessTextureBytes = 256L,
            environmentTextureBytes = -20L,
            sharedGeometryCacheBytes = -5L,
            ownedDrawnGeometryBytes = 2_048L,
            environmentGeometryBytes = -10L,
            waterPrimGeometryBytes = 128L,
            parcelOverlayGeometryBytes = -3L,
            hudGeometryBytes = 64L,
            postPassGeometryBytes = -1L,
            shadowTargetBytes = -40L,
            postTargetBytes = 0L,
            waterReflectionTargetBytes = 4_096L,
            localProbeTargetBytes = -8L,
            planarMirrorTargetBytes = -2L,
            refractionTargetBytes = 2_048L,
            sceneDepthTargetBytes = -16L,
            projectorGoboAtlasTargetBytes = -32L,
        )
        assertSame(reused, result)
        assertEquals(512L + 1_024L + 256L, result.textureBytes)
        assertEquals(2_048L + 128L + 64L, result.geometryBytes)
        assertEquals(4_096L + 2_048L, result.passBufferBytes)
        assertEquals(result.textureBytes + result.geometryBytes + result.passBufferBytes, result.totalBytes)
    }

    @Test
    fun filamentGpuMemoryAccountingReportsExactProjectorShadowAndGoboAtlasBytes() {
        val unsafe = unsafeInstance()
        val renderer = unsafe.allocateInstance(WorldRenderer::class.java) as WorldRenderer
        val shadowPass = unsafe.allocateInstance(ProjectorShadowPass::class.java) as ProjectorShadowPass
        val goboPass = unsafe.allocateInstance(ProjectorGoboAtlasPass::class.java) as ProjectorGoboAtlasPass
        val pingPong = ProjectorShadowPingPong<String, String, String>()
        val breakdown = GpuMemoryBreakdown()
        setField(shadowPass, "pingPong", pingPong)
        setField(renderer, "projectorShadowPass", shadowPass)
        setField(renderer, "projectorGoboAtlasPass", goboPass)
        setField(renderer, "stats", WorldStats(sunShadowsActive = false))

        // Unallocated: both passes contribute 0 bytes.
        assertEquals(0L, renderer.estimateFilamentShadowTargetBytes())
        assertEquals(0L, renderer.computeGpuMemoryBreakdown(breakdown).passBufferBytes)

        // Allocate gobo atlas -> exact 2,793,472 bytes reported in passBufferBytes.
        val passResourcesClass = Class.forName("app.linkpoint.viewer.world.ProjectorGoboAtlasPass\$PassResources")
        val fakeGoboResources = unsafe.allocateInstance(passResourcesClass)
        setField(goboPass, "resources", fakeGoboResources)
        assertEquals(ProjectorGoboAtlas.ATLAS_ALLOCATED_BYTES, renderer.computeGpuMemoryBreakdown(breakdown).passBufferBytes)

        // Verify exact dynamic shadow target bytes across 256px, 512px, and 1024px (with and without R8 fallback).
        val cases = listOf(
            Triple(256, 1_048_576L, 1_179_648L),
            Triple(512, 4_194_304L, 4_718_592L),
            Triple(1024, 16_777_216L, 18_874_368L),
        )
        for ((slotSize, expectedDepthOnly, expectedWithR8) in cases) {
            val _ = pingPong.ensureAllocated(
                slotSize = slotSize,
                createDepthTexture = { "depth_$slotSize" },
                createFallbackColorTexture = { throw AssertionError("Unexpected fallback") },
                buildDepthOnlyTarget = { d -> "rt_$d" },
                buildColorDepthTarget = { _, _ -> throw AssertionError("Unexpected fallback") },
                destroyDepthTexture = {},
                destroyColorTexture = {},
                destroyRenderTarget = {},
            )
            assertEquals(expectedDepthOnly, renderer.estimateFilamentShadowTargetBytes())
            assertEquals(
                expectedDepthOnly + ProjectorGoboAtlas.ATLAS_ALLOCATED_BYTES,
                renderer.computeGpuMemoryBreakdown(breakdown).passBufferBytes,
            )
            pingPong.destroy(destroyRenderTarget = {}, destroyDepthTexture = {}, destroyColorTexture = {})

            val _ = pingPong.ensureAllocated(
                slotSize = slotSize,
                createDepthTexture = { "depth_$slotSize" },
                createFallbackColorTexture = { "r8_$slotSize" },
                buildDepthOnlyTarget = { throw IllegalStateException("depth-only unsupported") },
                buildColorDepthTarget = { c, d -> "rt_${c}_$d" },
                destroyDepthTexture = {},
                destroyColorTexture = {},
                destroyRenderTarget = {},
            )
            assertEquals(expectedWithR8, renderer.estimateFilamentShadowTargetBytes())
            assertEquals(
                expectedWithR8 + ProjectorGoboAtlas.ATLAS_ALLOCATED_BYTES,
                renderer.computeGpuMemoryBreakdown(breakdown).passBufferBytes,
            )
            pingPong.destroy(destroyRenderTarget = {}, destroyDepthTexture = {}, destroyColorTexture = {})
        }

        // Release gobo atlas -> passBufferBytes drops back to 0.
        setField(goboPass, "resources", null)
        assertEquals(0L, renderer.estimateFilamentShadowTargetBytes())
        assertEquals(0L, renderer.computeGpuMemoryBreakdown(breakdown).passBufferBytes)
    }

    @Test(timeout = 15_000L)
    fun glesEnvironmentPassesTracksNeighborTerrainChunksAndCompositionTexturesAndZeroesOnTeardown() {
        val unsafe = unsafeInstance()

        // Uninitialized Unsafe GlesEnvironmentPasses must be null-safe and report 0 bytes.
        val uninitEnv = unsafe.allocateInstance(GlesEnvironmentPasses::class.java) as GlesEnvironmentPasses
        assertEquals(0L, uninitEnv.estimatedGeometryBytes)
        assertEquals(0L, uninitEnv.estimatedGpuTextureBytes)

        val harness = createGlesCacheHarness()
        val glOps = FakeTerrainArrayGlOps()
        try {
            val env = GlesEnvironmentPasses(
                textures = harness.cache,
                isEs3 = true,
                deviceTier = DeviceTier.STANDARD,
                terrainArrayGlOps = glOps,
            )

            // Unallocated handles must contribute 0 even when sizes are non-zero.
            env.terrainCompTex = 0
            env.terrainCompTexSize = Heightmap.SIZE
            assertEquals(0L, env.estimatedGpuTextureBytes)

            // Root GL_LUMINANCE composition texture (1 Bpp): 256 * 256 = 65,536 bytes.
            env.terrainCompTex = 101
            val rootCompBytes = Heightmap.SIZE.toLong() * Heightmap.SIZE.toLong()
            assertEquals(65_536L, rootCompBytes)
            assertEquals(rootCompBytes, env.estimatedGpuTextureBytes)

            // Root terrain chunk buffer.
            val rootChunk = GlesMeshBuffer(
                vbo = 1,
                ibo = 2,
                indexCount = 1536,
                indexType = GLES20.GL_UNSIGNED_SHORT,
                vertexCount = 289,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3(16f, 16f, 0f),
                boundsHalfExtents = Vec3(16f, 16f, 4f),
            )
            env.terrainChunkUpdater.chunkSlots[0] = rootChunk

            // Two neighbor terrains: one with allocated GL_LUMINANCE compTex (1 Bpp = 65,536 bytes)
            // and 2 chunks; one with unallocated compTex (handle 0) and 1 chunk.
            val noOpSink = object : GlesTerrainChunkSink<GlesMeshBuffer> {
                override fun chunkVertexCount(chunk: GlesMeshBuffer): Int = chunk.vertexCount
                override fun chunkIndexCount(chunk: GlesMeshBuffer): Int = chunk.indexCount
                override fun updateChunkVertices(
                    chunk: GlesMeshBuffer,
                    face: app.linkpoint.core.scene.MeshFace,
                ): Boolean = true
                override fun uploadChunk(face: app.linkpoint.core.scene.MeshFace): GlesMeshBuffer? = null
                override fun destroyChunk(chunk: GlesMeshBuffer) = Unit
                override fun uploadComposition(
                    size: Int,
                    bytes: ByteArray,
                    rect: TerrainComposition.DirtyRect,
                    fullUpload: Boolean,
                ): Boolean = true
            }
            val n1Updater = GlesTerrainChunkUpdater(sink = noOpSink)
            val n1ChunkA = GlesMeshBuffer(
                vbo = 3,
                ibo = 4,
                indexCount = 1536,
                indexType = GLES20.GL_UNSIGNED_SHORT,
                vertexCount = 289,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3(0f, 0f, 0f),
                boundsHalfExtents = Vec3(16f, 16f, 4f),
            )
            val n1ChunkB = GlesMeshBuffer(
                vbo = 5,
                ibo = 6,
                indexCount = 1536,
                indexType = GLES20.GL_UNSIGNED_SHORT,
                vertexCount = 289,
                faceIndex = 1,
                isRigged = false,
                boundsCenter = Vec3(32f, 0f, 0f),
                boundsHalfExtents = Vec3(16f, 16f, 4f),
            )
            n1Updater.chunkSlots[0] = n1ChunkA
            n1Updater.chunkSlots[1] = n1ChunkB
            val neighbor1 = GlesNeighborTerrain(
                updater = n1Updater,
                compTex = 201,
                compTexSize = Heightmap.SIZE,
            )

            val n2Updater = GlesTerrainChunkUpdater(sink = noOpSink)
            val n2Chunk = GlesMeshBuffer(
                vbo = 7,
                ibo = 8,
                indexCount = 1536,
                indexType = GLES20.GL_UNSIGNED_SHORT,
                vertexCount = 289,
                faceIndex = 0,
                isRigged = false,
                boundsCenter = Vec3(0f, 0f, 0f),
                boundsHalfExtents = Vec3(16f, 16f, 4f),
            )
            n2Updater.chunkSlots[0] = n2Chunk
            val neighbor2 = GlesNeighborTerrain(
                updater = n2Updater,
                compTex = 0,
                compTexSize = Heightmap.SIZE,
            )

            env.neighborTerrains[1L] = neighbor1
            env.neighborTerrains[2L] = neighbor2

            val neighbor1CompBytes = Heightmap.SIZE.toLong() * Heightmap.SIZE.toLong()
            assertEquals(65_536L, neighbor1CompBytes)
            val expectedTexBytes = rootCompBytes + neighbor1CompBytes
            val expectedGeomBytes =
                rootChunk.estimatedGpuBytes() +
                    n1ChunkA.estimatedGpuBytes() +
                    n1ChunkB.estimatedGpuBytes() +
                    n2Chunk.estimatedGpuBytes()

            assertEquals(expectedTexBytes, env.estimatedGpuTextureBytes)
            assertEquals(expectedGeomBytes, env.estimatedGeometryBytes)

            // Verify GlesWorldRenderer.computeGpuMemoryBreakdown reflects these totals.
            val glesRenderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
            setField(glesRenderer, "envPasses", env)
            val breakdown = GpuMemoryBreakdown()
            val populated = glesRenderer.computeGpuMemoryBreakdown(breakdown)
            assertEquals(expectedTexBytes, populated.textureBytes)
            assertEquals(expectedGeomBytes, populated.geometryBytes)

            // Context loss zeroes root composition texture, neighbor composition textures, and all terrain chunks.
            env.handleContextLost()
            assertEquals(0L, env.estimatedGpuTextureBytes)
            assertEquals(0L, env.estimatedGeometryBytes)
            val afterContextLost = glesRenderer.computeGpuMemoryBreakdown(breakdown)
            assertEquals(0L, afterContextLost.textureBytes)
            assertEquals(0L, afterContextLost.geometryBytes)

            // Re-seed and verify region change clears neighbor terrains while keeping root composition texture,
            // and destroy() zeroes root composition texture as well.
            env.terrainCompTex = 102
            env.terrainCompTexSize = Heightmap.SIZE
            n1Updater.chunkSlots[0] = n1ChunkA
            neighbor1.compTex = 202
            neighbor1.compTexSize = Heightmap.SIZE
            env.neighborTerrains[1L] = neighbor1
            assertEquals(rootCompBytes + neighbor1CompBytes, env.estimatedGpuTextureBytes)
            assertEquals(n1ChunkA.estimatedGpuBytes(), env.estimatedGeometryBytes)

            env.resetTerrainForRegionChange()
            assertEquals(rootCompBytes, env.estimatedGpuTextureBytes)
            assertEquals(0L, env.estimatedGeometryBytes)

            env.destroy()
            assertEquals(0L, env.estimatedGpuTextureBytes)
            assertEquals(0L, env.estimatedGeometryBytes)
        } finally {
            harness.close()
        }
    }

    @Test
    fun glesEnvironmentPassesEstimatedGpuTextureBytesIncludesWaterRippleFieldAndIsNullSafe() {
        val unsafeField = Unsafe::class.java.getDeclaredField("theUnsafe").apply { isAccessible = true }
        val unsafe = unsafeField.get(null) as Unsafe

        fun setField(target: Any, name: String, value: Any?) {
            target.javaClass.getDeclaredField(name).apply {
                isAccessible = true
                set(target, value)
            }
        }

        // Unsafe-allocated fixture with null waterRippleField stays null-safe.
        val uninitializedEnv = unsafe.allocateInstance(GlesEnvironmentPasses::class.java) as GlesEnvironmentPasses
        assertEquals(0L, uninitializedEnv.estimatedGpuTextureBytes)

        val harness = createGlesCacheHarness()
        try {
            val env = GlesEnvironmentPasses(isEs3 = true, textures = harness.cache)
            assertEquals(0L, env.estimatedGpuTextureBytes)

            val rippleGlOps = object : GlesWaterRippleGlOps {
                private var nextId = 500
                override fun createTexture(dim: Int, initialRgba: ByteBuffer): Int = nextId++
                override fun uploadSubImage(textureId: Int, dim: Int, rgba: ByteBuffer) = Unit
                override fun deleteTexture(textureId: Int) = Unit
            }
            val rippleField = GlesWaterRippleField(glOps = rippleGlOps)
            setField(env, "waterRippleField", rippleField)

            val _ = rippleField.update(
                avatarX = 128f,
                avatarY = 128f,
                avatarZ = 19.5f,
                waterHeight = 20f,
                dtSeconds = 1f / 60f,
                config = WaterRippleTierConfig.STANDARD,
            )
            val expectedRippleBytes =
                WaterRippleTierConfig.STANDARD.gridSize.toLong() *
                    WaterRippleTierConfig.STANDARD.gridSize.toLong() * 4L
            assertEquals(expectedRippleBytes, rippleField.allocatedBytes)
            assertEquals(expectedRippleBytes, env.estimatedGpuTextureBytes)

            val glesRenderer = unsafe.allocateInstance(GlesWorldRenderer::class.java) as GlesWorldRenderer
            setField(glesRenderer, "envPasses", env)
            val breakdown = glesRenderer.computeGpuMemoryBreakdown(GpuMemoryBreakdown())
            assertEquals(expectedRippleBytes, breakdown.textureBytes)
            assertEquals(expectedRippleBytes, breakdown.totalBytes)

            env.handleContextLost()
            assertEquals(0L, rippleField.allocatedBytes)
            assertEquals(0L, env.estimatedGpuTextureBytes)
        } finally {
            harness.close()
        }
    }
}
