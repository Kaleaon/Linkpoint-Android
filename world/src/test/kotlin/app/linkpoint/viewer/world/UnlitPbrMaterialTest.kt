package app.linkpoint.viewer.world

import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.scene.FaceAppearance
import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ResolvedPbr
import app.linkpoint.core.scene.TextureTransform
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * Verifies that both unlit prim materials (`prim.mat`, `prim_blend.mat`) declare linear PBR
 * `uBaseColorFactor` and `KHR_texture_transform` (`uKhrXform`, `uKhrRotation`) uniforms, include
 * `pbr_lit_helpers.glsl`, apply `teUv` before `khrUv`, and multiply `uBaseColorFactor` in linear
 * space without double-decoding it through `srgbToLinear`.
 */
class UnlitPbrMaterialTest {

    private fun materialsDir(): File {
        val prop = System.getProperty("linkpoint.materials.dir")
        val candidates = listOfNotNull(
            prop?.let { File(it) },
            File("materials"),
            File("../materials"),
        )
        return candidates.firstOrNull { it.isDirectory }
            ?: throw AssertionError("materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun rawMat(name: String): String {
        val f = File(materialsDir(), name)
        assertTrue("$name missing under ${materialsDir()}", f.isFile)
        return f.readText()
    }

    private fun expandedMat(name: String): String {
        val dir = materialsDir()
        return MatFileParser.expandIncludes(rawMat(name)) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    private val unlitMatNames = listOf("prim.mat", "prim_mask.mat", "prim_blend.mat", "prim_blend_2pass.mat")

    @Test
    fun unlitShadersDeclarePbrBaseColorKhrAndEmissiveUniforms() {
        for (name in unlitMatNames) {
            val parsed = MatFileParser.parse(expandedMat(name))
            val byName = parsed.parameters.associateBy { it.name }
            assertEquals("$name: uRotation must be float2", "float2", byName["uRotation"]?.type)
            assertEquals("$name: uBaseColorFactor must be float4", "float4", byName["uBaseColorFactor"]?.type)
            assertEquals("$name: uKhrXform must be float4", "float4", byName["uKhrXform"]?.type)
            assertEquals("$name: uKhrRotation must be float2", "float2", byName["uKhrRotation"]?.type)
            assertEquals("$name: uEmissive must be float3", "float3", byName["uEmissive"]?.type)
            assertEquals("$name: uUseEmissiveMap must be float", "float", byName["uUseEmissiveMap"]?.type)
            assertEquals("$name: uKhrEmissiveXform must be float4", "float4", byName["uKhrEmissiveXform"]?.type)
            assertEquals("$name: uKhrEmissiveRotation must be float2", "float2", byName["uKhrEmissiveRotation"]?.type)
            assertEquals("$name: uEmissiveMap must be sampler2d", "sampler2d", byName["uEmissiveMap"]?.type)
        }
    }

    @Test
    fun unlitShadersIncludeHelpersAndApplyTeUvThenKhrUv() {
        for (name in unlitMatNames) {
            val raw = rawMat(name)
            assertTrue("$name: must include pbr_lit_helpers.glsl", raw.contains("//!include pbr_lit_helpers.glsl"))

            val expanded = expandedMat(name)
            assertTrue("$name: expanded shader must define teUv", expanded.contains("vec2 teUv("))
            assertTrue("$name: expanded shader must define khrUv", expanded.contains("vec2 khrUv("))

            val teIdx = expanded.indexOf("vec2 uv = teUv(getUV0(), materialParams.uUvXform.xy, materialParams.uUvXform.zw, materialParams.uRotation);")
            val khrIdx = expanded.indexOf("vec2 baseUv = khrUv(uv, materialParams.uKhrXform, materialParams.uKhrRotation);")
            val sampleIdx = expanded.indexOf("vec4 tex = texture(materialParams_uTexture, baseUv);")
            assertTrue("$name: must compute TE UV via teUv", teIdx >= 0)
            assertTrue("$name: must compute KHR UV via khrUv after teUv", khrIdx > teIdx)
            assertTrue("$name: must sample uTexture with baseUv after khrUv", sampleIdx > khrIdx)
        }
    }

    @Test
    fun unlitShadersMultiplyLinearBaseColorFactorWithoutSrgbDecode() {
        for (name in unlitMatNames) {
            val expanded = expandedMat(name)
            assertFalse(
                "$name: uBaseColorFactor is already linear and must not pass through srgbToLinear",
                expanded.contains("srgbToLinear(materialParams.uBaseColorFactor"),
            )
            val srgbLine = "vec4 c = base * vec4(srgbToLinear(materialParams.uColor.rgb), materialParams.uColor.a);"
            val factorLine = "c *= materialParams.uBaseColorFactor;"
            val srgbIdx = expanded.indexOf(srgbLine)
            val factorIdx = expanded.indexOf(factorLine)
            assertTrue("$name: must keep sRGB decode on uColor", srgbIdx >= 0)
            assertTrue("$name: must multiply linear uBaseColorFactor after linearizing uColor", factorIdx > srgbIdx)
        }
    }

    @Test
    fun unlitShadersFlipBackfaceNormalsWithGlFrontFacing() {
        for (name in unlitMatNames) {
            val expanded = expandedMat(name)
            val normLine = "vec3 n = normalize(variable_worldNrm.xyz);"
            val flipLine = "if (!gl_FrontFacing) n = -n;"
            val diffLine = "float diff = max(dot(n, normalize(materialParams.uLightDir)), 0.0);"
            val normIdx = expanded.indexOf(normLine)
            val flipIdx = expanded.indexOf(flipLine)
            val diffIdx = expanded.indexOf(diffLine)
            assertTrue("$name: must normalize variable_worldNrm.xyz", normIdx >= 0)
            assertTrue("$name: must flip backface normals using !gl_FrontFacing after normalizing", flipIdx > normIdx)
            assertTrue("$name: must compute diffuse lighting after flipping backface normals", diffIdx > flipIdx)
        }
    }

    @Test
    fun unlitMaterialKeyDefaultsMatchIdentityPbrAndDifferentiateOnBaseColorAndKhr() {
        val face = FaceAppearance(
            textureId = UUID.fromString("22222222-2222-2222-2222-222222222222"),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            fullbright = true,
        )
        val defaultKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = false)
        val identityPbrKey = UnlitMaterialKey.of(
            face,
            textureNative = 7L,
            blend = false,
            pbr = LitMaterial.LEGACY_PRIM_PBR,
            khrBase = TextureTransform(),
        )
        assertEquals(defaultKey, identityPbrKey)
        assertEquals(1f, defaultKey.baseColorR)
        assertEquals(1f, defaultKey.baseColorG)
        assertEquals(1f, defaultKey.baseColorB)
        assertEquals(1f, defaultKey.baseColorA)
        assertEquals(TextureTransform(), defaultKey.khrBase)

        val tintedPbr = ResolvedPbr.resolve(null, null).copy(baseColor = floatArrayOf(0.2f, 0.4f, 0.8f, 0.6f))
        val tintedKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = true, pbr = tintedPbr)
        assertEquals(0.2f, tintedKey.baseColorR)
        assertEquals(0.4f, tintedKey.baseColorG)
        assertEquals(0.8f, tintedKey.baseColorB)
        assertEquals(0.6f, tintedKey.baseColorA)
        assertNotEquals(UnlitMaterialKey.of(face, textureNative = 7L, blend = true), tintedKey)

        val atlasKhr = TextureTransform(offsetU = 0.5f, offsetV = 0.25f, scaleU = 0.5f, scaleV = 0.5f, rotation = 1.57f)
        val khrKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = false, pbr = tintedPbr, khrBase = atlasKhr)
        assertEquals(atlasKhr, khrKey.khrBase)
        assertNotEquals(UnlitMaterialKey.of(face, textureNative = 7L, blend = false, pbr = tintedPbr), khrKey)

