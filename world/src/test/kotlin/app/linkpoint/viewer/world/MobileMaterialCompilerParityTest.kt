package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Pure-JVM behavioral tests verifying runtime parity in [MobileMaterialCompiler] for
 * `postLightingBlending`, `specularAntiAliasing`, `specularAmbientOcclusion`, and
 * `multiBounceAmbientOcclusion`.
 */
class MobileMaterialCompilerParityTest {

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

    private fun expandedMat(name: String): String {
        val dir = materialsDir()
        val file = File(dir, name)
        assertTrue("$name missing under $dir", file.isFile)
        return MatFileParser.expandIncludes(file.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun canonicalLitMaterialsParseExpectedDirectives() {
        val depthWritingPostBlend = mapOf(
            "prim_lit.mat" to "transparent",
            "prim_lit_mask.mat" to "transparent",
            "terrain.mat" to "transparent",
            "prim_mirror.mat" to "transparent",
        )

        for ((name, expectedMode) in depthWritingPostBlend) {
            val parsed = MatFileParser.parse(expandedMat(name))
            assertTrue("$name: specularAntiAliasing must be true", parsed.specularAntiAliasing)
            assertTrue("$name: multiBounceAmbientOcclusion must be true", parsed.multiBounceAmbientOcclusion)
            assertEquals(
                "$name: specularAmbientOcclusion must be bentNormals",
                "bentNormals",
                parsed.specularAmbientOcclusion,
            )
            val expectedReflections = if (name == "terrain.mat") "default" else "screenspace"
            assertEquals(
                "$name: reflections must be $expectedReflections",
                expectedReflections,
                parsed.reflections,
            )
            assertEquals(
                "$name: postLightingBlending must be $expectedMode",
                expectedMode,
                parsed.postLightingBlending,
            )
        }

        for (name in listOf("prim_lit_blend.mat", "prim_lit_blend_2pass.mat")) {
            val parsed = MatFileParser.parse(expandedMat(name))
            assertTrue("$name: specularAntiAliasing must be true", parsed.specularAntiAliasing)
            assertFalse("$name: multiBounceAmbientOcclusion must be false", parsed.multiBounceAmbientOcclusion)
            assertNull("$name: specularAmbientOcclusion must be omitted", parsed.specularAmbientOcclusion)
            assertEquals(
                "$name: reflections must be default",
                "default",
                parsed.reflections,
            )
            assertEquals(
                "$name: postLightingBlending must be add",
                "add",
                parsed.postLightingBlending,
            )
        }

        val waterLit = MatFileParser.parse(expandedMat("water_lit.mat"))
        assertTrue("water_lit.mat: specularAntiAliasing must be true", waterLit.specularAntiAliasing)
        assertFalse("water_lit.mat: multiBounceAmbientOcclusion must be false", waterLit.multiBounceAmbientOcclusion)
        assertNull("water_lit.mat: specularAmbientOcclusion must be omitted", waterLit.specularAmbientOcclusion)
        assertEquals(
            "water_lit.mat: reflections must be default",
            "default",
            waterLit.reflections,
        )
        assertNull("water_lit.mat: postLightingBlending must be omitted", waterLit.postLightingBlending)
    }

    @Test
    fun cacheFileNameInvalidatesWhenSpecularAaAoDirectivesChange() {
        val oldSrc = """
            material {
                name : prim_lit,
                shadingModel : lit,
                blending : opaque,
                postLightingBlending : transparent
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
        """.trimIndent()
        val newSrc = """
            material {
                name : prim_lit,
                shadingModel : lit,
                blending : opaque,
                postLightingBlending : transparent,
                specularAntiAliasing : true,
                specularAmbientOcclusion : bentNormals,
                multiBounceAmbientOcclusion : true
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
        """.trimIndent()

        val oldKey = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialTargetApi.OPENGL.name, oldSrc)
        val newKey = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialTargetApi.OPENGL.name, newSrc)
        assertNotEquals("Updated .mat directives must invalidate filamat_cache filename", oldKey, newKey)
    }

