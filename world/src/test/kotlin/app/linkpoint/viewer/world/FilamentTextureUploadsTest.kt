package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.TestTimeoutRule
import app.linkpoint.core.cache.AssetCacheManager
import app.linkpoint.core.image.J2kEncoder
import app.linkpoint.core.image.TextureBlockCompressor
import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TextureEviction
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.GltfMaterial
import app.linkpoint.core.scene.LegacyMaterial
import app.linkpoint.core.scene.LegacySurfaceMaterial
import app.linkpoint.core.scene.PCode
import app.linkpoint.core.scene.SimObject
import app.linkpoint.core.scene.TextureEntry
import app.linkpoint.core.scene.TextureSlot
import app.linkpoint.viewer.data.OutfitAppearanceSnapshot
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicInteger

class FilamentTextureUploadsTest {
    @get:Rule
    val timeoutRule: TestTimeoutRule = TestTimeoutRule.fromSystemProperty()

    @get:Rule
    val tempFolder: TemporaryFolder = TemporaryFolder()

    @Test
    fun compressedPixelBufferDescriptorPreservesFormatSizeAndCallback() {
        val payload = ByteBuffer.allocateDirect(256).order(ByteOrder.nativeOrder())
        val callbackCount = AtomicInteger(0)
        val executorCount = AtomicInteger(0)
        val executor = Executor { runnable ->
            val _ = executorCount.incrementAndGet()
            runnable.run()
        }
        val callback = Runnable {
            val _ = callbackCount.incrementAndGet()
        }

        val astcDescriptor = compressedPixelBufferDescriptor(
            buffer = payload,
            compressedType = Texture.CompressedType.RGBA_ASTC_4x4,
            compressedSizeInBytes = 256,
            callbackExecutor = executor,
            callback = callback,
        )
        assertSame(payload, astcDescriptor.storage)
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, astcDescriptor.compressedFormat)
        assertEquals(256, astcDescriptor.compressedSizeInBytes)
        assertSame(executor, astcDescriptor.handler)
        assertSame(callback, astcDescriptor.callback)
        (astcDescriptor.handler as Executor).execute(astcDescriptor.callback!!)
        assertEquals(1, executorCount.get())
        assertEquals(1, callbackCount.get())

