package app.linkpoint.viewer.world

import app.linkpoint.core.image.TextureCompressionProfile
import app.linkpoint.core.image.TexturePixelFormat
import app.linkpoint.core.image.TextureUsage
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.shared.BudgetTier
import app.linkpoint.viewer.world.shared.TextureColorSpace
import com.google.android.filament.Texture
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpuTextureCompressionTest {
    @Test
    fun selectCompressionProfilePrioritizesAstcOverEtc2() {
        val profile = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                fmt == Texture.InternalFormat.ETC2_RGB8
        }
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.opaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.alphaFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.worldDiffuseOpaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.pressureDiffuseOpaqueFormat)
        assertFalse(profile.hasAdaptiveDiffuseTiers)
        assertTrue(profile.isEnabled)
    }

    @Test
    fun selectCompressionProfileProbesAndEnablesAstc6x6And8x8Tiers() {
        val probed = HashSet<Texture.InternalFormat>()
        val supported = setOf(
            Texture.InternalFormat.RGBA_ASTC_4x4,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            Texture.InternalFormat.RGBA_ASTC_6x6,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_6x6,
            Texture.InternalFormat.RGBA_ASTC_8x8,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_8x8,
        )
        val profile = GpuTextures.selectCompressionProfile { fmt ->
            probed += fmt
            fmt in supported
        }
        assertTrue(Texture.InternalFormat.RGBA_ASTC_6x6 in probed)
        assertTrue(Texture.InternalFormat.SRGB8_ALPHA8_ASTC_6x6 in probed)
        assertTrue(Texture.InternalFormat.RGBA_ASTC_8x8 in probed)
        assertTrue(Texture.InternalFormat.SRGB8_ALPHA8_ASTC_8x8 in probed)

        assertEquals(TexturePixelFormat.ASTC_4X4, profile.opaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.alphaFormat)
        assertEquals(TexturePixelFormat.ASTC_6X6, profile.worldDiffuseOpaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_6X6, profile.worldDiffuseAlphaFormat)
        assertEquals(TexturePixelFormat.ASTC_8X8, profile.pressureDiffuseOpaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_8X8, profile.pressureDiffuseAlphaFormat)
        assertTrue(profile.hasAdaptiveDiffuseTiers)
        assertTrue(GpuTextures.supportsFormat(profile, TexturePixelFormat.ASTC_4X4))
        assertTrue(GpuTextures.supportsFormat(profile, TexturePixelFormat.ASTC_6X6))
        assertTrue(GpuTextures.supportsFormat(profile, TexturePixelFormat.ASTC_8X8))
        assertFalse(GpuTextures.supportsFormat(profile, TexturePixelFormat.ETC2_RGB8))
    }

    @Test
    fun selectCompressionProfileHandlesAstc6x6Without8x8() {
        val supported = setOf(
            Texture.InternalFormat.RGBA_ASTC_4x4,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_4x4,
            Texture.InternalFormat.RGBA_ASTC_6x6,
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_6x6,
        )
        val profile = GpuTextures.selectCompressionProfile { it in supported }
        assertEquals(TexturePixelFormat.ASTC_4X4, profile.opaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_6X6, profile.worldDiffuseOpaqueFormat)
        assertEquals(TexturePixelFormat.ASTC_6X6, profile.pressureDiffuseOpaqueFormat)
        assertTrue(GpuTextures.supportsFormat(profile, TexturePixelFormat.ASTC_6X6))
        assertFalse(GpuTextures.supportsFormat(profile, TexturePixelFormat.ASTC_8X8))
    }

    @Test
    fun filamentFormatMappingsSupportAstc6x6And8x8LinearAndSrgb() {
        assertEquals(
            Texture.InternalFormat.RGBA_ASTC_6x6,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_6X6, TextureColorSpace.LINEAR),
        )
        assertEquals(
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_6x6,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_6X6, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.InternalFormat.RGBA_ASTC_6x6,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_6X6, TextureColorSpace.SRGB) { false },
        )
        assertEquals(
            Texture.CompressedType.RGBA_ASTC_6x6,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_6X6, TextureColorSpace.LINEAR),
        )
        assertEquals(
            Texture.CompressedType.SRGB8_ALPHA8_ASTC_6x6,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_6X6, TextureColorSpace.SRGB) { true },
        )

        assertEquals(
            Texture.InternalFormat.RGBA_ASTC_8x8,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_8X8, TextureColorSpace.LINEAR),
        )
        assertEquals(
            Texture.InternalFormat.SRGB8_ALPHA8_ASTC_8x8,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_8X8, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.CompressedType.RGBA_ASTC_8x8,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_8X8, TextureColorSpace.LINEAR),
        )
        assertEquals(
            Texture.CompressedType.SRGB8_ALPHA8_ASTC_8x8,
            GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_8X8, TextureColorSpace.SRGB) { true },
        )

        assertFalse(
            GpuTextures.requiresShaderSrgbDecode(
                colorSpace = TextureColorSpace.SRGB,
                internalFormat = Texture.InternalFormat.SRGB8_ALPHA8_ASTC_6x6,
            ),
        )
        assertFalse(
            GpuTextures.requiresShaderSrgbDecode(
                colorSpace = TextureColorSpace.SRGB,
                internalFormat = Texture.InternalFormat.SRGB8_ALPHA8_ASTC_8x8,
            ),
        )
        assertTrue(
            GpuTextures.requiresShaderSrgbDecode(
                colorSpace = TextureColorSpace.SRGB,
                internalFormat = Texture.InternalFormat.RGBA_ASTC_6x6,
            ),
        )
        assertTrue(
            GpuTextures.requiresShaderSrgbDecode(
                colorSpace = TextureColorSpace.SRGB,
                internalFormat = Texture.InternalFormat.RGBA_ASTC_8x8,
            ),
        )
    }

    @Test
    fun selectTargetPixelFormatAndVramPressurePolicy() {
        val profile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
            worldDiffuseOpaqueFormat = TexturePixelFormat.ASTC_6X6,
            worldDiffuseAlphaFormat = TexturePixelFormat.ASTC_6X6,
            pressureDiffuseOpaqueFormat = TexturePixelFormat.ASTC_8X8,
            pressureDiffuseAlphaFormat = TexturePixelFormat.ASTC_8X8,
        )

        // Normals bypass ASTC completely -> RG8 (opaque) / RGBA8 (alpha).
        assertEquals(
            TexturePixelFormat.RG8,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = false, usage = TextureUsage.TANGENT_NORMAL),
        )
        assertEquals(
            TexturePixelFormat.RGBA8,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = true, usage = TextureUsage.TANGENT_NORMAL),
        )
        // Metallic-roughness / linear data -> ASTC 4x4.
        assertEquals(
            TexturePixelFormat.ASTC_4X4,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = false, usage = TextureUsage.LINEAR_DATA, isDistant = true, vramPressureElevated = true),
        )
        // Avatars & HUDs -> ASTC 4x4.
        assertEquals(
            TexturePixelFormat.ASTC_4X4,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = true, usage = TextureUsage.SRGB_COLOR, highPriority = true, vramPressureElevated = true),
        )
        // Standard world diffuse -> ASTC 6x6.
        assertEquals(
            TexturePixelFormat.ASTC_6X6,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = false, usage = TextureUsage.SRGB_COLOR),
        )
        // Distant or VRAM-pressured world diffuse -> ASTC 8x8.
        assertEquals(
            TexturePixelFormat.ASTC_8X8,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = false, usage = TextureUsage.SRGB_COLOR, isDistant = true),
        )
        assertEquals(
            TexturePixelFormat.ASTC_8X8,
            GpuTextures.selectTargetPixelFormat(profile, hasAlpha = true, usage = TextureUsage.SRGB_COLOR, vramPressureElevated = true),
        )

        // VRAM utilization threshold (>= 75%) and budget pressure detection:
        val budgetBytes = 256L * 1024L * 1024L
        assertFalse(GpuTextures.isVramOrThermalPressureElevated(budgetBytes / 2L, budgetBytes, budget = null))
        assertTrue(GpuTextures.isVramOrThermalPressureElevated((budgetBytes * 3L) / 4L, budgetBytes, budget = null))
        val baseSnapshot = AdaptiveFrameGovernor().currentSnapshot
        val conserveSnapshot = baseSnapshot.copy(
            tier = BudgetTier.CONSERVE,
            preferCompactOpaqueRgb565 = true,
        )
        assertFalse(GpuTextures.isVramOrThermalPressureElevated(0L, budgetBytes, baseSnapshot))
        assertTrue(GpuTextures.isVramOrThermalPressureElevated(0L, budgetBytes, conserveSnapshot))
    }

    @Test
    fun selectCompressionProfileFallsBackToEtc2WhenAstcUnavailable() {
        val profile = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                fmt == Texture.InternalFormat.ETC2_RGB8
        }
        assertEquals(TexturePixelFormat.ETC2_RGB8, profile.opaqueFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, profile.alphaFormat)
        assertTrue(profile.isEnabled)
    }

    @Test
    fun selectCompressionProfileHandlesPartialEtc2Support() {
        val rgbaOnly = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_EAC_RGBA8
        }
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, rgbaOnly.opaqueFormat)
        assertEquals(TexturePixelFormat.ETC2_EAC_RGBA8, rgbaOnly.alphaFormat)

        val rgbOnly = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_RGB8
        }
        assertEquals(TexturePixelFormat.ETC2_RGB8, rgbOnly.opaqueFormat)
        assertEquals(TexturePixelFormat.RGBA8, rgbOnly.alphaFormat)
    }

    @Test
    fun selectCompressionProfileFallsBackToRgba8WhenNothingSupported() {
        val profile = GpuTextures.selectCompressionProfile { false }
        assertEquals(TextureCompressionProfile.UNCOMPRESSED, profile)
        assertFalse(profile.isEnabled)
    }

    @Test
    fun filamentFormatMappingsMatchPixelFormats() {
        assertEquals(Texture.InternalFormat.RGBA_ASTC_4x4, GpuTextures.filamentInternalFormat(TexturePixelFormat.ASTC_4X4))
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, GpuTextures.filamentCompressedType(TexturePixelFormat.ASTC_4X4))

        assertEquals(Texture.InternalFormat.ETC2_EAC_RGBA8, GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_EAC_RGBA8))
        assertEquals(Texture.CompressedType.ETC2_EAC_RGBA8, GpuTextures.filamentCompressedType(TexturePixelFormat.ETC2_EAC_RGBA8))

        assertEquals(Texture.InternalFormat.ETC2_RGB8, GpuTextures.filamentInternalFormat(TexturePixelFormat.ETC2_RGB8))
        assertEquals(Texture.CompressedType.ETC2_RGB8, GpuTextures.filamentCompressedType(TexturePixelFormat.ETC2_RGB8))

        assertEquals(Texture.InternalFormat.RGBA8, GpuTextures.filamentInternalFormat(TexturePixelFormat.RGBA8))
        assertNull(GpuTextures.filamentCompressedType(TexturePixelFormat.RGBA8))
    }

    @Test
    fun compressedLevelDescriptorRecyclesSlabOnCallback() {
        val pool = NativeBufferPool(minSlabBytes = 64, maxRetainedSlabBytes = 4096, maxTotalRetainedBytes = 8192)
        val payload = ByteArray(128) { it.toByte() }
        val descriptor = GpuTextures.createCompressedLevelDescriptor(
            levelBytes = payload,
            compressedType = Texture.CompressedType.RGBA_ASTC_4x4,
            stagingPool = pool,
        )
        assertEquals(128, descriptor.compressedSizeInBytes)
        assertEquals(Texture.CompressedType.RGBA_ASTC_4x4, descriptor.compressedFormat)
        assertEquals(0L, pool.pooledBytes)
        descriptor.callback?.run()
        assertTrue(pool.pooledBytes >= 128L)
    }

    @Test
    fun supportsFormatMatchesRgba8AndProbedCompressionProfile() {
        val astcProfile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
        )
        assertTrue(GpuTextures.supportsFormat(astcProfile, TexturePixelFormat.RGBA8))
        assertTrue(GpuTextures.supportsFormat(astcProfile, TexturePixelFormat.ASTC_4X4))
        assertFalse(GpuTextures.supportsFormat(astcProfile, TexturePixelFormat.ETC2_RGB8))
        assertFalse(GpuTextures.supportsFormat(astcProfile, TexturePixelFormat.ETC2_EAC_RGBA8))

        val etc2Profile = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ETC2_RGB8,
            alphaFormat = TexturePixelFormat.ETC2_EAC_RGBA8,
        )
        assertTrue(GpuTextures.supportsFormat(etc2Profile, TexturePixelFormat.RGBA8))
        assertTrue(GpuTextures.supportsFormat(etc2Profile, TexturePixelFormat.ETC2_RGB8))
        assertTrue(GpuTextures.supportsFormat(etc2Profile, TexturePixelFormat.ETC2_EAC_RGBA8))
        assertFalse(GpuTextures.supportsFormat(etc2Profile, TexturePixelFormat.ASTC_4X4))
    }

    @Test
    fun selectCompressionProfileProbesEacRg11AndFallsBackToRg8WhenUnsupported() {
        val probed = HashSet<Texture.InternalFormat>()
        val astcWithEac = GpuTextures.selectCompressionProfile { fmt ->
            probed += fmt
            fmt == Texture.InternalFormat.RGBA_ASTC_4x4 ||
                fmt == Texture.InternalFormat.EAC_RG11
        }
        assertTrue(Texture.InternalFormat.EAC_RG11 in probed)
        assertEquals(TexturePixelFormat.EAC_RG11, astcWithEac.normalMapFormat)
        assertTrue(GpuTextures.supportsFormat(astcWithEac, TexturePixelFormat.EAC_RG11))

        val etc2WithEac = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.ETC2_RGB8 ||
                fmt == Texture.InternalFormat.ETC2_EAC_RGBA8 ||
                fmt == Texture.InternalFormat.EAC_RG11
        }
        assertEquals(TexturePixelFormat.EAC_RG11, etc2WithEac.normalMapFormat)
        assertTrue(GpuTextures.supportsFormat(etc2WithEac, TexturePixelFormat.EAC_RG11))

        val astcWithoutEac = GpuTextures.selectCompressionProfile { fmt ->
            fmt == Texture.InternalFormat.RGBA_ASTC_4x4
        }
        assertEquals(TexturePixelFormat.RG8, astcWithoutEac.normalMapFormat)
        assertFalse(GpuTextures.supportsFormat(astcWithoutEac, TexturePixelFormat.EAC_RG11))
    }

    @Test
    fun filamentMappingsAndTargetSelectionHandleEacRg11Normals() {
        assertEquals(
            Texture.InternalFormat.EAC_RG11,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.EAC_RG11, TextureColorSpace.LINEAR),
        )
        assertEquals(
            Texture.InternalFormat.EAC_RG11,
            GpuTextures.filamentInternalFormat(TexturePixelFormat.EAC_RG11, TextureColorSpace.SRGB) { true },
        )
        assertEquals(
            Texture.CompressedType.EAC_RG11,
            GpuTextures.filamentCompressedType(TexturePixelFormat.EAC_RG11, TextureColorSpace.LINEAR),
        )
        assertEquals(
            Texture.CompressedType.EAC_RG11,
            GpuTextures.filamentCompressedType(TexturePixelFormat.EAC_RG11, TextureColorSpace.SRGB) { true },
        )

        val profileWithEac = TextureCompressionProfile(
            opaqueFormat = TexturePixelFormat.ASTC_4X4,
            alphaFormat = TexturePixelFormat.ASTC_4X4,
            worldDiffuseOpaqueFormat = TexturePixelFormat.ASTC_6X6,
            worldDiffuseAlphaFormat = TexturePixelFormat.ASTC_6X6,
            pressureDiffuseOpaqueFormat = TexturePixelFormat.ASTC_8X8,
            pressureDiffuseAlphaFormat = TexturePixelFormat.ASTC_8X8,
            normalMapFormat = TexturePixelFormat.EAC_RG11,
        )
        assertEquals(
            TexturePixelFormat.EAC_RG11,
            GpuTextures.selectTargetPixelFormat(
                profile = profileWithEac,
                hasAlpha = false,
                usage = TextureUsage.TANGENT_NORMAL,
                isDistant = true,
                vramPressureElevated = true,
            ),
        )
        assertEquals(
            TexturePixelFormat.EAC_RG11,
            GpuTextures.selectTargetPixelFormat(
                profile = profileWithEac,
                hasAlpha = false,
                usage = TextureUsage.LUMINANCE_BUMP_BRIGHTNESS,
                isDistant = true,
                vramPressureElevated = true,
            ),
        )
        assertEquals(
            TexturePixelFormat.RGBA8,
            GpuTextures.selectTargetPixelFormat(
                profile = profileWithEac,
                hasAlpha = true,
                usage = TextureUsage.TANGENT_NORMAL,
                isDistant = true,
                vramPressureElevated = true,
            ),
        )
    }
}