    @Test
    fun updateMaxCacheBytesAndReclaimCacheBytesEnforceTierCapAndEvictOldestFilamatFirst() {
        val cacheDir = java.nio.file.Files.createTempDirectory("filamat_cache_tier_test").toFile()
        val previousCap = MobileMaterialCompiler.maxCacheBytes
        try {
            val tmpFile = File(cacheDir, "leftover.filamat.tmp").apply {
                writeBytes(ByteArray(128))
                val _ = setLastModified(1_000L)
            }
            val oldest = File(cacheDir, "a_opengl_v${MobileMaterialCompiler.FILAMENT_VERSION}_1111.filamat").apply {
                writeBytes(ByteArray(512))
                val _ = setLastModified(2_000L)
            }
            val middle = File(cacheDir, "b_opengl_v${MobileMaterialCompiler.FILAMENT_VERSION}_2222.filamat").apply {
                writeBytes(ByteArray(512))
                val _ = setLastModified(3_000L)
            }
            val newest = File(cacheDir, "c_opengl_v${MobileMaterialCompiler.FILAMENT_VERSION}_3333.filamat").apply {
                writeBytes(ByteArray(512))
                val _ = setLastModified(4_000L)
            }

            MobileMaterialCompiler.updateMaxCacheBytes(1_024L)
            assertEquals(1_024L, MobileMaterialCompiler.maxCacheBytes)

            val pruned = MobileMaterialCompiler.pruneStaleCache(cacheDir, MaterialTargetApi.OPENGL.name)
            assertTrue("Stale .tmp and oldest .filamat must be pruned to fit 1024-byte cap", pruned >= 2)
            assertTrue(!tmpFile.exists())
            assertTrue(!oldest.exists())
            assertTrue(middle.exists())
            assertTrue(newest.exists())

            val reclaimed = MobileMaterialCompiler.reclaimCacheBytes(cacheDir, 512L)
            assertEquals(1, reclaimed.filesRemoved)
            assertEquals(512L, reclaimed.bytesFreed)
            assertTrue("Middle .filamat must be reclaimed before newest", !middle.exists())
            assertTrue("Newest .filamat must remain after freeing 512 bytes", newest.exists())
        } finally {
            MobileMaterialCompiler.updateMaxCacheBytes(previousCap)
            val _ = cacheDir.deleteRecursively()
        }
    }

    @Test
    fun matFileParserParsesAlphaToCoverageWhenEnabledDisabledOrOmitted() {
        val enabledParsed = MatFileParser.parse(
            """
            material {
                name : test_masked_a2c,
                shadingModel : lit,
                blending : masked,
                maskThreshold : 0.5,
                alphaToCoverage : true
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
            """.trimIndent(),
        )
        assertTrue(enabledParsed.alphaToCoverage)

        val disabledParsed = MatFileParser.parse(
            """
            material {
                name : test_masked_no_a2c,
                shadingModel : lit,
                blending : masked,
                maskThreshold : 0.5,
                alphaToCoverage : false
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
            """.trimIndent(),
        )
        assertFalse(disabledParsed.alphaToCoverage)

        val omittedParsed = MatFileParser.parse(
            """
            material {
                name : test_opaque_default,
                shadingModel : lit,
                blending : opaque
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
            """.trimIndent(),
        )
        assertFalse(omittedParsed.alphaToCoverage)
    }

