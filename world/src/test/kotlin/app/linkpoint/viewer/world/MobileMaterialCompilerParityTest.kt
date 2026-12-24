package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import com.google.android.filament.filamat.MaterialBuilder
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
    fun mapSpecularAmbientOcclusionMapsCaseInsensitively() {
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.NONE,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("none"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.NONE,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("NONE"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.SIMPLE,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("simple"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.SIMPLE,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("Simple"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.BENT_NORMALS,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("bentNormals"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.BENT_NORMALS,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("BENTNORMALS"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.BENT_NORMALS,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("bent_normals"),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.BENT_NORMALS,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion(" BENT_NORMALS "),
        )
        assertEquals(
            MaterialBuilder.SpecularAmbientOcclusion.NONE,
            MobileMaterialCompiler.mapSpecularAmbientOcclusion("unknown"),
        )
    }

    @Test
    fun mapBlendingMapsPostLightingBlendingModes() {
        assertEquals(MaterialBuilder.BlendingMode.ADD, MobileMaterialCompiler.mapBlending("add"))
        assertEquals(MaterialBuilder.BlendingMode.ADD, MobileMaterialCompiler.mapBlending("ADD"))
        assertEquals(MaterialBuilder.BlendingMode.TRANSPARENT, MobileMaterialCompiler.mapBlending("transparent"))
        assertEquals(MaterialBuilder.BlendingMode.OPAQUE, MobileMaterialCompiler.mapBlending("opaque"))
        assertEquals(MaterialBuilder.BlendingMode.MASKED, MobileMaterialCompiler.mapBlending("masked"))
        assertEquals(MaterialBuilder.BlendingMode.FADE, MobileMaterialCompiler.mapBlending("fade"))
        assertEquals(MaterialBuilder.BlendingMode.MULTIPLY, MobileMaterialCompiler.mapBlending("multiply"))
        assertEquals(MaterialBuilder.BlendingMode.SCREEN, MobileMaterialCompiler.mapBlending("screen"))
    }

    @Test
    fun canonicalLitMaterialsMapToExpectedBuilderEnums() {
        val depthWritingPostBlend = mapOf(
            "prim_lit.mat" to MaterialBuilder.BlendingMode.TRANSPARENT,
            "prim_lit_mask.mat" to MaterialBuilder.BlendingMode.TRANSPARENT,
            "terrain.mat" to MaterialBuilder.BlendingMode.TRANSPARENT,
            "prim_mirror.mat" to MaterialBuilder.BlendingMode.TRANSPARENT,
        )

        for ((name, expectedMode) in depthWritingPostBlend) {
            val parsed = MatFileParser.parse(expandedMat(name))
            assertTrue("$name: specularAntiAliasing must be true", parsed.specularAntiAliasing)
            assertTrue("$name: multiBounceAmbientOcclusion must be true", parsed.multiBounceAmbientOcclusion)
            assertEquals(
                "$name: specularAmbientOcclusion must map to BENT_NORMALS",
                MaterialBuilder.SpecularAmbientOcclusion.BENT_NORMALS,
                MobileMaterialCompiler.mapSpecularAmbientOcclusion(parsed.specularAmbientOcclusion!!),
            )
            assertEquals(
                "$name: reflections must map to SCREEN_SPACE",
                MaterialBuilder.ReflectionMode.SCREEN_SPACE,
                MobileMaterialCompiler.mapReflectionMode(parsed.reflections),
            )
            assertEquals(
                "$name: postLightingBlending must map to $expectedMode",
                expectedMode,
                MobileMaterialCompiler.mapBlending(parsed.postLightingBlending!!),
            )
        }

        for (name in listOf("prim_lit_blend.mat", "prim_lit_blend_2pass.mat")) {
            val parsed = MatFileParser.parse(expandedMat(name))
            assertTrue("$name: specularAntiAliasing must be true", parsed.specularAntiAliasing)
            assertFalse("$name: multiBounceAmbientOcclusion must be false", parsed.multiBounceAmbientOcclusion)
            assertNull("$name: specularAmbientOcclusion must be omitted", parsed.specularAmbientOcclusion)
            assertEquals(
                "$name: reflections must map to DEFAULT",
                MaterialBuilder.ReflectionMode.DEFAULT,
                MobileMaterialCompiler.mapReflectionMode(parsed.reflections),
            )
            assertEquals(
                "$name: postLightingBlending must map to ADD",
                MaterialBuilder.BlendingMode.ADD,
                MobileMaterialCompiler.mapBlending(parsed.postLightingBlending!!),
            )
        }

        val waterLit = MatFileParser.parse(expandedMat("water_lit.mat"))
        assertTrue("water_lit.mat: specularAntiAliasing must be true", waterLit.specularAntiAliasing)
        assertFalse("water_lit.mat: multiBounceAmbientOcclusion must be false", waterLit.multiBounceAmbientOcclusion)
        assertNull("water_lit.mat: specularAmbientOcclusion must be omitted", waterLit.specularAmbientOcclusion)
        assertEquals(
            "water_lit.mat: reflections must map to SCREEN_SPACE",
            MaterialBuilder.ReflectionMode.SCREEN_SPACE,
            MobileMaterialCompiler.mapReflectionMode(waterLit.reflections),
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

        val oldKey = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialBuilder.TargetApi.OPENGL.name, oldSrc)
        val newKey = MobileMaterialCompiler.cacheFileName("prim_lit", MaterialBuilder.TargetApi.OPENGL.name, newSrc)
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

            val pruned = MobileMaterialCompiler.pruneStaleCache(cacheDir, MaterialBuilder.TargetApi.OPENGL.name)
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
    fun forwardAlphaToCoverageForwardsTrueWhenEnabledAndFalseWhenOmittedOrDisabled() {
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
        var forwardedEnabled: Boolean? = null
        MobileMaterialCompiler.forwardAlphaToCoverage(enabledParsed) { forwardedEnabled = it }
        assertEquals(true, forwardedEnabled)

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
        var forwardedDisabled: Boolean? = null
        MobileMaterialCompiler.forwardAlphaToCoverage(disabledParsed) { forwardedDisabled = it }
        assertEquals(false, forwardedDisabled)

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
        var forwardedOmitted: Boolean? = null
        MobileMaterialCompiler.forwardAlphaToCoverage(omittedParsed) { forwardedOmitted = it }
        assertEquals(false, forwardedOmitted)
    }

    @Test
    fun canonicalMaskedMaterialsEnableAlphaToCoverageWithDerivativeSharpening() {
        for (name in listOf("prim_lit_mask.mat", "prim_mask.mat")) {
            val expanded = expandedMat(name)
            val parsed = MatFileParser.parse(expanded)
            assertEquals("$name: blending must be masked", MaterialBuilder.BlendingMode.MASKED, MobileMaterialCompiler.mapBlending(parsed.blending))
            assertEquals("$name: maskThreshold default must remain 0.5", 0.5f, parsed.maskThreshold!!, 1e-6f)
            assertTrue("$name: alphaToCoverage must be true", parsed.alphaToCoverage)

            var forwarded: Boolean? = null
            MobileMaterialCompiler.forwardAlphaToCoverage(parsed) { forwarded = it }
            assertEquals("$name: MobileMaterialCompiler must forward alphaToCoverage=true", true, forwarded)

            assertTrue(
                "$name: fragment shader must apply derivative alpha sharpening around getMaskThreshold() with 1e-4 epsilon",
                parsed.fragmentCode.contains("(c.a - getMaskThreshold()) / max(fwidth(c.a), 1e-4) + 0.5"),
            )
            assertTrue(
                "$name: sharpened alpha must be clamped to [0.0, 1.0]",
                parsed.fragmentCode.contains("clamp(") && parsed.fragmentCode.contains("sharpenedAlpha"),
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
            var forwarded: Boolean? = null
            MobileMaterialCompiler.forwardAlphaToCoverage(parsed) { forwarded = it }
            assertEquals("$name: MobileMaterialCompiler must keep alphaToCoverage=false", false, forwarded)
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

        val oldKey = MobileMaterialCompiler.cacheFileName("prim_mask", MaterialBuilder.TargetApi.OPENGL.name, withoutA2c)
        val newKey = MobileMaterialCompiler.cacheFileName("prim_mask", MaterialBuilder.TargetApi.OPENGL.name, withA2c)
        assertNotEquals("Enabling alphaToCoverage must invalidate filamat_cache filename", oldKey, newKey)
    }

    @Test
    fun mapRefractionModeAndTypeMapCaseInsensitively() {
        assertEquals(
            MaterialBuilder.RefractionMode.NONE,
            MobileMaterialCompiler.mapRefractionMode("none"),
        )
        assertEquals(
            MaterialBuilder.RefractionMode.CUBEMAP,
            MobileMaterialCompiler.mapRefractionMode("cubemap"),
        )
        assertEquals(
            MaterialBuilder.RefractionMode.CUBEMAP,
            MobileMaterialCompiler.mapRefractionMode("CUBEMAP"),
        )
        assertEquals(
            MaterialBuilder.RefractionMode.SCREEN_SPACE,
            MobileMaterialCompiler.mapRefractionMode("screenspace"),
        )
        assertEquals(
            MaterialBuilder.RefractionMode.SCREEN_SPACE,
            MobileMaterialCompiler.mapRefractionMode("SCREEN_SPACE"),
        )
        assertEquals(
            MaterialBuilder.RefractionMode.NONE,
            MobileMaterialCompiler.mapRefractionMode("unknown"),
        )

        assertEquals(
            MaterialBuilder.RefractionType.SOLID,
            MobileMaterialCompiler.mapRefractionType("solid"),
        )
        assertEquals(
            MaterialBuilder.RefractionType.SOLID,
            MobileMaterialCompiler.mapRefractionType("SOLID"),
        )
        assertEquals(
            MaterialBuilder.RefractionType.THIN,
            MobileMaterialCompiler.mapRefractionType("thin"),
        )
        assertEquals(
            MaterialBuilder.RefractionType.THIN,
            MobileMaterialCompiler.mapRefractionType("THIN"),
        )
        assertEquals(
            MaterialBuilder.RefractionType.SOLID,
            MobileMaterialCompiler.mapRefractionType("unknown"),
        )
    }

    @Test
    fun primLitRefractParsesRefractionDirectivesAndInvalidatesCacheKey() {
        val parsed = MatFileParser.parse(expandedMat("prim_lit_refract.mat"))
        assertEquals("opaque", parsed.blending)
        assertFalse("prim_lit_refract.mat must keep doubleSided : false", parsed.doubleSided)
        assertTrue("prim_lit_refract.mat must enable specularAntiAliasing", parsed.specularAntiAliasing)
        assertEquals(
            MaterialBuilder.BlendingMode.ADD,
            MobileMaterialCompiler.mapBlending(parsed.postLightingBlending!!),
        )
        assertEquals(
            MaterialBuilder.RefractionMode.SCREEN_SPACE,
            MobileMaterialCompiler.mapRefractionMode(parsed.refractionMode),
        )
        assertEquals(
            MaterialBuilder.RefractionType.SOLID,
            MobileMaterialCompiler.mapRefractionType(parsed.refractionType),
        )

        val baseSrc = """
            material {
                name : prim_lit_refract,
                shadingModel : lit,
                blending : opaque,
                refractionMode : screenspace,
                refractionType : solid
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
        """.trimIndent()
        val thinSrc = baseSrc.replace("refractionType : solid", "refractionType : thin")
        val noRefractSrc = baseSrc.replace("refractionMode : screenspace", "refractionMode : none")
        val baseKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialBuilder.TargetApi.OPENGL.name, baseSrc)
        val thinKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialBuilder.TargetApi.OPENGL.name, thinSrc)
        val noRefractKey = MobileMaterialCompiler.cacheFileName("prim_lit_refract", MaterialBuilder.TargetApi.OPENGL.name, noRefractSrc)
        assertNotEquals("Changing refractionType must invalidate filamat_cache filename", baseKey, thinKey)
        assertNotEquals("Changing refractionMode must invalidate filamat_cache filename", baseKey, noRefractKey)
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
        assertEquals(
            MaterialBuilder.BlendingMode.TRANSPARENT,
            MobileMaterialCompiler.mapBlending(opaque.postLightingBlending!!),
        )

        val masked = MatFileParser.parse(expandedMat("avatar_skin_sss_mask.mat"))
        assertEquals("subsurface", masked.shadingModel)
        assertEquals("masked", masked.blending)
        assertEquals("object", masked.vertexDomain)
        assertFalse("avatar_skin_sss_mask.mat must keep doubleSided : false", masked.doubleSided)
        assertTrue("avatar_skin_sss_mask.mat must enable alphaToCoverage", masked.alphaToCoverage)
        assertTrue("avatar_skin_sss_mask.mat must enable specularAntiAliasing", masked.specularAntiAliasing)
        assertEquals(
            MaterialBuilder.BlendingMode.TRANSPARENT,
            MobileMaterialCompiler.mapBlending(masked.postLightingBlending!!),
        )
    }
}
