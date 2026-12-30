package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.image.TextureData
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.core.scene.Quat
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.TextureTransform
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.shared.OrmRepackCache
import app.linkpoint.viewer.world.shared.OrmRepackKey
import app.linkpoint.viewer.world.shared.OrmRepackResult
import app.linkpoint.viewer.world.shared.canRepackOrm
import app.linkpoint.viewer.world.shared.packOrmRgba
import app.linkpoint.viewer.world.shared.resolveProgressiveOrm
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.UUID

class OrmRepackerAndFl2RoutingTest {

    private fun makeRgbaTexture(
        width: Int,
        height: Int,
        isTopDown: Boolean = false,
        fill: (x: Int, y: Int) -> IntArray,
    ): TextureData {
        val pixels = ByteArray(width * height * 4)
        for (y in 0 until height) {
            for (x in 0 until width) {
                val rgba = fill(x, y)
                val off = (y * width + x) * 4
                pixels[off] = rgba[0].toByte()
                pixels[off + 1] = rgba[1].toByte()
                pixels[off + 2] = rgba[2].toByte()
                pixels[off + 3] = rgba[3].toByte()
            }
        }
        return TextureData(
            width = width,
            height = height,
            hasAlpha = false,
            levels = listOf(pixels),
            isFullyTransparent = false,
            isPreviewMip = false,
            targetMaxDimension = maxOf(width, height),
            pixelFormat = TexturePixelFormat.RGBA8,
            usage = TextureUsage.LINEAR_DATA,
            isTopDown = isTopDown,
        )
    }

    @Test
    fun packOrmRgbaCombinesOcclusionRWithMetallicRoughnessGBAndBuildsMipChain() {
        val mr = makeRgbaTexture(2, 2) { x, y ->
            // R ignored (noise 17), G = roughness, B = metallic, A ignored
            intArrayOf(17, 40 + x * 20, 120 + y * 40, 200)
        }
        val occ = makeRgbaTexture(2, 2) { x, y ->
            // R = occlusion, G/B/A ignored
            intArrayOf(80 + x * 40 + y * 20, 99, 55, 123)
        }
        val sharedXform = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 2f, scaleV = 3f)

        val result = packOrmRgba(
            mrData = mr,
            occlusionData = occ,
            sharedTransform = sharedXform,
            maxDimension = 1024,
            generateMipChain = true,
        )
        assertNotNull("packOrmRgba must succeed for valid RGBA8 inputs", result)
        val packed = result!!
        assertEquals(2, packed.data.width)
        assertEquals(2, packed.data.height)
        assertEquals(TexturePixelFormat.RGBA8, packed.data.pixelFormat)
        assertEquals(TextureUsage.LINEAR_DATA, packed.data.usage)
        assertFalse(packed.data.isTopDown)
        assertEquals(sharedXform, packed.outputTransform)
        assertEquals("2x2 image should produce 2 mip levels (2x2 and 1x1)", 2, packed.data.levels.size)

        val base = packed.data.levels[0]
        for (y in 0 until 2) {
            for (x in 0 until 2) {
                val off = (y * 2 + x) * 4
                assertEquals("R must come from occlusion.r", 80 + x * 40 + y * 20, base[off].toInt() and 0xFF)
                assertEquals("G must come from mr.g", 40 + x * 20, base[off + 1].toInt() and 0xFF)
                assertEquals("B must come from mr.b", 120 + y * 40, base[off + 2].toInt() and 0xFF)
                assertEquals("A must be 255", 255, base[off + 3].toInt() and 0xFF)
            }
        }