    @Test
    fun canonicalMaskedMaterialsEnableAlphaToCoverageWithDerivativeSharpening() {
        val litAndSubsurfaceMasked = listOf(
            "prim_lit_mask.mat",
            "prim_lit_mask_instanced.mat",
            "prim_lit_mask_low.mat",
            "prim_lit_mask_low_instanced.mat",
            "prim_lit_ext_mask.mat",
            "prim_lit_ext_mask_instanced.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_mask_instanced.mat",
            "prim_lit_ext_proj_mask.mat",
            "prim_lit_ext_proj_mask_instanced.mat",
            "prim_lit_ext_fl2_mask.mat",
            "prim_lit_ext_fl2_mask_instanced.mat",
            "prim_lit_ext_fl3_mask.mat",
            "prim_lit_ext_fl3_mask_instanced.mat",
            "avatar_skin_sss_mask.mat",
        )
        val unlitMasked = listOf(
            "prim_mask.mat",
            "prim_mask_instanced.mat",
        )
        val expectedMasked = (litAndSubsurfaceMasked + unlitMasked).toSet()
        val discoveredMasked = materialsDir()
            .listFiles { file -> file.isFile && file.extension == "mat" }
            ?.filter { file -> MatFileParser.parse(expandedMat(file.name)).blending == "masked" }
            ?.map { it.name }
            ?.toSet()
            .orEmpty()
        assertEquals(
            "All masked .mat files in materials/ must be explicitly covered by this parity test",
            expectedMasked,
            discoveredMasked,
        )

        for (name in litAndSubsurfaceMasked + unlitMasked) {
            val expanded = expandedMat(name)
            val parsed = MatFileParser.parse(expanded)
            assertEquals("$name: blending must be masked", "masked", parsed.blending)
            assertEquals("$name: maskThreshold default must remain 0.5", 0.5f, parsed.maskThreshold!!, 1e-6f)
            assertTrue("$name: alphaToCoverage must be true", parsed.alphaToCoverage)

            val expectedBaseColor = if (name in unlitMasked) {
                "material.baseColor = vec4(outColor, c.a);"
            } else {
                "material.baseColor = vec4(c.rgb, c.a);"
            }
            assertTrue(
                "$name: fragment shader must pass raw c.a into material.baseColor and rely on Filament applyAlphaMask",
                parsed.fragmentCode.contains(expectedBaseColor),
            )
            assertFalse(
                "$name: fragment shader must not manually pre-sharpen alpha with sharpenedAlpha",
                parsed.fragmentCode.contains("sharpenedAlpha"),
            )
            assertFalse(
                "$name: fragment shader must not manually compute fwidth(c.a) (Filament applyAlphaMask handles derivative sharpening)",
                parsed.fragmentCode.contains("fwidth(c.a)"),
            )
        }
    }

    @Test
    fun canonicalOpaqueAndTransparentMaterialsLeaveAlphaToCoverageDisabled() {
        val nonMaskedMaterials = listOf(
            "prim_lit.mat",
            "prim.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_blend.mat",
            "prim_blend_2pass.mat",
        )
        for (name in nonMaskedMaterials) {
            val parsed = MatFileParser.parse(expandedMat(name))
            assertFalse("$name: non-masked material must not enable alphaToCoverage", parsed.alphaToCoverage)
        }
    }

    @Test
    fun cacheFileNameInvalidatesWhenAlphaToCoverageDirectiveChanges() {
        val withoutA2c = """
            material {
                name : prim_mask,
                shadingModel : unlit,
                blending : masked,
                maskThreshold : 0.5
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
        """.trimIndent()
        val withA2c = """
            material {
                name : prim_mask,
                shadingModel : unlit,
                blending : masked,
                maskThreshold : 0.5,
                alphaToCoverage : true
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
        """.trimIndent()

        val oldKey = MobileMaterialCompiler.cacheFileName("prim_mask", MaterialTargetApi.OPENGL.name, withoutA2c)
        val newKey = MobileMaterialCompiler.cacheFileName("prim_mask", MaterialTargetApi.OPENGL.name, withA2c)
        assertNotEquals("Enabling alphaToCoverage must invalidate filamat_cache filename", oldKey, newKey)
    }