        val etc2Descriptor = compressedPixelBufferDescriptor(
            buffer = payload,
            compressedType = Texture.CompressedType.ETC2_EAC_RGBA8,
            compressedSizeInBytes = 128,
        )
        assertSame(payload, etc2Descriptor.storage)
        assertEquals(Texture.CompressedType.ETC2_EAC_RGBA8, etc2Descriptor.compressedFormat)
        assertEquals(128, etc2Descriptor.compressedSizeInBytes)
        assertNull(etc2Descriptor.handler)
        assertNull(etc2Descriptor.callback)
    }

    @Test
    fun computeMipLevelsAndStudioMipPlanHandleCompressedAndUncompressedFormats() {
        assertEquals(10, computeMipLevels(512, 512))
        assertEquals(1, computeMipLevels(1, 1))

        val astcPlan = resolveStudioMipPlan(
            width = 512,
            height = 512,
            internalFormat = Texture.InternalFormat.RGBA_ASTC_4x4,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
        )
        assertEquals(1, astcPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, astcPlan.usage)
        assertFalse(astcPlan.generateMipmaps)
    }

    @Test
    fun studioMipPlanAndUploadPlanNeverGenerateGpuMipmapsForNormalsCompressedOrFallbackSrgb() {
        val normalMipPlan = resolveStudioMipPlan(
            width = 64,
            height = 64,
            internalFormat = Texture.InternalFormat.RG8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
            usage = TextureUsage.TANGENT_NORMAL,
            colorSpace = TextureColorSpace.LINEAR,
            preparedLevelCount = 7,
        )
        assertEquals(7, normalMipPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, normalMipPlan.usage)
        assertFalse(normalMipPlan.generateMipmaps)

        val srgbFallbackMipPlan = resolveStudioMipPlan(
            width = 64,
            height = 64,
            internalFormat = Texture.InternalFormat.RGBA8,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
            usage = TextureUsage.SRGB_COLOR,
            colorSpace = TextureColorSpace.SRGB,
            preparedLevelCount = 1,
        )
        assertEquals(7, srgbFallbackMipPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, srgbFallbackMipPlan.usage)
        assertFalse(srgbFallbackMipPlan.generateMipmaps)

        val astcMipPlan = resolveStudioMipPlan(
            width = 64,
            height = 64,
            internalFormat = Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            allowGpuMipmapGeneration = true,
            formatMipmappable = true,
            usage = TextureUsage.SRGB_COLOR,
            colorSpace = TextureColorSpace.SRGB,
            preparedLevelCount = 7,
        )
        assertEquals(7, astcMipPlan.levels)
        assertEquals(Texture.Usage.DEFAULT, astcMipPlan.usage)
        assertFalse(astcMipPlan.generateMipmaps)

        val astcCaps = StudioTextureUploadCapabilities(
            supportsSrgb8A8 = true,
            supportsCompressedSrgb = { true },
            allowGpuMipmapGeneration = true,
            compressionProfile = TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ASTC_4X4,
                alphaFormat = TexturePixelFormat.ASTC_4X4,
            ),
        )
        val noSrgbCaps = StudioTextureUploadCapabilities(
            supportsSrgb8A8 = false,
            allowGpuMipmapGeneration = true,
            compressionProfile = TextureCompressionProfile.UNCOMPRESSED,
        )
        val baseRgba = sampleTopDownRgba(width = 16, height = 16, hasAlpha = false)

        val preparedAstc = prepareStudioTextureMipChain(
            base = baseRgba,
            usage = TextureUsage.SRGB_COLOR,
            capabilities = astcCaps,
            blockCompressor = FakeBlockCompressor,
        )
        val astcUploadPlan = resolveStudioTextureUploadPlan(
            texData = preparedAstc,
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            capabilities = astcCaps,
            isFormatMipmappable = { true },
        )
        assertEquals(StudioUploadSourceKind.COMPRESSED_LEVELS, astcUploadPlan.sourceKind)
        assertEquals(5, astcUploadPlan.mipPlan.levels)
        assertFalse(astcUploadPlan.mipPlan.generateMipmaps)
        assertFalse(astcUploadPlan.requiresShaderSrgbDecode)

        val preparedNormal = prepareStudioTextureMipChain(
            base = baseRgba,
            usage = TextureUsage.TANGENT_NORMAL,
            capabilities = astcCaps,
            blockCompressor = null,
        )
        val normalUploadPlan = resolveStudioTextureUploadPlan(
            texData = preparedNormal,
            colorSpace = TextureColorSpace.LINEAR,
            usage = TextureUsage.TANGENT_NORMAL,
            capabilities = astcCaps,
            isFormatMipmappable = { true },
        )
        assertEquals(TexturePixelFormat.RG8, normalUploadPlan.pixelFormat)
        assertEquals(Texture.InternalFormat.RG8, normalUploadPlan.internalFormat)
        assertEquals(5, normalUploadPlan.mipPlan.levels)
        assertFalse(normalUploadPlan.mipPlan.generateMipmaps)

        val srgbFallbackUploadPlan = resolveStudioTextureUploadPlan(
            texData = baseRgba,
            colorSpace = TextureColorSpace.SRGB,
            usage = TextureUsage.SRGB_COLOR,
            capabilities = noSrgbCaps,
            isFormatMipmappable = { true },
        )
        assertEquals(StudioUploadSourceKind.CPU_SRGB_MIP_CHAIN, srgbFallbackUploadPlan.sourceKind)
        assertEquals(5, srgbFallbackUploadPlan.mipPlan.levels)
        assertFalse(srgbFallbackUploadPlan.mipPlan.generateMipmaps)
        assertTrue(srgbFallbackUploadPlan.requiresShaderSrgbDecode)
    }

    @Test
    fun prepareStudioTextureMipChainCompressesAndFallsBackCleanlyWhenNativeUnavailable() {
        val astcCaps = StudioTextureUploadCapabilities(
            supportsSrgb8A8 = true,
            supportsCompressedSrgb = { true },
            allowGpuMipmapGeneration = true,
            compressionProfile = TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ASTC_4X4,
                alphaFormat = TexturePixelFormat.ASTC_4X4,
            ),
        )
        val noSrgbCaps = StudioTextureUploadCapabilities(
            supportsSrgb8A8 = false,
            allowGpuMipmapGeneration = true,
            compressionProfile = TextureCompressionProfile.UNCOMPRESSED,
        )
        val opaqueBase = sampleTopDownRgba(width = 16, height = 16, hasAlpha = false)
        val alphaBase = sampleTopDownRgba(width = 16, height = 16, hasAlpha = true)

        val compressedColor = prepareStudioTextureMipChain(
            base = opaqueBase,
            usage = TextureUsage.SRGB_COLOR,
            capabilities = astcCaps,
            blockCompressor = FakeBlockCompressor,
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, compressedColor.pixelFormat)
        assertEquals(5, compressedColor.levels.size)

        val compressedLinear = prepareStudioTextureMipChain(
            base = opaqueBase,
            usage = TextureUsage.LINEAR_DATA,
            capabilities = astcCaps,
            blockCompressor = FakeBlockCompressor,
        )
        assertEquals(TexturePixelFormat.ASTC_4X4, compressedLinear.pixelFormat)
        assertEquals(5, compressedLinear.levels.size)

        // CPU fallback when native compressor is unavailable
        val fallbackOpaqueNormal = prepareStudioTextureMipChain(
            base = opaqueBase,
            usage = TextureUsage.TANGENT_NORMAL,
            capabilities = astcCaps,
            blockCompressor = null,
        )
        assertEquals(TexturePixelFormat.RG8, fallbackOpaqueNormal.pixelFormat)
        assertEquals(5, fallbackOpaqueNormal.levels.size)
        assertEquals(16 * 16 * 2, fallbackOpaqueNormal.levels[0].size)

        val fallbackAlphaNormal = prepareStudioTextureMipChain(
            base = alphaBase,
            usage = TextureUsage.TANGENT_NORMAL,
            capabilities = astcCaps,
            blockCompressor = null,
        )
        assertEquals(TexturePixelFormat.RGBA8, fallbackAlphaNormal.pixelFormat)
        assertEquals(5, fallbackAlphaNormal.levels.size)
        assertEquals(16 * 16 * 4, fallbackAlphaNormal.levels[0].size)

        val fallbackSrgbChain = prepareStudioTextureMipChain(
            base = opaqueBase,
            usage = TextureUsage.SRGB_COLOR,
            capabilities = noSrgbCaps,
            blockCompressor = null,
        )
        assertEquals(TexturePixelFormat.RGBA8, fallbackSrgbChain.pixelFormat)
        assertEquals(5, fallbackSrgbChain.levels.size)
    }

    @Test
    fun buildStudioUsageCollectionAndBudgetControllerTrackNormalsSeparatelyAndCountMipChainBytes() {
        val sharedId = UUID.randomUUID()
        val mrId = UUID.randomUUID()
        val clearcoatNormalId = UUID.randomUUID()
        val legacyNormId = UUID.randomUUID()
        val matId = UUID.randomUUID()

        val obj = SimObject(
            localId = 1L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
            materialIds = listOf(matId),
            textures = TextureEntry(
                default = FaceAppearance(
                    textureId = sharedId,
                    color = floatArrayOf(1f, 1f, 1f, 1f),
                    repeatU = 1f,
                    repeatV = 1f,
                    glow = 0f,
                ),
                faces = emptyMap(),
            ),
        )
        val gltfMat = GltfMaterial(
            textures = mapOf(
                TextureSlot.BASE_COLOR to sharedId,
                TextureSlot.NORMAL to sharedId,
                TextureSlot.METALLIC_ROUGHNESS to mrId,
                TextureSlot.CLEARCOAT_NORMAL to clearcoatNormalId,
            ),
        )
        val legacyObj = SimObject(
            localId = 2L,
            fullId = UUID.randomUUID(),
            pcode = PCode.PRIM,
        )
        val legacyMat = LegacyMaterial(normMap = legacyNormId)

        val usages = collectActiveBuildStudioTextureUsages(
            objects = listOf(obj, legacyObj),
            baseMaterialLookup = { id -> if (id == matId) gltfMat else null },
            legacyMaterialsForObject = { localId -> if (localId == 2L) mapOf(0 to legacyMat) else null },
            deviceTier = DeviceTier.STANDARD,
            allowLit = true,
        )
        assertEquals(setOf(TextureUsage.SRGB_COLOR, TextureUsage.TANGENT_NORMAL), usages[sharedId])
        assertEquals(setOf(TextureUsage.LINEAR_DATA), usages[mrId])
        assertEquals(setOf(TextureUsage.TANGENT_NORMAL), usages[clearcoatNormalId])
        assertEquals(setOf(TextureUsage.TANGENT_NORMAL), usages[legacyNormId])

        val astcCaps = StudioTextureUploadCapabilities(
            supportsSrgb8A8 = true,
            supportsCompressedSrgb = { true },
            allowGpuMipmapGeneration = true,
            compressionProfile = TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ASTC_4X4,
                alphaFormat = TexturePixelFormat.ASTC_4X4,
            ),
        )
        val cache = DressingRoomTextureCache<String>(supportsSrgbTextureUpload = true)
        val controller = BuildStudioTextureBudgetController(cache)
        val queue = BuildStudioTextureLoadQueue()
        val missing = controller.selectMissingIdsToLoadForUsages(usages.keys, DeviceTier.STANDARD, usages)
        assertTrue(queue.enqueuePrioritized(missing))
        val batch = requireNotNull(queue.startNextBatch())

        val decodeResult = decodeBuildStudioPreparedTextureLoadBatch(
            batchIds = batch.ids,
            batchRequiredUsages = usages,
            remainingSlots = controller.remainingTextureSlots(DeviceTier.STANDARD),
            remainingBytes = controller.remainingDecodedBytes(DeviceTier.STANDARD),
            capabilities = astcCaps,
            blockCompressor = FakeBlockCompressor,
        ) { _ -> sampleTopDownRgba(width = 16, height = 16, hasAlpha = false) }
        assertEquals(5, decodeResult.preparedMap.size)

        val commitResult = finishBuildStudioPreparedTextureLoadBatch(
            batch = batch,
            preparedMap = decodeResult.preparedMap,
            missedIds = decodeResult.missedIds,
            activeRequiredUsages = usages,
            initialMaxSlots = controller.maxTextureCount(DeviceTier.STANDARD),
            initialMaxBytes = controller.maxDecodedBytes(DeviceTier.STANDARD),
            currentDeviceTier = DeviceTier.STANDARD,
            textureBudgetController = controller,
            textureLoadQueue = queue,
        ) { key, texData ->
            val plan = resolveStudioTextureUploadPlan(
                texData = texData,
                colorSpace = key.colorSpace,
                usage = key.usage,
                capabilities = astcCaps,
                isFormatMipmappable = { true },
            )
            StudioUploadedTexture(
                texture = "${key.id}:${key.usage}:${plan.pixelFormat}",
                pixelFormat = plan.pixelFormat,
                gpuBytes = plan.estimatedGpuBytes,
                requiresShaderSrgbDecode = plan.requiresShaderSrgbDecode,
            )
        }
        assertEquals(5, commitResult.uploadedCount)
        assertNotNull(controller.colorTexture(sharedId))
        assertNotNull(controller.normalTexture(sharedId))
        assertTrue(controller.normalTextureIsRg8(sharedId))
        assertTrue(controller.normalTextureIsRg8(clearcoatNormalId))
        assertTrue(controller.normalTextureIsRg8(legacyNormId))

        val expectedTotalBytes = decodeResult.preparedMap.values.sumOf { TextureEviction.gpuBytes(it) }
        assertEquals(expectedTotalBytes, controller.residentBytes)
        val uncompressedFiveRgbaBytes = 5L * TextureEviction.gpuBytes(16, 16, TexturePixelFormat.RGBA8)
        assertTrue(
            "Compressed + RG8 studio mip chains must use less GPU memory than uncompressed RGBA8",
            controller.residentBytes < uncompressedFiveRgbaBytes,
        )

        val extPlan = resolveBuildStudioExtendedPbrPlan(
            pbr = app.linkpoint.core.scene.ResolvedPbr.resolve(gltfMat, null),
            allowExtendedPbr = true,
        )
        val extBinding = resolveBuildStudioExtendedPbrBinding(
            plan = extPlan,
            shader = WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT,
            deviceTier = DeviceTier.STANDARD,
            colorTexture = controller::colorTexture,
            linearTexture = controller::linearTexture,
            normalTexture = controller::normalTexture,
            normalTextureIsRg8 = controller::normalTextureIsRg8,
        )
        assertNotNull(extBinding.clearcoatNormalTexture)
        assertTrue(extBinding.clearcoatNormalMapIsRg8)

        val evicted = controller.evictUnreferenced(
            activeTextureIds = emptySet(),
            flushAndWait = { true },
            onBeforeDestroyTexture = {},
            destroyTexture = {},
        )
        assertEquals(4, evicted)
        assertEquals(0, controller.residentCount)
        assertEquals(0L, controller.residentBytes)
    }

    @Test
    fun dressingRoomAssetLoaderPreparesUsageAwareMipChainsOffThreadWhenCapabilitiesProvided() {
        val cache = AssetCacheManager(tempFolder.newFolder("dr_prepared_cache"), initialGridKey = "agni")
        val sharedId = UUID.randomUUID()
        val matId = UUID.randomUUID()

        val rgb = ByteArray(16 * 16 * 3) { i -> ((i * 19) and 0xFF).toByte() }
        val j2k = J2kEncoder.encode(width = 16, height = 16, components = 3, pixels = rgb).bytes
        cache.textures.put("tex_$sharedId", j2k)
        val gltfJson = """
            {
              "materials": [{
                "pbrMetallicRoughness": {
                  "baseColorTexture": {"index": 0}
                },
                "normalTexture": {"index": 0}
              }],
              "textures": [{"source": 0}],
              "images": [{"uri": "$sharedId"}]
            }
        """.trimIndent().replace("\n", "")
        val matBytes = "{'version':'1.1','type':'GLTF 2.0','data':'${gltfJson.replace("\\", "\\\\").replace("'", "\\'")}'}"
            .toByteArray(Charsets.UTF_8)
        cache.gltfAssets.put("mat_$matId", matBytes)

        val snapshot = OutfitAppearanceSnapshot(
            folderId = UUID.randomUUID(),
            gridKey = "agni",
            capturedAtMs = 1_700_000_000_000L,
            avatarId = UUID.randomUUID(),
            attachments = listOf(
                app.linkpoint.viewer.data.SnapshotAttachment(
                    localId = 10L,
                    parentId = 0L,
                    fullId = UUID.randomUUID(),
                    attachmentPoint = 1,
                    position = app.linkpoint.viewer.data.SnapshotVec3(0f, 0f, 0f),
                    rotation = app.linkpoint.viewer.data.SnapshotQuat(0f, 0f, 0f, 1f),
                    scale = app.linkpoint.viewer.data.SnapshotVec3(1f, 1f, 1f),
                    sculptAssetId = null,
                    sculptType = 0,
                    textureEntryBytes = ByteArray(0),
                    materialIds = listOf(matId),
                    primParams = app.linkpoint.core.scene.PrimParams(),
                ),
            ),
        )
        val caps = StudioTextureUploadCapabilities(
            supportsSrgb8A8 = true,
            supportsCompressedSrgb = { true },
            allowGpuMipmapGeneration = true,
            compressionProfile = TextureCompressionProfile(
                opaqueFormat = TexturePixelFormat.ASTC_4X4,
                alphaFormat = TexturePixelFormat.ASTC_4X4,
            ),
        )
        val loaded = OfflineDressingRoomAssetLoader.loadDecodedAssets(
            snapshot = snapshot,
            gridKey = "agni",
            assetCacheManager = cache,
            maxTextureDim = 64,
            uploadCapabilities = caps,
            blockCompressor = FakeBlockCompressor,
        )
        val colorKey = DressingRoomTextureKey.forUsage(sharedId, TextureUsage.SRGB_COLOR)
        val normalKey = DressingRoomTextureKey.forUsage(sharedId, TextureUsage.TANGENT_NORMAL)
        assertEquals(TexturePixelFormat.ASTC_4X4, loaded.preparedTextures[colorKey]?.pixelFormat)
        assertEquals(5, loaded.preparedTextures[colorKey]?.levels?.size)
        assertEquals(TexturePixelFormat.RG8, loaded.preparedTextures[normalKey]?.pixelFormat)
        assertEquals(5, loaded.preparedTextures[normalKey]?.levels?.size)

        val cleared = loaded.withoutTextureBuffers()
        assertTrue(cleared.textures.isEmpty())
        assertTrue(cleared.preparedTextures.isEmpty())
    }

    @Test
    fun proceduralBumpCachePreparesAndUploadsFullTopDownRg8MipChainAndCountsAllLevelsInGpuBytes() {
        val bumpData = requireNotNull(
            LegacySurfaceMaterial.generateProceduralBumpNormalMap(LegacySurfaceMaterial.BUMP_BRICKS),
        )
        assertEquals(64, bumpData.width)
        assertEquals(64, bumpData.height)
        assertEquals(7, bumpData.levels.size)
        assertFalse(bumpData.hasAlpha)

        val preparedRg8 = FilamentLegacyBumpCache.prepareProceduralBumpMipChain(bumpData, packRg8 = true)
        assertTrue(preparedRg8.isRg8)
        assertEquals(7, preparedRg8.levels.size)
        // 64*64 + 32*32 + 16*16 + 8*8 + 4*4 + 2*2 + 1*1 = 5461 texels * 2 bytes (RG8) = 10922 bytes
        assertEquals(10_922L, preparedRg8.estimatedGpuBytes)

        val uploadedLevels = ArrayList<Triple<Int, Int, Int>>()
        val uploaded = FilamentLegacyBumpCache.uploadProceduralBumpMipChain(
            texture = "bump-tex",
            prepared = preparedRg8,
            uploadLevel = { _, level, bytes ->
                val lw = (preparedRg8.width shr level).coerceAtLeast(1)
                val lh = (preparedRg8.height shr level).coerceAtLeast(1)
                assertEquals(lw * lh * 2, bytes.size)
                val _ = uploadedLevels.add(Triple(level, lw, lh))
            },
            destroyTexture = {},
        )
        assertEquals("bump-tex", uploaded)
        assertEquals(
            listOf(
                Triple(0, 64, 64),
                Triple(1, 32, 32),
                Triple(2, 16, 16),
                Triple(3, 8, 8),
                Triple(4, 4, 4),
                Triple(5, 2, 2),
                Triple(6, 1, 1),
            ),
            uploadedLevels,
        )

        // Verify top-down flip: row 0 of prepared RG8 level 0 matches bottom row (y = 63) of bottom-up source.
        val srcLevel0 = bumpData.levels[0]
        val dstLevel0 = preparedRg8.levels[0]
        val srcBottomRowOffset = 63 * 64 * 4
        assertEquals(srcLevel0[srcBottomRowOffset], dstLevel0[0])
        assertEquals(srcLevel0[srcBottomRowOffset + 1], dstLevel0[1])

        val preparedRgba8 = FilamentLegacyBumpCache.prepareProceduralBumpMipChain(bumpData, packRg8 = false)
        assertFalse(preparedRgba8.isRg8)
        assertEquals(7, preparedRgba8.levels.size)
        assertEquals(21_844L, preparedRgba8.estimatedGpuBytes)
    }

    private fun sampleTopDownRgba(width: Int, height: Int, hasAlpha: Boolean): TextureData {
        val rgba = ByteArray(width * height * 4)
        for (i in 0 until width * height) {
            val o = i * 4
            rgba[o] = 128.toByte()
            rgba[o + 1] = 128.toByte()
            rgba[o + 2] = 255.toByte()
            rgba[o + 3] = if (hasAlpha && i == 0) 120.toByte() else 255.toByte()
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = hasAlpha,
            levels = listOf(rgba),
            isTopDown = true,
        )
    }

    private object FakeBlockCompressor : TextureBlockCompressor {
        override fun compressMipChain(
            rgbaTopDown: ByteArray,
            width: Int,
            height: Int,
            format: TexturePixelFormat,
            usage: TextureUsage,
        ): List<ByteArray> {
            val levels = ArrayList<ByteArray>()
            var w = width.coerceAtLeast(1)
            var h = height.coerceAtLeast(1)
            while (true) {
                val size = format.mipLevelBytes(w, h).toInt().coerceAtLeast(1)
                val _ = levels.add(ByteArray(size))
                if (w == 1 && h == 1) break
                w = (w / 2).coerceAtLeast(1)
                h = (h / 2).coerceAtLeast(1)
            }
            return levels
        }
    }
}