        // Masked unlit keys differentiate by masked flag and cutoff, while non-masked keys normalize cutoff to 0f.
        val maskKey42 = UnlitMaterialKey.of(face, textureNative = 7L, blend = false, masked = true, cutoff = 0.42f)
        val maskKey75 = UnlitMaterialKey.of(face, textureNative = 7L, blend = false, masked = true, cutoff = 0.75f)
        assertTrue(maskKey42.masked)
        assertFalse(maskKey42.blend)
        assertEquals(0.42f, maskKey42.cutoff)
        assertNotEquals(defaultKey, maskKey42)
        assertNotEquals(maskKey42, maskKey75)
        assertEquals(
            defaultKey,
            UnlitMaterialKey.of(face, textureNative = 7L, blend = false, masked = false, cutoff = 0.75f),
        )

        // Emissive defaults match legacy zero-cost values and differentiate on factor, texture, KHR transform, and sRGB decode.
        assertEquals(0f, defaultKey.emissiveR)
        assertEquals(0f, defaultKey.emissiveG)
        assertEquals(0f, defaultKey.emissiveB)
        assertEquals(0L, defaultKey.emissiveNative)
        assertEquals(TextureTransform(), defaultKey.khrEmissive)
        assertFalse(defaultKey.emissiveTextureRequiresShaderSrgbDecode)