        // Mip 1 (1x1) is the rounded 2x2 box average of base pixels:
        // R: (80 + 120 + 100 + 140 + 2) / 4 = 110
        // G: (40 + 60 + 40 + 60 + 2) / 4 = 50
        // B: (120 + 120 + 160 + 160 + 2) / 4 = 140
        val mip1 = packed.data.levels[1]
        assertEquals(4, mip1.size)
        assertEquals(110, mip1[0].toInt() and 0xFF)
        assertEquals(50, mip1[1].toInt() and 0xFF)
        assertEquals(140, mip1[2].toInt() and 0xFF)
        assertEquals(255, mip1[3].toInt() and 0xFF)
    }

    @Test
    fun packOrmRgbaResamplesSmallerOcclusionOntoLargerMrDimensions() {
        val mr = makeRgbaTexture(4, 4) { x, y ->
            intArrayOf(0, 30 + x * 10, 100 + y * 15, 255)
        }
        val occ = makeRgbaTexture(2, 2) { x, _ ->
            // Left column 60, right column 180
            intArrayOf(if (x == 0) 60 else 180, 0, 0, 255)
        }

        val packed = packOrmRgba(mr, occ, generateMipChain = false)
        assertNotNull(packed)
        assertEquals(4, packed!!.data.width)
        assertEquals(4, packed.data.height)

        val base = packed.data.levels[0]
        // Exact MR channels preserved on all 4x4 texels
        for (y in 0 until 4) {
            for (x in 0 until 4) {
                val off = (y * 4 + x) * 4
                assertEquals(30 + x * 10, base[off + 1].toInt() and 0xFF)
                assertEquals(100 + y * 15, base[off + 2].toInt() and 0xFF)
                assertEquals(255, base[off + 3].toInt() and 0xFF)
            }
        }
        // Bilinearly upsampled occlusion: x=0/x=1 are closer to left column (60), x=2/x=3 closer to right (180)
        val rLeft = base[0].toInt() and 0xFF
        val rRight = base[2 * 4].toInt() and 0xFF
        assertTrue("Expected left occlusion ($rLeft) < right occlusion ($rRight)", rLeft < rRight)
        assertTrue("Expected upsampled occlusion in [60, 180]", rLeft in 60..120 && rRight in 120..180)
    }

    @Test
    fun packOrmRgbaResamplesSmallerMrOntoLargerOcclusionAndClampsMaxDimension() {
        val mr = makeRgbaTexture(2, 2) { _, _ -> intArrayOf(0, 128, 64, 255) }
        val occ = makeRgbaTexture(8, 4) { _, _ -> intArrayOf(210, 0, 0, 255) }

        val packed = packOrmRgba(mr, occ, maxDimension = 4, generateMipChain = false)
        assertNotNull(packed)
        assertEquals(4, packed!!.data.width)
        assertEquals(2, packed.data.height)

        val base = packed.data.levels[0]
        for (p in 0 until 4 * 2) {
            val off = p * 4
            assertEquals(210, base[off].toInt() and 0xFF)
            assertEquals(128, base[off + 1].toInt() and 0xFF)
            assertEquals(64, base[off + 2].toInt() and 0xFF)
            assertEquals(255, base[off + 3].toInt() and 0xFF)
        }
    }

    @Test
    fun packOrmRgbaFlipsTopDownSourceToBottomUpOutput() {
        val mr = makeRgbaTexture(1, 2, isTopDown = true) { _, y ->
            // Top-down row 0 -> bottom-up row 1 (v=0.75), top-down row 1 -> bottom-up row 0 (v=0.25)
            intArrayOf(0, if (y == 0) 200 else 50, 100, 255)
        }
        val occ = makeRgbaTexture(1, 2, isTopDown = false) { _, y ->
            intArrayOf(if (y == 0) 90 else 190, 0, 0, 255)
        }

        val packed = packOrmRgba(mr, occ, generateMipChain = false)!!
        assertFalse(packed.data.isTopDown)
        val base = packed.data.levels[0]
        // Bottom row (y=0): occ row 0 = 90, mr top-down row 1 = 50
        assertEquals(90, base[0].toInt() and 0xFF)
        assertEquals(50, base[1].toInt() and 0xFF)
        // Top row (y=1): occ row 1 = 190, mr top-down row 0 = 200
        assertEquals(190, base[4].toInt() and 0xFF)
        assertEquals(200, base[5].toInt() and 0xFF)
    }

    @Test
    fun resolveProgressiveOrmGatesOnMatchingTransformsAndRoutesToPackedMrRMode() {
        val mrId = UUID.randomUUID()
        val occId = UUID.randomUUID()
        val sharedXform = TextureTransform(scaleU = 2f, scaleV = 2f)
        val diffXform = TextureTransform(offsetU = 0.5f, scaleU = 2f, scaleV = 2f)

        assertTrue(canRepackOrm(TextureTransform(), TextureTransform()))
        assertTrue(canRepackOrm(sharedXform, sharedXform))
        assertFalse(canRepackOrm(sharedXform, diffXform))

        // Ready packed ORM -> binds packed texture to both MR and occlusion slots
        val ready = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = sharedXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = "packedOrmTex",
            packedTransform = sharedXform,
        )
        assertTrue(ready.usingPackedOrm)
        assertFalse(ready.needsPacking)
        assertEquals("packedOrmTex", ready.mrTexture)
        assertEquals("packedOrmTex", ready.occlusionTexture)
        assertEquals(sharedXform, ready.occlusionTransform)

        // Verify LitMaterial.resolveOcclusionMode selects OCCLUSION_MODE_PACKED_MR_R
        val occMode = LitMaterial.resolveOcclusionMode(
            hasLegacySpecular = false,
            occlusionStrength = 1f,
            mrNative = 42L,
            khrMr = sharedXform,
            occlusionNative = 42L,
            khrOcclusion = ready.occlusionTransform,
        )
        assertEquals(LitMaterial.OCCLUSION_MODE_PACKED_MR_R, occMode, 0f)
        assertEquals(LitMaterial.OCCLUSION_MODE_PACKED_ORM, LitMaterial.OCCLUSION_MODE_PACKED_MR_R, 0f)

        // Pending packed ORM -> keeps separate textures and signals needsPacking
        val pending = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = sharedXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = null,
            packedTransform = null,
        )
        assertFalse(pending.usingPackedOrm)
        assertTrue(pending.needsPacking)
        assertEquals("mrTex", pending.mrTexture)
        assertEquals("occTex", pending.occlusionTexture)

        // Mismatched UV transform -> not eligible for ORM repacking
        val mismatched = resolveProgressiveOrm(
            mrTextureId = mrId,
            mrTransform = sharedXform,
            occlusionTextureId = occId,
            occlusionTransform = diffXform,
            occlusionStrength = 1f,
            mrTexture = "mrTex",
            occlusionTexture = "occTex",
            packedOrmTexture = "packedOrmTex",
            packedTransform = sharedXform,
        )
        assertFalse(mismatched.usingPackedOrm)
        assertFalse(mismatched.needsPacking)
        assertEquals("mrTex", mismatched.mrTexture)
        assertEquals("occTex", mismatched.occlusionTexture)
    }

    @Test
    fun ormRepackCacheAndGpuCacheEnforceLruLimitsAndCleanUpOnSourceTextureEviction() {
        val mr1 = UUID.randomUUID()
        val occ1 = UUID.randomUUID()
        val mr2 = UUID.randomUUID()
        val occ2 = UUID.randomUUID()
        val mr3 = UUID.randomUUID()
        val occ3 = UUID.randomUUID()

        val key1 = OrmRepackKey(mr1, occ1, 512)
        val key2 = OrmRepackKey(mr2, occ2, 512)
        val key3 = OrmRepackKey(mr3, occ3, 512)

        val dummyData = makeRgbaTexture(2, 2) { _, _ -> intArrayOf(255, 128, 0, 255) }
        val result1 = OrmRepackResult(dummyData, TextureTransform(), estimatedBytes = 100L)
        val result2 = OrmRepackResult(dummyData, TextureTransform(), estimatedBytes = 100L)
        val result3 = OrmRepackResult(dummyData, TextureTransform(), estimatedBytes = 100L)

        // 1. CPU OrmRepackCache LRU eviction + evictBySourceTextureId
        val cpuCache = OrmRepackCache(maxEntries = 2, maxBytes = 1024L)
        try {
            assertTrue(cpuCache.put(key1, result1).isEmpty())
            assertTrue(cpuCache.put(key2, result2).isEmpty())
            // Touch key1 so key2 becomes LRU
            assertNotNull(cpuCache.get(key1))
            val evicted = cpuCache.put(key3, result3)
            assertEquals(listOf(key2), evicted)
            assertNotNull(cpuCache.get(key1))
            assertNull(cpuCache.get(key2))
            assertNotNull(cpuCache.get(key3))

            // Evicting by source texture ID removes matching ORM entry only
            assertEquals(1, cpuCache.evictBySourceTextureId(occ1))
            assertNull(cpuCache.get(key1))
            assertNotNull(cpuCache.get(key3))
        } finally {
            cpuCache.close()
        }

        // 2. GPU FilamentOrmRepackCacheBase LRU eviction + source-texture GPU cleanup
        val events = ArrayList<String>()
        var nextId = 1
        val gpuCache = FilamentOrmRepackCacheBase<String>(
            maxEntries = 2,
            maxBytes = 250L,
            uploadTexture = { res ->
                FilamentOrmRepackCacheBase.Entry(
                    texture = "gpu_orm_${nextId++}",
                    outputTransform = res.outputTransform,
                    gpuBytes = res.estimatedBytes,
                    width = res.data.width,
                    height = res.data.height,
                )
            },
            destroyTextureFn = { tex, immediate ->
                events += "destroy:$tex:$immediate"
            },
        )
        gpuCache.onBeforeDestroyTexture = { tex ->
            events += "beforeDestroy:$tex"
        }

        val e1 = gpuCache.getOrUpload(key1, result1)!!
        val e2 = gpuCache.getOrUpload(key2, result2)!!
        assertEquals("gpu_orm_1", e1.texture)
        assertEquals("gpu_orm_2", e2.texture)
        assertEquals(200L, gpuCache.estimatedGpuBytes)

        // Inserting key3 exceeds maxEntries (2) and maxBytes (250) -> evicts eldest (key1)
        val e3 = gpuCache.getOrUpload(key3, result3)!!
        assertEquals("gpu_orm_3", e3.texture)
        assertNull(gpuCache.peek(key1))
        assertEquals(listOf("beforeDestroy:gpu_orm_1", "destroy:gpu_orm_1:false"), events)

        // Evicting source texture mr2 destroys gpu_orm_2 while preserving gpu_orm_3
        events.clear()
        assertEquals(1, gpuCache.evictBySourceTextureId(mr2))
        assertNull(gpuCache.peek(key2))
        assertNotNull(gpuCache.peek(key3))
        assertEquals(100L, gpuCache.estimatedGpuBytes)
        assertEquals(listOf("beforeDestroy:gpu_orm_2", "destroy:gpu_orm_2:false"), events)

        // destroy() cleans up remaining entries with immediate = true
        events.clear()
        gpuCache.destroy()
        assertEquals(0, gpuCache.size)
        assertEquals(0L, gpuCache.estimatedGpuBytes)
        assertEquals(listOf("beforeDestroy:gpu_orm_3", "destroy:gpu_orm_3:true"), events)
    }

    @Test
    fun resolveExtendedPbrRoutingSelectsFl2ForAnisotropyWithProbeOrProjectorAndFallsBackCleanlyOnFl1() {
        val fl2Mat = "prim_lit_ext_fl2"
        val fl2TwoPass = "prim_lit_ext_fl2_blend_2pass"
        val projMat = "prim_lit_ext_proj"
        val probeMat = "prim_lit_ext_probe"
        val baseExtMat = "prim_lit_ext"

        // 1. FL2 supported + anisotropy + local probe -> routes to FL2, preserves localProbeId
        val fl2AnisoProbe = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { if (it) fl2TwoPass else fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl2AnisoProbe.useExtendedPbr)
        assertTrue(fl2AnisoProbe.useExtendedPbrFl2)
        assertFalse(fl2AnisoProbe.useExtendedPbrProj)
        assertFalse(fl2AnisoProbe.useExtendedPbrProbe)
        assertSame(fl2Mat, fl2AnisoProbe.selectedMaterial)
        assertEquals(77L, fl2AnisoProbe.effectiveLocalProbeId)

        // 2. FL2 supported + anisotropy + projector + two-pass -> routes to FL2 2-pass
        val fl2AnisoProj2Pass = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = true,
            localProbeId = 0L,
            useTwoPass = true,
            resolveFl2Material = { if (it) fl2TwoPass else fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl2AnisoProj2Pass.useExtendedPbrFl2)
        assertTrue(fl2AnisoProj2Pass.selectedTwoPass)
        assertSame(fl2TwoPass, fl2AnisoProj2Pass.selectedMaterial)

        // 3. FL2 supported + anisotropy ONLY (no probe, no projector) -> stays on FL1 prim_lit_ext
        val anisoOnly = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            localProbeId = 0L,
            useTwoPass = false,
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(anisoOnly.useExtendedPbr)
        assertFalse(anisoOnly.useExtendedPbrFl2)
        assertSame(baseExtMat, anisoOnly.selectedMaterial)

        // 4. FL1 only + anisotropy + local probe -> preserves FL1 fallback (base ext, probeId zeroed)
        val fl1AnisoProbe = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = false,
            hasAnisotropyMap = true,
            hasActiveProjector = false,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl1AnisoProbe.useExtendedPbr)
        assertFalse(fl1AnisoProbe.useExtendedPbrFl2)
        assertFalse(fl1AnisoProbe.useExtendedPbrProbe)
        assertSame(baseExtMat, fl1AnisoProbe.selectedMaterial)
        assertEquals(0L, fl1AnisoProbe.effectiveLocalProbeId)

        // 5. FL1 only + no anisotropy + local probe -> FL1 prim_lit_ext_probe with probeId preserved
        val fl1Probe = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = false,
            hasAnisotropyMap = false,
            hasActiveProjector = false,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { fl2Mat },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl1Probe.useExtendedPbrProbe)
        assertFalse(fl1Probe.useExtendedPbrFl2)
        assertSame(probeMat, fl1Probe.selectedMaterial)
        assertEquals(77L, fl1Probe.effectiveLocalProbeId)

        // 6. FL2 supported but FL2 material unavailable -> gracefully falls back to FL1
        val fl2Unavailable = resolveExtendedPbrRouting(
            wantsExtendedPbr = true,
            supportsFeatureLevel2 = true,
            hasAnisotropyMap = true,
            hasActiveProjector = true,
            localProbeId = 77L,
            useTwoPass = false,
            resolveFl2Material = { null },
            resolveProjMaterial = { projMat },
            extendedProbeMaterial = probeMat,
            extendedProbeIsTwoPass = false,
            extendedMaterial = baseExtMat,
            extendedIsTwoPass = false,
        )
        assertTrue(fl2Unavailable.useExtendedPbr)
        assertFalse(fl2Unavailable.useExtendedPbrFl2)
        assertSame(baseExtMat, fl2Unavailable.selectedMaterial)
        assertEquals(0L, fl2Unavailable.effectiveLocalProbeId)

        // 7. Instanced-tint base name & asset mapping for FL2
        val fl2LitBase = resolveLitInstancedTintBaseName(
            cacheKind = Materials.CacheKind.LIT,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT,
            useExtendedPbrFl2 = true,
        )
        assertEquals(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2, fl2LitBase)
        assertEquals(
            MATERIAL_PRIM_LIT_EXT_FL2_INSTANCED,
            resolveInstancedTintMaterialNameImpl(fl2LitBase!!, DeviceTier.HIGH_END),
        )
        val fl2MaskBase = resolveLitInstancedTintBaseName(
            cacheKind = Materials.CacheKind.LIT_MASKED,
            useExtendedPbr = true,
            useExtendedPbrProbe = false,
            useExtendedPbrProj = false,
            defaultBaseName = Materials.MATERIAL_PRIM_LIT_MASK,
            useExtendedPbrFl2 = true,
        )
        assertEquals(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_MASK, fl2MaskBase)
        assertEquals(
            MATERIAL_PRIM_LIT_EXT_FL2_MASK_INSTANCED,
            resolveInstancedTintMaterialNameImpl(fl2MaskBase!!, DeviceTier.HIGH_END),
        )
    }

    @Test
    fun featureLevelTwoExtendedPbrShadersParseWithFl2AndSimultaneousSamplers() {
        val repoRoot = generateSequence(java.io.File(System.getProperty("user.dir") ?: ".").absoluteFile) {
            it.parentFile
        }
            .first { java.io.File(it, "materials/prim_lit_ext_fl2.mat").isFile }
        val fl2MatNames = listOf(
            "prim_lit_ext_fl2.mat",
            "prim_lit_ext_fl2_mask.mat",
            "prim_lit_ext_fl2_blend.mat",
            "prim_lit_ext_fl2_blend_2pass.mat",
            "prim_lit_ext_fl2_instanced.mat",
            "prim_lit_ext_fl2_mask_instanced.mat",
        )
        for (name in fl2MatNames) {
            val file = java.io.File(repoRoot, "materials/$name")
            assertTrue("Expected $name to exist", file.isFile)
            val expanded = app.linkpoint.core.scene.MatFileParser.expandIncludes(file.readText()) { includeName ->
                val direct = java.io.File(file.parentFile, includeName)
                val inInclude = java.io.File(file.parentFile, "include/$includeName")
                when {
                    direct.isFile -> direct.readText()
                    inInclude.isFile -> inInclude.readText()
                    else -> null
                }
            }
            val parsed = app.linkpoint.core.scene.MatFileParser.parse(expanded)
            val samplers = parsed.parameters.filter { it.type.startsWith("sampler") }.map { it.name }
            assertEquals("$name must declare featureLevel : 2", 2, parsed.featureLevel)
            assertEquals("$name must declare 11 user samplers within FL2 budget", 11, samplers.size)
            assertTrue("$name must declare uAnisotropyMap", "uAnisotropyMap" in samplers)
            assertTrue("$name must declare uLocalProbeMap", "uLocalProbeMap" in samplers)
            assertTrue("$name must declare uProjMap", "uProjMap" in samplers)
            val matName = name.removeSuffix(".mat")
            if (!matName.endsWith("_instanced")) {
                assertTrue(
                    "$name must be enabled on HIGH_END",
                    RenderTierPolicy.HIGH_END.isMaterialEnabled(matName),
                )
                assertFalse(
                    "$name must be disabled on CONSTRAINED",
                    RenderTierPolicy.CONSTRAINED.isMaterialEnabled(matName),
                )
            }
        }
        assertTrue(RenderTierPolicy.isTwoPassBlendMaterial(RenderTierPolicy.MATERIAL_PRIM_LIT_EXT_FL2_BLEND_2PASS))
    }

    @Test
    fun selectLitExtShaderPathRoutesFl2VariantsAndFallsBackCleanly() {
        // 1. Opaque FL2: anisotropy + local probe, anisotropy + projector, and projector + local probe.
        for ((aniso, proj, probe) in listOf(
            Triple(true, false, true),
            Triple(true, true, false),
            Triple(false, true, true),
            Triple(true, true, true),
        )) {
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = "prim_lit",
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                ),
            )
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = "prim_lit_mask",
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                ),
            )
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND,
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                ),
            )
            assertEquals(
                WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
                WorldRenderOptimization.selectLitExtShaderPath(
                    baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                    hasExtendedTexture = true,
                    extMaterialReady = true,
                    hasAnisotropyTexture = aniso,
                    extProbeMaterialReady = true,
                    hasActiveProjector = proj,
                    extProjMaterialReady = true,
                    supportsFeatureLevel2 = true,
                    hasLocalProbe = probe,
                    extFl2MaterialReady = true,
                    extFl2TwoPassMaterialReady = true,
                ),
            )
        }

        // 2. Two-pass FL2 unavailable falls back to single-pass FL2 before FL1 variants.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                extTwoPassMaterialReady = true,
                extProbeTwoPassMaterialReady = true,
                extProjTwoPassMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
                extFl2TwoPassMaterialReady = false,
            ),
        )

        // 3. When FL2 is unsupported or FL2 materials are not ready, fall back cleanly to FL1.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = false,
                hasLocalProbe = true,
                extFl2MaterialReady = true,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_PROJ_BLEND_2PASS,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_BLEND_2PASS,
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = false,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                extProjTwoPassMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = false,
                extFl2TwoPassMaterialReady = false,
            ),
        )
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = true,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = true,
                extFl2MaterialReady = false,
            ),
        )

        // 4. Single-feature FL2 device stays on FL1 variants when needsFl2 is false.
        assertEquals(
            WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT,
            WorldRenderOptimization.selectLitExtShaderPath(
                baseShaderPath = "prim_lit",
                hasExtendedTexture = true,
                extMaterialReady = true,
                hasAnisotropyTexture = true,
                extProbeMaterialReady = true,
                hasActiveProjector = false,
                extProjMaterialReady = true,
                supportsFeatureLevel2 = true,
                hasLocalProbe = false,
                extFl2MaterialReady = true,
            ),
        )
    }

    @Test
    fun fl2ShaderPathsRegisteredInBlendCameraAlphaRefractAndCoreLitPolicies() {
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertTrue(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS))
        assertFalse(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2))
        assertFalse(WorldRenderOptimization.isBlendShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK))

        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2))
        assertTrue(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND))
        assertFalse(WorldRenderOptimization.isCoreLitShaderPath(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS))

        val eye = Vec3(10f, 10f, 10f)
        val center = Vec3(10f, 10f, 10f)
        val half = Vec3(2f, 2f, 2f)
        assertTrue(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND,
                    WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_BLEND_2PASS,
                ),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )
        assertFalse(
            CameraInsideAlphaPolicy.shouldHide(
                arrayOf(WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2),
                isAvatarOrAttachment = false,
                eye = eye,
                center = center,
                halfExtents = half,
                worldRot = Quat.IDENTITY,
            ),
        )

        // Masked FL2 faces are exempt from refractive tier upgrades, whereas opaque/blend FL2 faces rebind.
        assertFalse(
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2_MASK,
                allowLitRefraction = true,
            ),
        )
        assertTrue(
            shouldRebindForRefractTierChange(
                hud = false,
                fullbright = false,
                isUnlit = false,
                allowLit = true,
                transmissionFactor = 0.8f,
                appliedShaderPath = WorldRenderOptimization.SHADER_PATH_PRIM_LIT_EXT_FL2,
                allowLitRefraction = true,
            ),
        )
    }
}