    @Test
    fun primLitRefractParsesRefractionDirectivesAndInvalidatesCacheKey() {
        val parsed = MatFileParser.parse(expandedMat("prim_lit_refract.mat"))
        assertEquals("opaque", parsed.blending)
        assertFalse("prim_lit_refract.mat must keep doubleSided : false", parsed.doubleSided)
        assertTrue("prim_lit_refract.mat must enable specularAntiAliasing", parsed.specularAntiAliasing)
        assertEquals("transparent", parsed.postLightingBlending)
        assertEquals("screenspace", parsed.refractionMode)
        assertEquals("solid", parsed.refractionType)

        val baseSrc = """
            material {
                name : prim_lit_refract,
                shadingModel : lit,
                blending : opaque,
                postLightingBlending : transparent,
                refractionMode : screenspace,
                refractionType : solid
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
        """.trimIndent()
        val thinSrc = baseSrc.replace("refractionType : solid", "refractionType : thin")
        val noRefractSrc = baseSrc.replace("refractionMode : screenspace", "refractionMode : none")
        val addPostBlendSrc = baseSrc.replace("postLightingBlending : transparent", "postLightingBlending : add")
        val baseKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialTargetApi.OPENGL.name, baseSrc)
        val thinKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialTargetApi.OPENGL.name, thinSrc)
        val noRefractKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialTargetApi.OPENGL.name, noRefractSrc)
        val addPostBlendKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialTargetApi.OPENGL.name, addPostBlendSrc)
        assertNotEquals("Changing refractionType must invalidate filamat_cache filename", baseKey, thinKey)
        assertNotEquals("Changing refractionMode must invalidate filamat_cache filename", baseKey, noRefractKey)
        assertNotEquals("Changing postLightingBlending must invalidate filamat_cache filename", baseKey, addPostBlendKey)
    }

    @Test
    fun avatarSkinSubsurfaceMaterialsParseSubsurfaceShadingAndVariantFiltersCleanly() {
        val opaque = MatFileParser.parse(expandedMat("avatar_skin_sss.mat"))
        assertEquals("subsurface", opaque.shadingModel)
        assertEquals("opaque", opaque.blending)
        assertEquals("object", opaque.vertexDomain)
        assertFalse("avatar_skin_sss.mat must keep doubleSided : false", opaque.doubleSided)
        assertFalse("avatar_skin_sss.mat must not enable alphaToCoverage", opaque.alphaToCoverage)
        assertTrue("avatar_skin_sss.mat must enable specularAntiAliasing", opaque.specularAntiAliasing)
        assertEquals("transparent", opaque.postLightingBlending)

        val masked = MatFileParser.parse(expandedMat("avatar_skin_sss_mask.mat"))
        assertEquals("subsurface", masked.shadingModel)
        assertEquals("masked", masked.blending)
        assertEquals("object", masked.vertexDomain)
        assertFalse("avatar_skin_sss_mask.mat must keep doubleSided : false", masked.doubleSided)
        assertTrue("avatar_skin_sss_mask.mat must enable alphaToCoverage", masked.alphaToCoverage)
        assertTrue("avatar_skin_sss_mask.mat must enable specularAntiAliasing", masked.specularAntiAliasing)
        assertEquals("transparent", masked.postLightingBlending)
    }

    @Test
    fun blendedAndRefractivePrimShadersDeclareTransparentShadowAndNonPrimShadersOmitIt() {
        val expectedTransparentShadowMaterials = listOf(
            "prim_lit_refract.mat",
            "prim_lit_refract_thin.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_blend_instanced.mat",
            "prim_lit_blend_2pass_instanced.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_blend_2pass.mat",
            "prim_lit_ext_fl2_blend.mat",
            "prim_lit_ext_fl2_blend_2pass.mat",
            "prim_lit_ext_fl3_blend.mat",
            "prim_lit_ext_fl3_blend_2pass.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
            "prim_lit_ext_proj_blend.mat",
            "prim_lit_ext_proj_blend_2pass.mat",
            "prim_blend.mat",
            "prim_blend_2pass.mat",
            "prim_blend_instanced.mat",
            "prim_blend_2pass_instanced.mat",
        )
        assertEquals(20, expectedTransparentShadowMaterials.size)

        for (fileName in expectedTransparentShadowMaterials) {
            val parsed = MatFileParser.parse(expandedMat(fileName))
            assertTrue("$fileName must declare transparentShadow : true", parsed.transparentShadow)
        }

        // Preserve baseColor.a opacity and transmission writes required by Filament's stochastic transparent shadow pass.
        val refractExpanded = expandedMat("prim_lit_refract.mat")
        assertTrue(refractExpanded.contains("material.baseColor = vec4(c.rgb, c.a);"))
        assertTrue(refractExpanded.contains("material.transmission = clamp(transmission, 0.0, 1.0);"))
        val litBlendExpanded = expandedMat("prim_lit_blend.mat")
        assertTrue(litBlendExpanded.contains("material.baseColor = vec4(c.rgb * c.a, c.a);"))
        val unlitBlendExpanded = expandedMat("prim_blend.mat")
        assertTrue(unlitBlendExpanded.contains("material.baseColor = vec4(outColor * c.a, c.a);"))

        // Non-prim / non-shadow-casting shaders must keep transparentShadow disabled.
        val nonTargetMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim.mat",
            "prim_mask.mat",
            "prim_mirror.mat",
            "flat.mat",
            "particle.mat",
            "particle_add.mat",
            "sky.mat",
            "clouds.mat",
            "water.mat",
            "water_lit.mat",
        )
        for (fileName in nonTargetMaterials) {
            val parsed = MatFileParser.parse(expandedMat(fileName))
            assertFalse("$fileName must not enable transparentShadow", parsed.transparentShadow)
        }
    }
}