        val emissivePbr = ResolvedPbr.resolve(null, null).copy(emissive = floatArrayOf(0.9f, 0.3f, 0.1f))
        val emissiveFactorKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = false, pbr = emissivePbr)
        assertEquals(0.9f, emissiveFactorKey.emissiveR)
        assertEquals(0.3f, emissiveFactorKey.emissiveG)
        assertEquals(0.1f, emissiveFactorKey.emissiveB)
        assertNotEquals(defaultKey, emissiveFactorKey)

        val emissiveTexKey = UnlitMaterialKey.of(
            face,
            textureNative = 7L,
            blend = false,
            pbr = emissivePbr,
            emissiveTextureNative = 99L,
        )
        assertEquals(99L, emissiveTexKey.emissiveNative)
        assertNotEquals(emissiveFactorKey, emissiveTexKey)

        val emissiveKhr = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 0.5f, scaleV = 0.25f, rotation = 0.75f)
        val emissiveKhrKey = UnlitMaterialKey.of(
            face,
            textureNative = 7L,
            blend = false,
            pbr = emissivePbr,
            emissiveTextureNative = 99L,
            khrEmissive = emissiveKhr,
        )
        assertEquals(emissiveKhr, emissiveKhrKey.khrEmissive)
        assertNotEquals(emissiveTexKey, emissiveKhrKey)

        val emissiveSrgbKey = UnlitMaterialKey.of(
            face,
            textureNative = 7L,
            blend = false,
            pbr = emissivePbr,
            emissiveTextureNative = 99L,
            khrEmissive = emissiveKhr,
            emissiveTextureRequiresShaderSrgbDecode = true,
        )
        assertTrue(emissiveSrgbKey.emissiveTextureRequiresShaderSrgbDecode)
        assertNotEquals(emissiveKhrKey, emissiveSrgbKey)
    }

    @Test
    fun waterWallsAndUnlitTerrainBindAllDeclaredPrimSamplersAndDefaultEmissiveUniforms() {
        val primSamplers = MatFileParser.parse(expandedMat("prim.mat"))
            .parameters
            .filter { it.type == "sampler2d" }
            .map { it.name }
            .toSet()
        val primBlendSamplers = MatFileParser.parse(expandedMat("prim_blend.mat"))
            .parameters
            .filter { it.type == "sampler2d" }
            .map { it.name }
            .toSet()

        assertTrue(
            "prim.mat must declare uTexture and uEmissiveMap",
            primSamplers.containsAll(setOf("uTexture", "uEmissiveMap")),
        )
        assertTrue(
            "prim_blend.mat must declare uTexture and uEmissiveMap",
            primBlendSamplers.containsAll(setOf("uTexture", "uEmissiveMap")),
        )

        val terrainFloats = mutableMapOf<String, Float>()
        val terrainFloat2s = mutableMapOf<String, List<Float>>()
        val terrainFloat3s = mutableMapOf<String, List<Float>>()
        val terrainFloat4s = mutableMapOf<String, List<Float>>()
        val terrainSamplers = mutableSetOf<String>()
        Materials.applyUnlitTerrainBaseParams(
            colorR = 0.45f,
            colorG = 0.52f,
            colorB = 0.36f,
            colorA = 1f,
            outputLinear = false,
            setFloat = { name, value -> terrainFloats[name] = value },
            setFloat2 = { name, x, y -> terrainFloat2s[name] = listOf(x, y) },
            setFloat3 = { name, x, y, z -> terrainFloat3s[name] = listOf(x, y, z) },
            setFloat4 = { name, x, y, z, w -> terrainFloat4s[name] = listOf(x, y, z, w) },
            setFallbackSampler = { name -> terrainSamplers += name },
        )
        assertEquals(
            "Materials.createUnlitTerrainInstance must bind every sampler2d declared in prim.mat",
            primSamplers,
            terrainSamplers,
        )
        assertEquals(listOf(1f, 0f), terrainFloat2s["uRotation"])
        assertEquals(listOf(1f, 0f), terrainFloat2s["uKhrRotation"])
        assertEquals(listOf(0f, 0f, 0f), terrainFloat3s["uEmissive"])
        assertEquals(0f, terrainFloats["uUseEmissiveMap"])
        assertEquals(listOf(0f, 0f, 1f, 1f), terrainFloat4s["uKhrEmissiveXform"])
        assertEquals(listOf(1f, 0f), terrainFloat2s["uKhrEmissiveRotation"])

        val wallFloats = mutableMapOf<String, Float>()
        val wallFloat2s = mutableMapOf<String, List<Float>>()
        val wallFloat3s = mutableMapOf<String, List<Float>>()
        val wallFloat4s = mutableMapOf<String, List<Float>>()
        val wallSamplers = mutableSetOf<String>()
        WaterPrimRenderer.applyWallBaseParams(
            colorR = 0.1f,
            colorG = 0.3f,
            colorB = 0.5f,
            wallAlpha = 0.8f,
            setFloat = { name, value -> wallFloats[name] = value },
            setFloat2 = { name, x, y -> wallFloat2s[name] = listOf(x, y) },
            setFloat3 = { name, x, y, z -> wallFloat3s[name] = listOf(x, y, z) },
            setFloat4 = { name, x, y, z, w -> wallFloat4s[name] = listOf(x, y, z, w) },
            setFallbackSampler = { name -> wallSamplers += name },
        )
        assertEquals(
            "WaterPrimRenderer.createWall must bind every sampler2d declared in prim_blend.mat",
            primBlendSamplers,
            wallSamplers,
        )
        assertEquals(listOf(1f, 0f), wallFloat2s["uRotation"])
        assertEquals(listOf(1f, 0f), wallFloat2s["uKhrRotation"])
        assertEquals(listOf(0f, 0f, 0f), wallFloat3s["uEmissive"])
        assertEquals(0f, wallFloats["uUseEmissiveMap"])
        assertEquals(listOf(0f, 0f, 1f, 1f), wallFloat4s["uKhrEmissiveXform"])
        assertEquals(listOf(1f, 0f), wallFloat2s["uKhrEmissiveRotation"])
    }

    @Test
    fun unlitMaterialKeyScalesEmissiveByStrengthAndClampsNegativeStrengthToZero() {
        val face = FaceAppearance(
            textureId = UUID.fromString("33333333-3333-3333-3333-333333333333"),
            color = floatArrayOf(1f, 1f, 1f, 0.75f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            fullbright = false,
        )

        // Null PBR keeps zero emissive channels.
        val nullPbrKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = true, pbr = null)
        assertEquals(0f, nullPbrKey.emissiveR, 1e-6f)
        assertEquals(0f, nullPbrKey.emissiveG, 1e-6f)
        assertEquals(0f, nullPbrKey.emissiveB, 1e-6f)

        // Default emissiveStrength == 1f matches raw emissive values.
        val basePbr = ResolvedPbr.resolve(null, null).copy(
            emissive = floatArrayOf(0.5f, 0.25f, 0.1f),
            emissiveStrength = 1f,
        )
        val unitStrengthKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = true, pbr = basePbr)
        assertEquals(0.5f, unitStrengthKey.emissiveR, 1e-6f)
        assertEquals(0.25f, unitStrengthKey.emissiveG, 1e-6f)
        assertEquals(0.1f, unitStrengthKey.emissiveB, 1e-6f)

        // HDR emissiveStrength > 1f scales RGB channels and separates cache entries.
        val hdrPbr = basePbr.copy(emissiveStrength = 4f)
        val hdrKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = true, pbr = hdrPbr)
        assertEquals(2.0f, hdrKey.emissiveR, 1e-6f)
        assertEquals(1.0f, hdrKey.emissiveG, 1e-6f)
        assertEquals(0.4f, hdrKey.emissiveB, 1e-6f)
        assertNotEquals(unitStrengthKey, hdrKey)

        // Negative emissiveStrength clamps to 0f, matching LitMaterial.resolveLitEmissive.
        val negativePbr = basePbr.copy(emissiveStrength = -2.5f)
        val clampedKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = true, pbr = negativePbr)
        assertEquals(0f, clampedKey.emissiveR, 1e-6f)
        assertEquals(0f, clampedKey.emissiveG, 1e-6f)
        assertEquals(0f, clampedKey.emissiveB, 1e-6f)
        assertEquals(nullPbrKey, clampedKey)
    }

    @Test
    fun faceLitBlendUnlitFallbackForwardsEmissiveMapTransformSrgbAndHdrStrength() {
        val face = FaceAppearance(
            textureId = UUID.fromString("44444444-4444-4444-4444-444444444444"),
            color = floatArrayOf(1f, 1f, 1f, 0.5f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            fullbright = false,
        )
        val lighting = Lighting(
            lightDir = floatArrayOf(0f, 0f, 1f),
            lightColor = floatArrayOf(1f, 0.95f, 0.9f),
            ambient = floatArrayOf(0.2f, 0.25f, 0.3f),
        )
        val baseKhr = TextureTransform(offsetU = 0.1f, offsetV = 0.2f, scaleU = 2f, scaleV = 3f, rotation = 0.25f)
        val emissiveKhr = TextureTransform(offsetU = 0.25f, offsetV = 0.5f, scaleU = 0.5f, scaleV = 0.75f, rotation = 1.25f)
        val pbr = ResolvedPbr.resolve(null, null).copy(
            doubleSided = true,
            emissive = floatArrayOf(0.8f, 0.4f, 0.2f),
            emissiveStrength = 3f,
        )

        val fallback = Materials.buildLitBlendUnlitFallbackArgs(
            app = face,
            texture = "base-tex",
            light = lighting,
            pbr = pbr,
            isolationKey = 123L,
            khr = baseKhr,
            baseTextureRequiresShaderSrgbDecode = true,
            allowTwoPassBlend = false,
            emissiveTexture = "emissive-tex",
            emissiveKhr = emissiveKhr,
            emissiveTextureRequiresShaderSrgbDecode = true,
        )

        assertEquals(face, fallback.app)
        assertEquals("base-tex", fallback.texture)
        assertTrue(fallback.blend)
        assertFalse(fallback.masked)
        assertTrue(fallback.outputLinear)
        assertFalse(fallback.hud)
        assertTrue(fallback.doubleSided)
        assertEquals(123L, fallback.isolationKey)
        assertEquals(pbr, fallback.pbr)
        assertEquals(baseKhr, fallback.khr)
        assertTrue(fallback.baseTextureRequiresShaderSrgbDecode)
        assertFalse(fallback.allowTwoPassBlend)
        assertEquals("emissive-tex", fallback.emissiveTexture)
        assertEquals(emissiveKhr, fallback.emissiveKhr)
        assertTrue(fallback.emissiveTextureRequiresShaderSrgbDecode)

        // Feeding the forwarded fallback arguments into UnlitMaterialKey.of preserves HDR emissive and emissive map state.
        val fallbackKey = UnlitMaterialKey.of(
            app = fallback.app,
            textureNative = 11L,
            blend = fallback.blend,
            doubleSided = fallback.doubleSided,
            twoPassBlend = fallback.allowTwoPassBlend,
            outputLinear = fallback.outputLinear,
            hud = fallback.hud,
            isolationKey = fallback.isolationKey,
            pbr = fallback.pbr,
            khrBase = fallback.khr ?: TextureTransform(),
            masked = fallback.masked,
            baseTextureRequiresShaderSrgbDecode = fallback.baseTextureRequiresShaderSrgbDecode,
            emissiveTextureNative = 99L,
            khrEmissive = fallback.emissiveKhr ?: TextureTransform(),
            emissiveTextureRequiresShaderSrgbDecode = fallback.emissiveTextureRequiresShaderSrgbDecode,
        )
        assertEquals(2.4f, fallbackKey.emissiveR, 1e-5f)
        assertEquals(1.2f, fallbackKey.emissiveG, 1e-5f)
        assertEquals(0.6f, fallbackKey.emissiveB, 1e-5f)
        assertEquals(99L, fallbackKey.emissiveNative)
        assertEquals(emissiveKhr, fallbackKey.khrEmissive)
        assertTrue(fallbackKey.emissiveTextureRequiresShaderSrgbDecode)

        // Null PBR defaults to LitMaterial.LEGACY_PRIM_PBR with zero emissive and null emissive texture.
        val legacyFallback = Materials.buildLitBlendUnlitFallbackArgs<String>(
            app = face,
            texture = null,
            light = lighting,
            pbr = null,
            isolationKey = 0L,
            khr = null,
            baseTextureRequiresShaderSrgbDecode = false,
            allowTwoPassBlend = true,
            emissiveTexture = null,
            emissiveKhr = null,
            emissiveTextureRequiresShaderSrgbDecode = false,
        )
        assertEquals(LitMaterial.LEGACY_PRIM_PBR, legacyFallback.pbr)
        assertEquals(null, legacyFallback.emissiveTexture)
        assertEquals(null, legacyFallback.emissiveKhr)
        assertFalse(legacyFallback.emissiveTextureRequiresShaderSrgbDecode)
    }

    @Test
    fun unlitMaterialKeyAndFullbrightResolutionHonorKhrMaterialsUnlit() {
        val face = FaceAppearance(
            textureId = UUID.fromString("55555555-5555-5555-5555-555555555555"),
            color = floatArrayOf(1f, 1f, 1f, 1f),
            repeatU = 1f,
            repeatV = 1f,
            glow = 0f,
            offsetU = 0f,
            offsetV = 0f,
            rotation = 0f,
            fullbright = false,
        )
        val litPbr = ResolvedPbr.resolve(null, null)
        val unlitPbr = litPbr.copy(unlit = true)

        val defaultKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = false, pbr = litPbr)
        val unlitKey = UnlitMaterialKey.of(face, textureNative = 7L, blend = false, pbr = unlitPbr)
        assertFalse(defaultKey.unlit)
        assertTrue(unlitKey.unlit)
        assertNotEquals(defaultKey, unlitKey)

        assertEquals(0f, Materials.resolveUnlitFullbright(hud = false, fullbright = false, unlit = false), 0f)
        assertEquals(1f, Materials.resolveUnlitFullbright(hud = false, fullbright = false, unlit = true), 0f)
        assertEquals(1f, Materials.resolveUnlitFullbright(hud = false, fullbright = true, unlit = false), 0f)
        assertEquals(1f, Materials.resolveUnlitFullbright(hud = true, fullbright = false, unlit = false), 0f)
    }

    @Test
    fun waterPrimWallDynamicParamsRefreshesUColorAndWaterFogOnTintAndAlphaChange() {
        val float4s = mutableMapOf<String, List<Float>>()
        var lastFogColor = floatArrayOf()
        var lastFogDensity = Float.NaN
        var lastFogKs = Float.NaN
        var lastWaterHeight = Float.NaN

        // Initial wall creation sets base uniforms including initial uColor.
        WaterPrimRenderer.applyWallBaseParams(
            colorR = 0.1f,
            colorG = 0.3f,
            colorB = 0.5f,
            wallAlpha = 0.8f,
            setFloat = { _, _ -> },
            setFloat2 = { _, _, _ -> },
            setFloat3 = { _, _, _, _ -> },
            setFloat4 = { name, x, y, z, w -> float4s[name] = listOf(x, y, z, w) },
            setFallbackSampler = { _ -> },
        )
        assertEquals(listOf(0.1f, 0.3f, 0.5f, 0.8f), float4s["uColor"])

        // Subsequent sync after llSetColor / llSetAlpha must overwrite uColor and fog color.
        WaterPrimRenderer.applyWallDynamicParams(
            colorR = 0.75f,
            colorG = 0.25f,
            colorB = 0.4f,
            wallAlpha = 0.35f,
            fogDensity = 2.0f,
            fogModifier = 0.5f,
            underwater = false,
            lightDirZ = 0.5f,
            waterLevel = 22.5f,
            setFloat4 = { name, x, y, z, w -> float4s[name] = listOf(x, y, z, w) },
            applyPrimWaterFog = { fogR, fogG, fogB, fogDensity, fogKS, waterHeight ->
                lastFogColor = floatArrayOf(fogR, fogG, fogB)
                lastFogDensity = fogDensity
                lastFogKs = fogKS
                lastWaterHeight = waterHeight
            },
        )
        assertEquals(listOf(0.75f, 0.25f, 0.4f, 0.35f), float4s["uColor"])
        assertEquals(0.75f, lastFogColor[0], 1e-6f)
        assertEquals(0.25f, lastFogColor[1], 1e-6f)
        assertEquals(0.4f, lastFogColor[2], 1e-6f)
        assertEquals(2.0f, lastFogDensity, 1e-6f)
        assertEquals(2.0f, lastFogKs, 1e-6f)
        assertEquals(22.5f, lastWaterHeight, 1e-6f)

        // Underwater sync with another tint/opacity change updates uColor, applies modified fog density,
        // and clamps lightDirZ to 0.3f for fogKS.
        WaterPrimRenderer.applyWallDynamicParams(
            colorR = 0.05f,
            colorG = 0.6f,
            colorB = 0.9f,
            wallAlpha = 0.95f,
            fogDensity = 2.0f,
            fogModifier = 0.5f,
            underwater = true,
            lightDirZ = 0.1f,
            waterLevel = 24.0f,
            setFloat4 = { name, x, y, z, w -> float4s[name] = listOf(x, y, z, w) },
            applyPrimWaterFog = { fogR, fogG, fogB, fogDensity, fogKS, waterHeight ->
                lastFogColor = floatArrayOf(fogR, fogG, fogB)
                lastFogDensity = fogDensity
                lastFogKs = fogKS
                lastWaterHeight = waterHeight
            },
        )
        assertEquals(listOf(0.05f, 0.6f, 0.9f, 0.95f), float4s["uColor"])
        assertEquals(0.05f, lastFogColor[0], 1e-6f)
        assertEquals(0.6f, lastFogColor[1], 1e-6f)
        assertEquals(0.9f, lastFogColor[2], 1e-6f)
        val expectedUnderwaterDensity = WaterFog.modifiedWaterFogDensity(2.0, 0.5, true).toFloat()
        assertEquals(expectedUnderwaterDensity, lastFogDensity, 1e-6f)
        assertEquals(1f / 0.3f, lastFogKs, 1e-6f)
        assertEquals(24.0f, lastWaterHeight, 1e-6f)
    }
}
