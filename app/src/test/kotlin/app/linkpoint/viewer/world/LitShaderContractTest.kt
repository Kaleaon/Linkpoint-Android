package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.SpotProjector
import app.linkpoint.core.scene.Vec3
import com.google.android.filament.Material
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Contract guards for all unified lit PBR Filament shaders (serving both static
 * and GPU-skinned faces: opaque, masked, and blended) and double-sided support
 * across all five prim/mesh Filament materials:
 *
 * - Filament's `prepareMaterial(material)` transforms `material.normal` from
 *   tangent space to world space (`shading_normal`). Any `material.normal`
 *   assignment after `prepareMaterial(material)` is ignored by Filament's
 *   directional and IBL lighting calculations, so normal map sampling must
 *   happen strictly before `prepareMaterial(material)`.
 * - Normal map samples are linear data and must never be sRGB-decoded.
 * - `material.emissive` uses exposure weight `1.0` and `material.postLightingColor.rgb`
 *   is scaled by `getExposure()` so glTF emissive textures, TextureEntry glow,
 *   emissive alpha masks, spot-light projectors, analytic amblit, and underwater
 *   fog scale in lockstep with adaptive camera exposure while preserving `1.0x`
 *   output at `0.0 EV`.
 * - All five prim/mesh materials (`prim_lit`, `prim_lit_mask`, `prim_lit_blend`,
 *   `prim`, `prim_blend`) explicitly declare `doubleSided : false` so `matc`
 *   emits `MAT_DOSS=0x01` (`MaterialDoubleSidedSet`, enabling runtime
 *   `MaterialInstance.setDoubleSided` and the `_doubleSided` uniform) while
 *   keeping `MAT_DOSI=0x00` (`MaterialDoubleSided`, single-sided default) and
 *   `MAT_CUMO=0x02` (back-face culling default).
 */
class LitShaderContractTest {

    private data class LitShaderSpec(
        val fileName: String,
        val normalUseFlag: String,
        val normalSampler: String,
    )

    private val litShaders = listOf(
        LitShaderSpec("prim_lit.mat", "materialParams.uUseNormalMap > 0.5", "materialParams_uNormalMap"),
        LitShaderSpec("prim_lit_mask.mat", "materialParams.uUseNormalMap > 0.5", "materialParams_uNormalMap"),
        LitShaderSpec("prim_lit_blend.mat", "materialParams.uUseNormalMap > 0.5", "materialParams_uNormalMap"),
        LitShaderSpec("prim_lit_blend_2pass.mat", "materialParams.uUseNormalMap > 0.5", "materialParams_uNormalMap"),
        LitShaderSpec("prim_lit_refract.mat", "materialParams.uUseNormalMap > 0.5", "materialParams_uNormalMap"),
        LitShaderSpec("prim_lit_refract_thin.mat", "materialParams.uUseNormalMap > 0.5", "materialParams_uNormalMap"),
    )

    private val primMaterials = listOf(
        "prim_lit",
        "prim_lit_mask",
        "prim_lit_blend",
        "prim_lit_ext",
        "prim_lit_ext_instanced",
        "prim_lit_ext_mask",
        "prim_lit_ext_mask_instanced",
        "prim_lit_ext_blend",
        "prim_lit_ext_probe",
        "prim_lit_ext_probe_instanced",
        "prim_lit_ext_probe_mask",
        "prim_lit_ext_probe_mask_instanced",
        "prim_lit_ext_probe_blend",
        "prim_lit_ext_proj",
        "prim_lit_ext_proj_instanced",
        "prim_lit_ext_proj_mask",
        "prim_lit_ext_proj_mask_instanced",
        "prim_lit_ext_proj_blend",
        "prim_lit_refract",
        "prim_lit_refract_thin",
        "prim",
        "prim_mask",
        "prim_blend",
    )

    private val ssrLitMaterials = setOf(
        "prim_lit_instanced",
        "prim_lit_mask_instanced",
        "prim_lit",
        "prim_lit_mask",
        "prim_lit_ext",
        "prim_lit_ext_instanced",
        "prim_lit_ext_mask",
        "prim_lit_ext_mask_instanced",
        "prim_lit_ext_probe",
        "prim_lit_ext_probe_instanced",
        "prim_lit_ext_probe_mask",
        "prim_lit_ext_probe_mask_instanced",
        "prim_lit_ext_proj",
        "prim_lit_ext_proj_instanced",
        "prim_lit_ext_proj_mask",
        "prim_lit_ext_proj_mask_instanced",
        "prim_mirror",
    )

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

    private fun assetsMaterialsDir(): File {
        val candidates = listOfNotNull(
            System.getProperty("linkpoint.generated.materials.dir")?.let(::File),
            File("build/generated/assets/materials"),
            File("app/build/generated/assets/materials"),
            File("../app/build/generated/assets/materials"),
            File("src/main/assets/materials"),
            File("app/src/main/assets/materials"),
            File("../app/src/main/assets/materials"),
        )
        return candidates.firstOrNull { it.isDirectory } ?: throw AssertionError("generated assets/materials dir not found; tried: ${candidates.joinToString()}")
    }

    private fun mat(name: String): String {
        val dir = materialsDir()
        val f = File(dir, name)
        assertTrue("$name missing under $dir", f.isFile)
        return MatFileParser.expandIncludes(f.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    private fun extractMaterialHeaderBlock(rawMat: String): String {
        val withoutLineComments = rawMat.lines().joinToString("\n") { line ->
            val commentIdx = line.indexOf("//")
            if (commentIdx >= 0) line.substring(0, commentIdx) else line
        }
        val match = Regex("""\bmaterial\s*\{""").find(withoutLineComments)
            ?: throw AssertionError("material { ... } header block not found")
        val openBrace = match.range.last
        var depth = 0
        for (i in openBrace until withoutLineComments.length) {
            when (withoutLineComments[i]) {
                '{' -> depth++

                '}' -> {
                    depth--
                    if (depth == 0) {
                        return withoutLineComments.substring(openBrace + 1, i)
                    }
                }
            }
        }
        throw AssertionError("Unterminated material { ... } header block")
    }

    private fun parseFilamatChunks(bytes: ByteArray): Map<String, ByteArray> {
        val chunks = LinkedHashMap<String, ByteArray>()
        var offset = 0
        while (offset < bytes.size) {
            assertTrue("Truncated chunk header at offset $offset", offset + 12 <= bytes.size)
            val tagChars = CharArray(8) { idx -> bytes[offset + 7 - idx].toInt().toChar() }
            val tag = String(tagChars)
            val size = ByteBuffer.wrap(bytes, offset + 8, 4).order(ByteOrder.LITTLE_ENDIAN).int
            assertTrue("Invalid chunk size $size for $tag at offset $offset", size >= 0 && offset + 12 + size <= bytes.size)
            chunks[tag] = bytes.copyOfRange(offset + 12, offset + 12 + size)
            offset += 12 + size
        }
        assertEquals("Chunk table did not terminate cleanly at EOF", bytes.size, offset)
        return chunks
    }

    @Test
    fun allSixLitShadersAssignNormalBeforePrepareMaterial() {
        val normalAssignPattern = Regex("""\bmaterial\.normal\s*=""")
        for (spec in litShaders) {
            val src = mat(spec.fileName)
            val materialFnStart = src.indexOf("void material(inout MaterialInputs material)")
            assertTrue("${spec.fileName}: material() entry point must exist", materialFnStart >= 0)
            val body = src.substring(materialFnStart)

            val gateIndex = body.indexOf("if (${spec.normalUseFlag})")
            val prepareIndex = body.indexOf("prepareMaterial(material);")
            val normalMatch = normalAssignPattern.find(body)

            assertTrue("${spec.fileName}: normal map gate '${spec.normalUseFlag}' must exist", gateIndex >= 0)
            assertTrue("${spec.fileName}: prepareMaterial(material) call must exist", prepareIndex >= 0)
            assertTrue("${spec.fileName}: material.normal assignment must exist", normalMatch != null)

            val normalIndex = normalMatch!!.range.first
            assertTrue(
                "${spec.fileName}: normal map gate must precede material.normal assignment",
                gateIndex < normalIndex,
            )
            assertTrue(
                "${spec.fileName}: material.normal assignment must strictly precede prepareMaterial(material)",
                normalIndex < prepareIndex,
            )
            assertFalse(
                "${spec.fileName}: material.normal must not be assigned after prepareMaterial(material)",
                normalAssignPattern.containsMatchIn(body.substring(prepareIndex)),
            )
        }
    }

    @Test
    fun allSixLitShadersSampleNormalMapsLinearly() {
        for (spec in litShaders) {
            val src = mat(spec.fileName)
            val normalSampleLines = src.lines().filter {
                it.contains(spec.normalSampler) && it.contains("texture(")
            }
            assertTrue("${spec.fileName}: must sample ${spec.normalSampler}", normalSampleLines.isNotEmpty())
            for (line in normalSampleLines) {
                assertFalse(
                    "${spec.fileName}: normal map sample must not apply srgbToLinear: $line",
                    line.contains("srgbToLinear"),
                )
            }
        }
    }

    @Test
    fun allLitShadersApplyCameraExposureToEmissiveAndPostLighting() {
        for (spec in litShaders) {
            val src = mat(spec.fileName)
            assertTrue(
                "${spec.fileName}: must assign material.emissive with exposure weight 1.0",
                src.contains("material.emissive = vec4(emissive, 1.0);"),
            )
            assertFalse(
                "${spec.fileName}: must not assign material.emissive with exposure weight 0.0",
                src.contains("material.emissive = vec4(emissive, 0.0);"),
            )
            val postAssignIdx = src.lastIndexOf("material.postLightingColor = vec4(")
            assertTrue(
                "${spec.fileName}: must assign material.postLightingColor",
                postAssignIdx >= 0,
            )
            assertTrue(
                "${spec.fileName}: must scale material.postLightingColor RGB by getExposure()",
                src.contains("getExposure()"),
            )
        }

        val terrainSrc = mat("terrain.mat")
        val terrainPostAssignIdx = terrainSrc.lastIndexOf("material.postLightingColor = vec4(")
        assertTrue("terrain.mat: must assign material.postLightingColor", terrainPostAssignIdx >= 0)
        assertTrue(
            "terrain.mat: must scale material.postLightingColor RGB by getExposure()",
            terrainSrc.contains("float exposure = getExposure();") &&
                terrainSrc.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"),
        )
    }

    @Test
    fun allFivePrimMaterialsExplicitlyDeclareDoubleSidedFalseInHeader() {
        val dir = materialsDir()
        val doubleSidedFalsePattern = Regex("""\bdoubleSided\s*:\s*false\b""")
        val doubleSidedTruePattern = Regex("""\bdoubleSided\s*:\s*true\b""")
        for (name in primMaterials) {
            val matFile = File(dir, "$name.mat")
            assertTrue("$name.mat missing under $dir", matFile.isFile)
            val header = extractMaterialHeaderBlock(matFile.readText())
            assertTrue(
                "$name.mat: material { ... } header must explicitly declare 'doubleSided : false' so matc enables per-instance setDoubleSided()",
                doubleSidedFalsePattern.containsMatchIn(header),
            )
            assertFalse(
                "$name.mat: material { ... } header must not default doubleSided to true",
                doubleSidedTruePattern.containsMatchIn(header),
            )
        }
    }

    @Test
    fun allFivePrimFilamatBinariesEnableDoubleSidedCapabilityWithSingleSidedDefault() {
        val assetDir = assetsMaterialsDir()
        for (name in primMaterials) {
            val filamat = File(assetDir, "$name.filamat")
            assertTrue("$name.filamat missing under $assetDir", filamat.isFile)
            val chunks = parseFilamatChunks(filamat.readBytes())

            val doss = chunks["MAT_DOSS"]
            assertNotNull("$name.filamat missing MAT_DOSS chunk", doss)
            assertEquals("$name.filamat MAT_DOSS chunk must be 1 byte", 1, doss!!.size)
            assertEquals(
                "$name.filamat must have MAT_DOSS=0x01 (doubleSided capability enabled for runtime setDoubleSided)",
                0x01.toByte(),
                doss[0],
            )

            val dosi = chunks["MAT_DOSI"]
            assertNotNull("$name.filamat missing MAT_DOSI chunk", dosi)
            assertEquals("$name.filamat MAT_DOSI chunk must be 1 byte", 1, dosi!!.size)
            assertEquals(
                "$name.filamat must have MAT_DOSI=0x00 (single-sided default)",
                0x00.toByte(),
                dosi[0],
            )

            val cumo = chunks["MAT_CUMO"]
            assertNotNull("$name.filamat missing MAT_CUMO chunk", cumo)
            assertEquals("$name.filamat MAT_CUMO chunk must be 1 byte", 1, cumo!!.size)
            assertEquals(
                "$name.filamat must preserve MAT_CUMO=0x02 (back-face culling default)",
                0x02.toByte(),
                cumo[0],
            )
        }
    }

    @Test
    fun allLitShadersDecodeCompactedRgb565BaseAndEmissiveTexturesWhenFlagExceedsOnePointFive() {
        for (spec in litShaders) {
            val src = mat(spec.fileName)
            assertTrue(
                "${spec.fileName}: must sRGB-decode base texture when uUseTexture > 1.5",
                src.contains("if (materialParams.uUseTexture > 1.5)") &&
                    src.contains("tex.rgb = srgbToLinear(tex.rgb);"),
            )
            assertTrue(
                "${spec.fileName}: must sRGB-decode emissive texture when uUseEmissiveMap > 1.5",
                src.contains("if (materialParams.uUseEmissiveMap > 1.5)") &&
                    src.contains("emissiveTex = srgbToLinear(emissiveTex);"),
            )
        }
    }

    @Test
    fun litColorUseFlagAndPreviewPromotionRebindUpdateSrgbDecodeFlagsWithoutTouchingNormalOrUnlit() {
        // Initial bind flag encoding: 0f = none, 1f = hardware sRGB / linear, 2f = compacted RGB565 sRGB decode.
        assertEquals(0f, TextureRebindLogic.resolveLitColorUseFlag(hasTexture = false, requiresShaderSrgbDecode = false), 0f)
        assertEquals(0f, TextureRebindLogic.resolveLitColorUseFlag(hasTexture = false, requiresShaderSrgbDecode = true), 0f)
        assertEquals(1f, TextureRebindLogic.resolveLitColorUseFlag(hasTexture = true, requiresShaderSrgbDecode = false), 0f)
        assertEquals(2f, TextureRebindLogic.resolveLitColorUseFlag(hasTexture = true, requiresShaderSrgbDecode = true), 0f)

        // Preview promotion (SRGB8_A8 -> RGB565) updates lit uUseTexture / uUseEmissiveMap to 2f.
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseTexture",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseEmissiveMap",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseSpecularMap",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        // Replacement with hardware-decoded SRGB8_A8 sets flag back to 1f.
        assertEquals(
            1f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseTexture",
                replacementRequiresShaderSrgbDecode = false,
            ),
        )
        assertEquals(
            1f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseSpecularMap",
                replacementRequiresShaderSrgbDecode = false,
            ),
        )
        // Eviction (no replacement) zeroes out the use flag on all slots.
        assertEquals(
            0f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = false,
                isLitMaterial = true,
                useFlagParam = "uUseTexture",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        assertEquals(
            0f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = false,
                isLitMaterial = true,
                useFlagParam = "uUseSpecularMap",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        // Normal maps update uUseNormalMap to 2f for RG8, 1f for RGBA8, and 0f on eviction.
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseNormalMap",
                replacementRequiresShaderSrgbDecode = false,
                replacementIsRg8 = true,
            ),
        )
        assertEquals(
            1f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseNormalMap",
                replacementRequiresShaderSrgbDecode = true,
                replacementIsRg8 = false,
            ),
        )
        assertEquals(
            0f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = false,
                isLitMaterial = true,
                useFlagParam = "uUseNormalMap",
                replacementRequiresShaderSrgbDecode = false,
                replacementIsRg8 = true,
            ),
        )
        // Metallic-roughness maps remain untouched during replacement.
        assertEquals(
            null,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = true,
                useFlagParam = "uUseMetallicRoughnessMap",
                replacementRequiresShaderSrgbDecode = true,
                replacementIsRg8 = true,
            ),
        )
        // Unlit materials share the hardware sRGB / RGB565 uUseTexture and uUseEmissiveMap contract.
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = false,
                useFlagParam = "uUseTexture",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        assertEquals(
            1f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = false,
                useFlagParam = "uUseTexture",
                replacementRequiresShaderSrgbDecode = false,
            ),
        )
        assertEquals(
            2f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = false,
                useFlagParam = "uUseEmissiveMap",
                replacementRequiresShaderSrgbDecode = true,
            ),
        )
        assertEquals(
            1f,
            TextureRebindLogic.resolveRebindUseFlag(
                hasReplacement = true,
                isLitMaterial = false,
                useFlagParam = "uUseEmissiveMap",
                replacementRequiresShaderSrgbDecode = false,
            ),
        )
    }

    @Test
    fun ssrMaterialHeadersMatchExplicitReflectionContract() {
        val dir = materialsDir()
        val reflectionsPattern = Regex("""\breflections\s*:\s*screenspace\b""")
        val matFiles = dir.listFiles { file -> file.isFile && file.extension == "mat" }.orEmpty()
        val seenSsr = mutableSetOf<String>()
        for (matFile in matFiles) {
            val name = matFile.nameWithoutExtension
            val expectsSsr = name in ssrLitMaterials
            val header = extractMaterialHeaderBlock(matFile.readText())
            assertEquals(
                "$name.mat: material header must match the explicit SSR classification",
                expectsSsr,
                reflectionsPattern.containsMatchIn(header),
            )
            val parsed = MatFileParser.parse(mat(matFile.name))
            assertEquals(
                "$name.mat: MatFileParser must match the explicit SSR classification",
                if (expectsSsr) "screenspace" else "default",
                parsed.reflections,
            )
            if (expectsSsr) seenSsr += name
        }
        assertEquals("All SSR material sources must exist", ssrLitMaterials, seenSsr)
    }

    @Test
    fun filamatBinariesEncodeExplicitScreenSpaceReflectionContract() {
        val assetDir = assetsMaterialsDir()
        val filamatFiles = assetDir.listFiles { file -> file.isFile && file.extension == "filamat" }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("Expected compiled .filamat assets under $assetDir", filamatFiles.isNotEmpty())

        val seenLit = mutableSetOf<String>()
        var defaultReflectionCount = 0
        for (filamat in filamatFiles) {
            val name = filamat.nameWithoutExtension
            val chunks = parseFilamatChunks(filamat.readBytes())
            val refl = chunks["MAT_REFL"]
            assertNotNull("$name.filamat missing MAT_REFL chunk", refl)
            assertEquals("$name.filamat MAT_REFL chunk must be 1 byte", 1, refl!!.size)
            if (name in ssrLitMaterials) {
                seenLit += name
                assertEquals(
                    "$name.filamat must encode MAT_REFL=0x01 (ReflectionMode::SCREEN_SPACE)",
                    0x01.toByte(),
                    refl[0],
                )
            } else {
                defaultReflectionCount++
                assertEquals(
                    "$name.filamat (non-SSR) must preserve MAT_REFL=0x00 (ReflectionMode::DEFAULT)",
                    0x00.toByte(),
                    refl[0],
                )
            }
        }
        assertEquals("All SSR lit .filamat bundles must exist", ssrLitMaterials, seenLit)
        assertTrue("Expected non-SSR .filamat assets to be verified", defaultReflectionCount >= 15)
    }

    @Test
    fun allMaterialSourcesKeepSsrVariantUnfiltered() {
        val dir = materialsDir()
        val matFiles = dir.listFiles { file -> file.isFile && file.extension == "mat" }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("Expected .mat shader sources under $dir", matFiles.size >= 25)

        val seenNames = mutableSetOf<String>()
        for (matFile in matFiles) {
            val name = matFile.nameWithoutExtension
            seenNames += name
            val parsed = MatFileParser.parse(mat(matFile.name))
            assertFalse(
                "$name.mat must not include 'ssr' in variantFilter (Filament 1.82.0 requests Variant::SSR 0x39 when SSR is enabled; issue #2012)",
                parsed.variantFilter.any { it.equals("ssr", ignoreCase = true) },
            )
            val filterMask = MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter)
            assertEquals(
                "$name.mat MobileMaterialCompiler variantFilter mask must not set UserVariantFilterBit.SSR",
                0,
                filterMask and Material.UserVariantFilterBit.SSR,
            )
        }
        assertTrue("sky.mat must be audited", "sky" in seenNames)
    }

    @Test
    fun allCompiledFilamatBundlesIncludeSsrVariantForRuntimeSsrToggle() {
        val assetDir = assetsMaterialsDir()
        val filamatFiles = assetDir.listFiles { file -> file.isFile && file.extension == "filamat" }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("Expected compiled .filamat assets under $assetDir", filamatFiles.size >= 25)

        val seenNames = mutableSetOf<String>()
        for (filamat in filamatFiles) {
            val name = filamat.nameWithoutExtension
            seenNames += name
            val chunks = parseFilamatChunks(filamat.readBytes())

            val vflt = chunks["MAT_VFLT"]
            assertNotNull("$name.filamat missing MAT_VFLT chunk", vflt)
            assertEquals("$name.filamat MAT_VFLT chunk must be 4 bytes", 4, vflt!!.size)
            val variantFilterMask = ByteBuffer.wrap(vflt).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals(
                "$name.filamat MAT_VFLT must not filter UserVariantFilterBit.SSR (issue #2012)",
                0,
                variantFilterMask and Material.UserVariantFilterBit.SSR,
            )

            val spir = chunks["MAT_SPIR"]
            assertNotNull("$name.filamat missing MAT_SPIR chunk", spir)
            val spirBuf = ByteBuffer.wrap(spir!!).order(ByteOrder.LITTLE_ENDIAN)
            val shaderCount = spirBuf.long.toInt()
            assertTrue("$name.filamat MAT_SPIR must declare at least one shader", shaderCount > 0)
            var hasFragmentSsrVariant = false
            for (i in 0 until shaderCount) {
                val shaderModel = spirBuf.get().toInt() and 0xFF
                val variant = spirBuf.get().toInt() and 0xFF
                val stage = spirBuf.get().toInt() and 0xFF
                val dictIndex = spirBuf.int
                assertTrue("$name.filamat invalid MAT_SPIR shaderModel=$shaderModel dictIndex=$dictIndex", shaderModel > 0 && dictIndex >= 0)
                // Filament Variant::SSR = 0x39, ShaderStage::FRAGMENT = 1.
                if (variant == 0x39 && stage == 1) {
                    hasFragmentSsrVariant = true
                }
            }
            assertTrue(
                "$name.filamat MAT_SPIR must contain fragment shader variant 0x39 (SSR) to avoid prepareProgramSlow PostconditionPanic (issue #2012)",
                hasFragmentSsrVariant,
            )
        }
        assertTrue("sky.filamat must be verified", "sky" in seenNames)
    }

    @Test
    fun extendedPbrShadersStayWithinFeatureLevelOneSamplerBudget() {
        for (name in listOf(
            "prim_lit_ext",
            "prim_lit_ext_instanced",
            "prim_lit_ext_mask",
            "prim_lit_ext_mask_instanced",
            "prim_lit_ext_blend",
            "prim_lit_ext_blend_2pass",
            "prim_lit_ext_probe",
            "prim_lit_ext_probe_instanced",
            "prim_lit_ext_probe_mask",
            "prim_lit_ext_probe_mask_instanced",
            "prim_lit_ext_probe_blend",
            "prim_lit_ext_probe_blend_2pass",
            "prim_lit_ext_proj",
            "prim_lit_ext_proj_instanced",
            "prim_lit_ext_proj_mask",
            "prim_lit_ext_proj_mask_instanced",
            "prim_lit_ext_proj_blend",
            "prim_lit_ext_proj_blend_2pass",
        )) {
            val header = extractMaterialHeaderBlock(mat("$name.mat"))
            val samplerCount = Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(header).count()
            assertEquals("$name.mat must retain exactly nine user samplers", 9, samplerCount)
        }
    }

    @Test
    fun twoPassExtendedPbrBlendShadersDeclareTwoPassesTwoSidesAndDoubleSidedTrue() {
        for (name in listOf(
            "prim_lit_ext_blend_2pass",
            "prim_lit_ext_probe_blend_2pass",
            "prim_lit_ext_proj_blend_2pass",
            "prim_lit_ext_fl2_blend_2pass",
            "prim_lit_ext_fl3_blend_2pass",
        )) {
            val src = mat("$name.mat")
            val parsed = MatFileParser.parse(src)
            assertEquals("$name.mat name must match", name, parsed.name)
            assertEquals("$name.mat must use lit shadingModel", "lit", parsed.shadingModel)
            assertEquals("$name.mat must use transparent blending", "transparent", parsed.blending)
            assertEquals("$name.mat must disable depthWrite", false, parsed.depthWrite)
            assertEquals("$name.mat must declare transparency : twoPassesTwoSides", "twoPassesTwoSides", parsed.transparency)
            assertTrue("$name.mat must declare doubleSided : true", parsed.doubleSided)
            assertEquals("$name.mat must use additive postLightingBlending", "add", parsed.postLightingBlending)
            assertEquals("$name.mat must keep default reflections", "default", parsed.reflections)
            assertEquals("$name.mat must keep variantFilter = [stereo, fog]", listOf("stereo", "fog"), parsed.variantFilter)
        }
    }

    @Test
    fun featureLevelTwoExtendedPbrShadersDeclareSimultaneousSamplersWithinFl2Budget() {
        for (name in listOf(
            "prim_lit_ext_fl2",
            "prim_lit_ext_fl2_instanced",
            "prim_lit_ext_fl2_mask",
            "prim_lit_ext_fl2_mask_instanced",
            "prim_lit_ext_fl2_blend",
            "prim_lit_ext_fl2_blend_2pass",
        )) {
            val src = mat("$name.mat")
            val parsed = MatFileParser.parse(src)
            assertEquals("$name.mat must declare featureLevel : 2", 2, parsed.featureLevel)
            assertEquals("$name.mat must use default reflections so 11 user samplers fit FL2", "default", parsed.reflections)
            val header = extractMaterialHeaderBlock(src)
            val samplerCount = Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(header).count()
            assertEquals("$name.mat must declare exactly 11 user samplers within FL2's 16-sampler budget", 11, samplerCount)
            assertTrue("$name.mat must declare uAnisotropyMap", header.contains("name : uAnisotropyMap"))
            assertTrue("$name.mat must declare uLocalProbeMap", header.contains("name : uLocalProbeMap"))
            assertTrue("$name.mat must declare uProjMap", header.contains("name : uProjMap"))
            assertFalse("$name.mat must omit uProjShadowMap within FL2 budget", header.contains("name : uProjShadowMap"))
        }
    }

    @Test
    fun featureLevelThreeExtendedPbrShadersDeclareShadowMapAndSsrWithinFl3Budget() {
        val fl3DepthWriting = setOf(
            "prim_lit_ext_fl3",
            "prim_lit_ext_fl3_instanced",
            "prim_lit_ext_fl3_mask",
            "prim_lit_ext_fl3_mask_instanced",
        )
        for (name in listOf(
            "prim_lit_ext_fl3",
            "prim_lit_ext_fl3_instanced",
            "prim_lit_ext_fl3_mask",
            "prim_lit_ext_fl3_mask_instanced",
            "prim_lit_ext_fl3_blend",
            "prim_lit_ext_fl3_blend_2pass",
        )) {
            val src = mat("$name.mat")
            val parsed = MatFileParser.parse(src)
            assertEquals("$name.mat must declare featureLevel : 3", 3, parsed.featureLevel)
            val expectedReflections = if (name in fl3DepthWriting) "screenspace" else "default"
            assertEquals("$name.mat reflections policy must match", expectedReflections, parsed.reflections)
            val header = extractMaterialHeaderBlock(src)
            val samplerCount = Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(header).count()
            assertEquals("$name.mat must declare exactly 12 user samplers within FL3 budget", 12, samplerCount)
            assertTrue("$name.mat must declare uAnisotropyMap", header.contains("name : uAnisotropyMap"))
            assertTrue("$name.mat must declare uLocalProbeMap", header.contains("name : uLocalProbeMap"))
            assertTrue("$name.mat must declare uProjMap", header.contains("name : uProjMap"))
            assertTrue("$name.mat must declare uProjShadowMap", header.contains("name : uProjShadowMap"))
            assertTrue("$name.mat must declare uUseProjShadowMap", header.contains("name : uUseProjShadowMap"))
            assertTrue("$name.mat must declare uProjShadowTexelSize", header.contains("name : uProjShadowTexelSize"))
            assertTrue("$name.mat must declare uProjLightSpaceMatrix", header.contains("name : uProjLightSpaceMatrix"))
            assertTrue("$name.mat must declare uProjLightSpaceMatrix1", header.contains("name : uProjLightSpaceMatrix1"))
            assertTrue(
                "$name.mat must wire projector slot 0 shadow matrix into evalProjectorSlot",
                src.contains("materialParams.uUseProjShadowMap > 0.5") &&
                    src.contains("materialParams.uProjLightSpaceMatrix,"),
            )
            assertTrue(
                "$name.mat must wire projector slot 1 shadow matrix into evalProjectorSlot",
                src.contains("materialParams.uUseProjShadowMap > 1.5") &&
                    src.contains("materialParams.uProjLightSpaceMatrix1,"),
            )
        }
    }

    @Test
    fun allShadowCastingMaterialSourcesKeepVsmVariantUnfiltered() {
        val shadowCastingMaterials = listOf(
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "prim_lit_ext",
            "prim_lit_ext_instanced",
            "prim_lit_ext_mask",
            "prim_lit_ext_mask_instanced",
            "prim_lit_ext_blend",
            "prim_lit_ext_blend_2pass",
            "prim_lit_ext_probe",
            "prim_lit_ext_probe_instanced",
            "prim_lit_ext_probe_mask",
            "prim_lit_ext_probe_mask_instanced",
            "prim_lit_ext_probe_blend",
            "prim_lit_ext_probe_blend_2pass",
            "prim_lit_ext_proj",
            "prim_lit_ext_proj_instanced",
            "prim_lit_ext_proj_mask",
            "prim_lit_ext_proj_mask_instanced",
            "prim_lit_ext_proj_blend",
            "prim_lit_ext_proj_blend_2pass",
            "prim_lit_ext_fl2",
            "prim_lit_ext_fl2_instanced",
            "prim_lit_ext_fl2_mask",
            "prim_lit_ext_fl2_mask_instanced",
            "prim_lit_ext_fl2_blend",
            "prim_lit_ext_fl2_blend_2pass",
            "prim_lit_ext_fl3",
            "prim_lit_ext_fl3_instanced",
            "prim_lit_ext_fl3_mask",
            "prim_lit_ext_fl3_mask_instanced",
            "prim_lit_ext_fl3_blend",
            "prim_lit_ext_fl3_blend_2pass",
            "prim_lit_refract",
            "prim_lit_refract_thin",
            "avatar_skin_sss",
            "avatar_skin_sss_mask",
            "prim_mirror",
            "terrain",
        )
        for (name in shadowCastingMaterials) {
            val parsed = MatFileParser.parse(mat("$name.mat"))
            assertFalse(
                "$name.mat must not include 'vsm' in variantFilter (Filament 1.82.0 requests Variant::DEPTH|VSM 0x28 (MNT | DEP) for shadow casters under PCSS; issue #3979)",
                parsed.variantFilter.any { it.equals("vsm", ignoreCase = true) },
            )
            val filterMask = MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter)
            assertEquals(
                "$name.mat MobileMaterialCompiler variantFilter mask must not set UserVariantFilterBit.VSM",
                0,
                filterMask and Material.UserVariantFilterBit.VSM,
            )
        }

        val lowTierMaterials = listOf(
            "prim_lit_low",
            "prim_lit_low_instanced",
            "prim_lit_mask_low",
            "prim_lit_mask_low_instanced",
            "terrain_low",
        )
        for (name in lowTierMaterials) {
            val parsed = MatFileParser.parse(mat("$name.mat"))
            assertTrue(
                "$name.mat must filter 'vsm' in variantFilter (CONSTRAINED caps shadows at PCF)",
                parsed.variantFilter.any { it.equals("vsm", ignoreCase = true) },
            )
            assertTrue(
                "$name.mat must filter 'motionVectors' in variantFilter (CONSTRAINED disables TAA motion vectors)",
                parsed.variantFilter.any { it.equals("motionVectors", ignoreCase = true) },
            )
            val filterMask = MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter)
            assertTrue(
                "$name.mat MobileMaterialCompiler variantFilter mask must set UserVariantFilterBit.VSM",
                (filterMask and Material.UserVariantFilterBit.VSM) != 0,
            )
        }
    }

    @Test
    fun allShadowCastingCompiledFilamatBundlesIncludeDepthMomentsVariants() {
        val assetDir = assetsMaterialsDir()
        val skinnedShadowCasters = setOf(
            "prim",
            "prim_mask",
            "prim_blend",
            "prim_blend_2pass",
            "prim_lit",
            "prim_lit_mask",
            "prim_lit_blend",
            "prim_lit_blend_2pass",
            "prim_lit_ext",
            "prim_lit_ext_mask",
            "prim_lit_ext_blend",
            "prim_lit_ext_blend_2pass",
            "prim_lit_ext_probe",
            "prim_lit_ext_probe_mask",
            "prim_lit_ext_probe_blend",
            "prim_lit_ext_probe_blend_2pass",
            "prim_lit_ext_proj",
            "prim_lit_ext_proj_mask",
            "prim_lit_ext_proj_blend",
            "prim_lit_ext_proj_blend_2pass",
            "prim_lit_refract",
            "prim_lit_refract_thin",
            "avatar_skin_sss",
            "avatar_skin_sss_mask",
        )
        val staticShadowCasters = setOf(
            "prim_mirror",
            "terrain",
            "prim_instanced",
            "prim_mask_instanced",
            "prim_lit_instanced",
            "prim_lit_mask_instanced",
            "prim_lit_ext_instanced",
            "prim_lit_ext_mask_instanced",
            "prim_lit_ext_probe_instanced",
            "prim_lit_ext_probe_mask_instanced",
            "prim_lit_ext_proj_instanced",
            "prim_lit_ext_proj_mask_instanced",
            "prim_lit_ext_fl2_instanced",
            "prim_lit_ext_fl2_mask_instanced",
        )
        for (name in (skinnedShadowCasters + staticShadowCasters).sorted()) {
            val filamat = File(assetDir, "$name.filamat")
            assertTrue("Expected compiled $name.filamat under $assetDir", filamat.isFile)
            val chunks = parseFilamatChunks(filamat.readBytes())

            val vflt = chunks["MAT_VFLT"]
            assertNotNull("$name.filamat missing MAT_VFLT chunk", vflt)
            assertEquals("$name.filamat MAT_VFLT chunk must be 4 bytes", 4, vflt!!.size)
            val variantFilterMask = ByteBuffer.wrap(vflt).order(ByteOrder.LITTLE_ENDIAN).int
            assertEquals(
                "$name.filamat MAT_VFLT must not filter UserVariantFilterBit.VSM (issue #3979)",
                0,
                variantFilterMask and Material.UserVariantFilterBit.VSM,
            )

            val spir = chunks["MAT_SPIR"]
            assertNotNull("$name.filamat missing MAT_SPIR chunk", spir)
            val spirBuf = ByteBuffer.wrap(spir!!).order(ByteOrder.LITTLE_ENDIAN)
            val shaderCount = spirBuf.long.toInt()
            assertTrue("$name.filamat MAT_SPIR must declare at least one shader", shaderCount > 0)
            var hasVsDepthMnt = false
            var hasFsDepthMnt = false
            var hasVsSkinnedDepthMnt = false
            for (i in 0 until shaderCount) {
                val shaderModel = spirBuf.get().toInt() and 0xFF
                val variant = spirBuf.get().toInt() and 0xFF
                val stage = spirBuf.get().toInt() and 0xFF
                val dictIndex = spirBuf.int
                assertTrue("$name.filamat invalid MAT_SPIR shaderModel=$shaderModel dictIndex=$dictIndex", shaderModel > 0 && dictIndex >= 0)
                // Filament Variant::DEPTH | Variant::VSM = 0x28 (MNT | DEP),
                // Variant::SKINNING_OR_MORPHING | Variant::DEPTH | Variant::VSM = 0x2c (SKN | MNT | DEP).
                // ShaderStage::VERTEX = 0, ShaderStage::FRAGMENT = 1.
                if (variant == 0x28 && stage == 0) hasVsDepthMnt = true
                if (variant == 0x28 && stage == 1) hasFsDepthMnt = true
                if (variant == 0x2c && stage == 0) hasVsSkinnedDepthMnt = true
            }
            assertTrue(
                "$name.filamat MAT_SPIR must contain vertex shader variant 0x28 (MNT | DEP) to avoid prepareProgramSlow PostconditionPanic (issue #3979)",
                hasVsDepthMnt,
            )
            assertTrue(
                "$name.filamat MAT_SPIR must contain fragment shader variant 0x28 (MNT | DEP) to avoid prepareProgramSlow PostconditionPanic (issue #3979)",
                hasFsDepthMnt,
            )
            if (name in skinnedShadowCasters) {
                assertTrue(
                    "$name.filamat MAT_SPIR must contain vertex shader variant 0x2c (SKN | MNT | DEP) for skinned shadow casters (issue #3979)",
                    hasVsSkinnedDepthMnt,
                )
            } else if (name.endsWith("_instanced")) {
                assertTrue(
                    "$name.filamat MAT_VFLT must filter UserVariantFilterBit.SKINNING for static instanced materials",
                    (variantFilterMask and Material.UserVariantFilterBit.SKINNING) != 0,
                )
                assertFalse(
                    "$name.filamat MAT_SPIR must omit vertex shader variant 0x2c (SKN | MNT | DEP) for static instanced materials",
                    hasVsSkinnedDepthMnt,
                )
            }
        }

        val lowTierBundles = listOf(
            "prim_lit_low",
            "prim_lit_low_instanced",
            "prim_lit_mask_low",
            "prim_lit_mask_low_instanced",
            "terrain_low",
        )
        for (name in lowTierBundles) {
            val filamat = File(assetDir, "$name.filamat")
            assertTrue("Expected compiled $name.filamat under $assetDir", filamat.isFile)
            val chunks = parseFilamatChunks(filamat.readBytes())
            val vflt = chunks["MAT_VFLT"]
            assertNotNull("$name.filamat missing MAT_VFLT chunk", vflt)
            val variantFilterMask = ByteBuffer.wrap(vflt!!).order(ByteOrder.LITTLE_ENDIAN).int
            assertTrue(
                "$name.filamat MAT_VFLT must filter UserVariantFilterBit.VSM on CONSTRAINED low-tier bundle",
                (variantFilterMask and Material.UserVariantFilterBit.VSM) != 0,
            )
            val spir = chunks["MAT_SPIR"]
            assertNotNull("$name.filamat missing MAT_SPIR chunk", spir)
            val spirBuf = ByteBuffer.wrap(spir!!).order(ByteOrder.LITTLE_ENDIAN)
            val shaderCount = spirBuf.long.toInt()
            assertTrue("$name.filamat MAT_SPIR must declare at least one shader", shaderCount > 0)
            var hasDepthMnt = false
            var hasSkinnedDepthMnt = false
            for (i in 0 until shaderCount) {
                val _ = spirBuf.get()
                val variant = spirBuf.get().toInt() and 0xFF
                val _ = spirBuf.get()
                val _ = spirBuf.int
                if (variant == 0x28) hasDepthMnt = true
                if (variant == 0x2c) hasSkinnedDepthMnt = true
            }
            assertFalse("$name.filamat MAT_SPIR must omit VSM depth-moment variant 0x28", hasDepthMnt)
            assertFalse("$name.filamat MAT_SPIR must omit skinned VSM depth-moment variant 0x2c", hasSkinnedDepthMnt)
        }
    }

    @Test
    fun unlitMeshMaterialsKeepDepthMomentVariantsForVsmShadows() {
        val casterNames = listOf("prim", "prim_mask", "prim_blend", "prim_blend_2pass", "avatar_silhouette")
        for (name in casterNames) {
            val parsed = MatFileParser.parse(mat("$name.mat"))
            assertEquals("unlit", parsed.shadingModel)
            assertEquals(
                "$name.mat must retain VSM for depth-moment shadow passes (issue #3979)",
                0,
                MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter) and Material.UserVariantFilterBit.VSM,
            )
            val filamat = File(assetsMaterialsDir(), "$name.filamat")
            assertTrue("$name.filamat missing", filamat.isFile)
            val chunks = parseFilamatChunks(filamat.readBytes())
            val filter = chunks["MAT_VFLT"]
            assertNotNull("$name.filamat missing MAT_VFLT", filter)
            assertEquals("$name.filamat invalid MAT_VFLT", 4, filter!!.size)
            assertEquals(
                "$name.filamat must retain VSM",
                0,
                ByteBuffer.wrap(filter).order(ByteOrder.LITTLE_ENDIAN).int and Material.UserVariantFilterBit.VSM,
            )

            // Filament 1.82.0 Variant::MNT (0x20) | DEP (0x08) = 0x28.
            // SKN (0x04) affects only the vertex shader, so the skinned case uses
            // variant 0x2c for its vertex and shares 0x28 for its fragment shader.
            val spir = chunks["MAT_SPIR"]
            assertNotNull("$name.filamat missing MAT_SPIR", spir)
            val shaderTable = ByteBuffer.wrap(spir!!).order(ByteOrder.LITTLE_ENDIAN)
            val count = shaderTable.long.toInt()
            assertTrue("$name.filamat MAT_SPIR must contain shaders", count > 0)
            val variantsByStage = mutableSetOf<Pair<Int, Int>>()
            repeat(count) {
                val shaderModel = shaderTable.get().toInt() and 0xFF
                val variant = shaderTable.get().toInt() and 0xFF
                val stage = shaderTable.get().toInt() and 0xFF
                val dictIndex = shaderTable.int
                assertTrue("$name.filamat invalid shader entry", shaderModel > 0 && dictIndex >= 0)
                variantsByStage += variant to stage
            }
            assertTrue("$name.filamat missing MNT | DEP vertex variant", (0x28 to 0) in variantsByStage)
            assertTrue("$name.filamat missing MNT | DEP fragment variant", (0x28 to 1) in variantsByStage)
            assertTrue("$name.filamat missing skinned MNT | DEP vertex variant", (0x2C to 0) in variantsByStage)
        }
    }

    @Test
    fun matFileParserParsesReflectionModeDirectives() {
        val screenSpace = MatFileParser.parse(
            """
            material {
                name : ssr_test,
                shadingModel : lit,
                reflections : screenspace
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
            """.trimIndent(),
        )
        assertEquals("screenspace", screenSpace.reflections)

        val explicitDefault = MatFileParser.parse(
            """
            material {
                name : default_refl_test,
                shadingModel : lit,
                reflections : default
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
            """.trimIndent(),
        )
        assertEquals("default", explicitDefault.reflections)

        val omitted = MatFileParser.parse(
            """
            material {
                name : omitted_refl_test,
                shadingModel : unlit
            }
            fragment { void material(inout MaterialInputs material) { prepareMaterial(material); } }
            """.trimIndent(),
        )
        assertEquals("default", omitted.reflections)
    }

    @Test
    fun allLitMirrorAndUnlitPrimShadersGuardBaseTextureFetchWithUseTextureFlag() {
        val guardedBaseTextureBlock = Regex(
            """if\s*\(\s*materialParams\.uUseTexture\s*>\s*0\.5\s*\)\s*\{\s*vec2\s+baseUv\s*=\s*khrUv\([^)]*\);\s*(?:vec4\s+)?tex\s*=\s*texture\(materialParams_uTexture,\s*baseUv\);""",
        )
        val targets = litShaders.map { it.fileName } + listOf(
            "prim_mirror.mat",
            "prim.mat",
            "prim_mask.mat",
            "prim_blend.mat",
            "prim_blend_2pass.mat",
        )
        for (fileName in targets) {
            val src = mat(fileName)
            assertEquals(
                "$fileName: must sample materialParams_uTexture exactly once",
                1,
                src.split("texture(materialParams_uTexture,").size - 1,
            )
            assertTrue(
                "$fileName: must guard baseUv khrUv and materialParams_uTexture fetch inside uUseTexture > 0.5",
                guardedBaseTextureBlock.containsMatchIn(src),
            )
        }
        for (spec in litShaders) {
            val src = mat(spec.fileName)
            assertTrue(
                "${spec.fileName}: must initialize tex = vec4(1.0) before uUseTexture > 0.5 so uEmissiveMask reads tex.a == 1.0 when untextured",
                src.contains("vec4 tex = vec4(1.0);\n        if (materialParams.uUseTexture > 0.5)"),
            )
        }
    }

    @Test
    fun allLitShadersDecodeSpotProjectorSamplesOnlyWhenFlagExceedsOnePointFive() {
        for (spec in litShaders) {
            val src = mat(spec.fileName)
            assertTrue(
                "${spec.fileName}: must guard projPlcol.rgb srgbToLinear decode with useProjector > 1.5 inside evalProjectorSlot",
                src.contains(
                    "projPlcol = textureLod(materialParams_uProjMap, projTc, projLod);\n" +
                        "            if (useProjector > 1.5) {\n" +
                        "                projPlcol.rgb = srgbToLinear(projPlcol.rgb);\n" +
                        "            }",
                ),
            )
            assertTrue(
                "${spec.fileName}: must guard projAmbTex.rgb srgbToLinear decode with useProjector > 1.5 inside evalProjectorSlot",
                src.contains(
                    "projAmbTex = textureLod(materialParams_uProjMap, projTc, projMaxLod);\n" +
                        "            if (useProjector > 1.5) {\n" +
                        "                projAmbTex.rgb = srgbToLinear(projAmbTex.rgb);\n" +
                        "            }",
                ),
            )
            assertTrue(
                "${spec.fileName}: must invoke evalProjectorSlot inside uUseProjector and uUseProjector1 guards",
                src.contains("if (materialParams.uUseProjector > 0.5) {\n                postAdd += evalProjectorSlot(") &&
                    src.contains("if (materialParams.uUseProjector1 > 0.5) {\n                postAdd += evalProjectorSlot("),
            )
        }
    }

    @Test
    fun terrainMaterialDecodesFallbackSrgbDetailEmissiveAndProjectorOnlyWhenFlagExceedsOnePointFive() {
        val src = mat("terrain.mat")
        assertTrue(
            "terrain.mat must decode detail XY sample via srgbToLinear when useDetail > 1.5",
            src.contains("if (useDetail > 1.5) {\n                cXY = srgbToLinear(cXY);\n            }"),
        )
        assertTrue(
            "terrain.mat must decode triplanar detail XZ/YZ samples via srgbToLinear when useDetail > 1.5",
            src.contains("if (useDetail > 1.5) {\n                cXZ = srgbToLinear(cXZ);\n            }") &&
                src.contains("if (useDetail > 1.5) {\n                cYZ = srgbToLinear(cYZ);\n            }"),
        )
        assertTrue(
            "terrain.mat must decode emissive XY sample via srgbToLinear when useEmissive > 1.5",
            src.contains("if (useEmissive > 1.5) {\n                eXY = srgbToLinear(eXY);\n            }"),
        )
        assertTrue(
            "terrain.mat must decode triplanar emissive XZ/YZ samples via srgbToLinear when useEmissive > 1.5",
            src.contains("if (useEmissive > 1.5) {\n                eXZ = srgbToLinear(eXZ);\n            }") &&
                src.contains("if (useEmissive > 1.5) {\n                eYZ = srgbToLinear(eYZ);\n            }"),
        )
        assertTrue(
            "terrain.mat must decode projector diffuse sample via srgbToLinear when useProjector > 1.5 inside evalProjectorSlot",
            src.contains(
                "projPlcol = textureLod(materialParams_uProjMap, projTc, projLod);\n" +
                    "            if (useProjector > 1.5) {\n" +
                    "                projPlcol.rgb = srgbToLinear(projPlcol.rgb);\n" +
                    "            }",
            ),
        )
        assertTrue(
            "terrain.mat must decode projector ambient sample via srgbToLinear when useProjector > 1.5 inside evalProjectorSlot",
            src.contains(
                "projAmbTex = textureLod(materialParams_uProjMap, projTc, projMaxLod);\n" +
                    "            if (useProjector > 1.5) {\n" +
                    "                projAmbTex.rgb = srgbToLinear(projAmbTex.rgb);\n" +
                    "            }",
            ),
        )
    }

    @Test
    fun projectorUniformStateTracksShaderSrgbDecodeAcrossUpdatesAndReplacements() {
        val state = ProjectorUniformState<String>()
        val projector = SpotProjector(
            localId = 1L,
            texture = java.util.UUID.randomUUID(),
            origin = Vec3(0f, 0f, 5f),
            axis = Vec3(0f, 0f, -1f),
            right = Vec3(1f, 0f, 0f),
            up = Vec3(0f, 1f, 0f),
            tanHalfFov = 0.5f,
            aspect = 1f,
            near = 0.1f,
            far = 10.1f,
            range = 10f,
            focus = 0f,
            ambiance = 0.1f,
            projLod = 8f,
            colorR = 1f,
            colorG = 1f,
            colorB = 1f,
            falloff = 1f,
            size = 10f,
            center = Vec3(0f, 0f, 0f),
        )
        val texA = "proj-a"
        val texB = "proj-b"

        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY,
            state.updateProjector(projector, texA, requiresShaderSrgbDecode = false),
        )
        assertFalse(state.currentProjectorRequiresShaderSrgbDecode)

        // Same projector & texture with changed decode requirement must re-apply.
        assertEquals(
            ProjectorUniformState.ReprojectAction.APPLY_PROJECTOR_ONLY,
            state.updateProjector(projector, texA, requiresShaderSrgbDecode = true),
        )
        assertTrue(state.currentProjectorRequiresShaderSrgbDecode)

        // Stationary frame with identical decode flag returns NONE.
        assertEquals(
            ProjectorUniformState.ReprojectAction.NONE,
            state.updateProjector(projector, texA, requiresShaderSrgbDecode = true),
        )

        // Preview promotion / replacement updates currentProjectorRequiresShaderSrgbDecode.
        state.onProjectorTextureReplaced(texB, replacementRequiresShaderSrgbDecode = false)
        assertFalse(state.currentProjectorRequiresShaderSrgbDecode)

        state.onProjectorTextureReplaced(texA, replacementRequiresShaderSrgbDecode = true)
        assertTrue(state.currentProjectorRequiresShaderSrgbDecode)

        // Eviction clears decode flag.
        state.onProjectorTextureReplaced(null, replacementRequiresShaderSrgbDecode = true)
        assertFalse(state.currentProjectorRequiresShaderSrgbDecode)
    }

    @Test
    fun allLitShadersApplyAnalyticSplitSumDfgBrdfToBoxProbeWithoutAddingLutSampler() {
        val paramsSrc = File(File(materialsDir(), "include"), "pbr_lit_params.glsl").readText()
        val samplerCount = Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(paramsSrc).count()
        assertEquals(
            "pbr_lit_params.glsl must keep exact 9-sampler budget (8 existing + 1 packed uSpecularMap)",
            9,
            samplerCount,
        )

        for (spec in litShaders) {
            val src = mat(spec.fileName)
            if (spec.fileName == "prim_lit_refract.mat" || spec.fileName == "prim_lit_refract_thin.mat") {
                val parsed = MatFileParser.parse(src)
                val parameterNames = parsed.parameters.map { it.name }.toSet()
                assertTrue(
                    "Refractive variant must reserve the box probe slot for packed transmission/thickness",
                    "#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1" in src &&
                        "#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SKIP_LOCAL_BOX_PROBE)" in src &&
                        "uTransmissionThicknessMap" in parameterNames &&
                        parameterNames.none { it.startsWith("uLocalProbe") || it.startsWith("uIblDiffuseSh") },
                )
                assertEquals(9, Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(src).count())
                continue
            }
            assertTrue(
                "${spec.fileName}: must declare 2-band diffuse SH irradiance uniforms uIblDiffuseSh0..3",
                src.contains("name : uIblDiffuseSh0") &&
                    src.contains("name : uIblDiffuseSh1") &&
                    src.contains("name : uIblDiffuseSh2") &&
                    src.contains("name : uIblDiffuseSh3"),
            )
            assertTrue(
                "${spec.fileName}: must compute analytic split-sum DFG envBrdf with Lagarde specular AO and Jimenez multi-bounce AO",
                src.contains("exp2(-9.28 * probeNdotV)") &&
                    src.contains("vec3 probeBrdf = probeF0 * envBrdf.x + vec3(envBrdf.y);") &&
                    src.contains("float surfaceAo = clamp(material.ambientOcclusion, 0.0, 1.0);") &&
                    src.contains("float probeSpecAo = pbrSpecularAo(probeNdotV, surfaceAo, probeRoughness * probeRoughness);") &&
                    src.contains("vec3 probeSpecOcclusion = pbrGtaoMultiBounce(probeSpecAo, probeF0);") &&
                    src.contains("vec3 probeContribution = probeBoxRadiance * probeBrdf * probeIblIntensity * probeSpecOcclusion * probeBlend;"),
            )
            assertTrue(
                "${spec.fileName}: must restore dielectric diffuse IBL via 2-band SH and Jimenez multi-bounce AO",
                src.contains("vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;") &&
                    src.contains("postAdd += probeContribution + probeDiffuseSh;"),
            )
            assertFalse(
                "${spec.fileName}: must not use unattenuated Schlick Fresnel for box probe radiance",
                src.contains("pow(1.0 - probeNdotV, 5.0)"),
            )
            assertFalse(
                "${spec.fileName}: must not attenuate material.reflectance inside local box probe path",
                src.contains("material.reflectance *= sqrt(max(1.0 - probeBlend, 0.0));"),
            )
            assertTrue(
                "${spec.fileName}: must attenuate ambientOcclusion uniformly by max(1.0 - probeBlend, 0.0) for dielectrics and metals",
                src.contains("material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);"),
            )
        }
    }

    @Test
    fun allLitShadersSupportKhrMaterialsIorAndPackedSpecularWithinNineSamplers() {
        val paramsSrc = File(File(materialsDir(), "include"), "pbr_lit_params.glsl").readText()
        val samplerCount = Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(paramsSrc).count()
        assertTrue("pbr_lit_params.glsl must stay within 9 user samplers (got $samplerCount)", samplerCount <= 9)

        for (spec in litShaders) {
            val src = mat(spec.fileName)
            val matName = spec.fileName.removeSuffix(".mat")
            if (matName in ssrLitMaterials) {
                assertTrue(
                    "${spec.fileName}: must keep reflections : screenspace intact",
                    Regex("""reflections\s*:\s*screenspace\b""").containsMatchIn(src),
                )
            } else {
                assertFalse(
                    "${spec.fileName}: non-SSR prim shader must omit reflections : screenspace",
                    Regex("""reflections\s*:\s*screenspace\b""").containsMatchIn(src),
                )
            }
            assertTrue(
                "${spec.fileName}: must declare IOR and specular uniforms plus packed uSpecularMap",
                src.contains("name : uIor") &&
                    src.contains("name : uSpecularFactor") &&
                    src.contains("name : uSpecularColorFactor") &&
                    src.contains("name : uUseSpecularMap") &&
                    src.contains("name : uKhrSpecularXform") &&
                    src.contains("name : uKhrSpecularRotation") &&
                    src.contains("name : uSpecularMap"),
            )
            if (matName == "prim_lit_refract" || matName == "prim_lit_refract_thin") {
                val expectedRefractionType = if (matName == "prim_lit_refract_thin") "thin" else "solid"
                val refractSamplerCount = Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(src).count()
                assertTrue(
                    "${spec.fileName} must stay within 9 user samplers (got $refractSamplerCount)",
                    refractSamplerCount == 9,
                )
                assertTrue(
                    "${spec.fileName} must declare refractionMode : screenspace, refractionType : $expectedRefractionType, and transmission/volume uniforms",
                    Regex("""refractionMode\s*:\s*screenspace\b""").containsMatchIn(src) &&
                        Regex("""refractionType\s*:\s*$expectedRefractionType\b""").containsMatchIn(src) &&
                        src.contains("name : uTransmission") &&
                        src.contains("name : uThickness") &&
                        src.contains("name : uAbsorption") &&
                        src.contains("#define PBR_LIT_REFRACTIVE 1") &&
                        src.contains("material.ior = clampedIor;") &&
                        src.contains("float transmission = clamp(materialParams.uTransmission, 0.0, 1.0);") &&
                        src.contains("float thickness = max(materialParams.uThickness, 0.0);") &&
                        src.contains("bool useTransmissionMap = mod(ttMask, 2.0) > 0.5;") &&
                        src.contains("bool useThicknessMap = ttMask >= 1.5;") &&
                        src.contains("transmission *= ttTex.r;") &&
                        src.contains("thickness *= ttTex.g;") &&
                        src.contains("transmission *= texture(materialParams_uTransmissionThicknessMap, transUv).r;") &&
                        src.contains("thickness *= texture(materialParams_uTransmissionThicknessMap, thickUv).g;") &&
                        src.contains("material.transmission = clamp(transmission, 0.0, 1.0);") &&
                        src.contains("material.thickness = max(thickness, 0.0);") &&
                        src.contains("material.absorption = max(materialParams.uAbsorption, vec3(0.0));"),
                )
            } else {
                assertTrue(
                    "${spec.fileName}: must map uIor into material.reflectance",
                    src.contains("float clampedIor = max(materialParams.uIor, 1.0);") &&
                        src.contains("float iorRatio = (clampedIor - 1.0) / (clampedIor + 1.0);") &&
                        src.contains("material.reflectance = 2.5 * iorRatio;"),
                )
            }
            assertTrue(
                "${spec.fileName}: must drive material.specularFactor / specularColorFactor",
                src.contains("vec2 specUv = khrUv(uv, materialParams.uKhrSpecularXform, materialParams.uKhrSpecularRotation);") &&
                    src.contains("vec4 specTex = texture(materialParams_uSpecularMap, specUv);") &&
                    src.contains("specTex.rgb = srgbToLinear(specTex.rgb);") &&
                    src.contains("material.specularFactor = specFactor;") &&
                    src.contains("material.specularColorFactor = specColorFactor;"),
            )
            assertTrue(
                "${spec.fileName}: must compute dielectric F0 from reflectance, specularColorFactor, and specularFactor for projector and box probe",
                src.contains("vec3 projDielectricF0 = min(vec3(projDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;") &&
                    src.contains("vec3 probeDielectricF0 = min(vec3(probeDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;"),
            )
        }
    }

    @Test
    fun planarMirrorAndLitProjectorShadowPathsUseTargetedHighpWithoutRaisingMaterialQuality() {
        val mirrorSrc = mat("prim_mirror.mat")
        val mirrorParsed = MatFileParser.parse(mirrorSrc)
        val mirrorMatrixParam = mirrorParsed.parameters.firstOrNull { it.name == "uMirrorMatrix" }
        assertNotNull("prim_mirror.mat must declare uMirrorMatrix", mirrorMatrixParam)
        assertEquals(
            "prim_mirror.mat must declare precision : high on uMirrorMatrix for 256m region UV stability",
            "high",
            mirrorMatrixParam!!.precision,
        )
        assertTrue(
            "prim_mirror.mat must project mirror UVs in highp",
            mirrorParsed.fragmentCode.contains("highp vec3 fragPos = getWorldPosition();") &&
                mirrorParsed.fragmentCode.contains("highp vec4 mirrorClip = materialParams.uMirrorMatrix * vec4(fragPos, 1.0);") &&
                mirrorParsed.fragmentCode.contains("highp vec2 mirrorNdc = clamp(mirrorClip.xy / mirrorClip.w, vec2(-1.0), vec2(1.0));") &&
                mirrorParsed.fragmentCode.contains("highp vec2 mirrorUv = uvToRenderTargetUV(mirrorNdc * 0.5 + vec2(0.5));") &&
                mirrorParsed.fragmentCode.contains("highp vec2 perturbedUv = clamp(mirrorUv + normalOffset, vec2(0.0), vec2(1.0));"),
        )

        val qualityHighPattern = Regex("""\bquality\s*:\s*high\b""")
        val highpProjectorParams = listOf(
            "uProjOrigin",
            "uProjOrigin1",
            "uProjCenter",
            "uProjCenter1",
            "uProjShadowTexelSize",
            "uProjLightSpaceMatrix",
            "uProjLightSpaceMatrix1",
            "uProjShadowMap",
            "uWaterHeight",
            "uUnderwaterCausticsTime",
        )
        for (name in listOf("prim_lit", "prim_lit_mask", "prim_lit_blend", "prim_lit_blend_2pass", "prim_lit_refract", "prim_lit_refract_thin", "terrain")) {
            val raw = File(materialsDir(), "$name.mat").readText()
            val header = extractMaterialHeaderBlock(raw)
            assertFalse(
                "$name.mat must not raise global material quality to high (keep PBR BRDF in mediump)",
                qualityHighPattern.containsMatchIn(header),
            )
            val parsed = MatFileParser.parse(mat("$name.mat"))
            assertEquals(
                "$name.mat must keep default material quality",
                "default",
                parsed.quality,
            )
            val paramsByName = parsed.parameters.associateBy { it.name }
            for (paramName in highpProjectorParams) {
                assertEquals(
                    "$name.mat must parse precision : high on $paramName",
                    "high",
                    paramsByName[paramName]?.precision,
                )
            }
        }

        for (name in listOf("prim_lit_low", "prim_lit_mask_low", "terrain_low")) {
            val parsed = MatFileParser.parse(mat("$name.mat"))
            assertEquals(
                "$name.mat must declare quality : low for DeviceTier.CONSTRAINED",
                "low",
                parsed.quality,
            )
            val paramsByName = parsed.parameters.associateBy { it.name }
            for (paramName in highpProjectorParams) {
                assertEquals(
                    "$name.mat must preserve precision : high on $paramName under quality : low",
                    "high",
                    paramsByName[paramName]?.precision,
                )
            }
            if (name == "terrain_low") {
                assertEquals(
                    "terrain_low.mat must preserve precision : high on uComposition under quality : low",
                    "high",
                    paramsByName["uComposition"]?.precision,
                )
            }
        }
    }

    @Test
    fun allLitWorldMaterialsEvaluateZUpAerialPerspectiveWithFogVariantFilterAndZeroExtraSamplers() {
        val transparentPostLitMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_low.mat",
            "prim_lit_mask_low.mat",
            "avatar_skin_sss.mat",
            "avatar_skin_sss_mask.mat",
            "terrain.mat",
            "terrain_low.mat",
            "prim_mirror.mat",
        )
        val additivePostLitMaterials = listOf(
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
        )
        val allNineLitMaterials = transparentPostLitMaterials + additivePostLitMaterials
        val expectedAerialParams = mapOf(
            "uAerialFogParams" to "float4",
            "uAerialFogColor" to "float3",
            "uAerialFogInscatterColor" to "float3",
            "uAerialFogLightDirPower" to "float4",
        )

        for (fileName in allNineLitMaterials) {
            val parsed = MatFileParser.parse(mat(fileName))
            assertTrue(
                "$fileName must filter built-in Filament 'fog' variant",
                parsed.variantFilter.any { it.equals("fog", ignoreCase = true) },
            )
            assertFalse(
                "$fileName must never filter 'ssr' variant",
                parsed.variantFilter.any { it.equals("ssr", ignoreCase = true) },
            )
            val isLowTier = fileName.endsWith("_low.mat")
            if (isLowTier) {
                assertTrue(
                    "$fileName must filter 'vsm' variant on CONSTRAINED low-tier material",
                    parsed.variantFilter.any { it.equals("vsm", ignoreCase = true) },
                )
                assertTrue(
                    "$fileName must filter 'motionVectors' variant on CONSTRAINED low-tier material",
                    parsed.variantFilter.any { it.equals("motionVectors", ignoreCase = true) },
                )
            } else {
                assertFalse(
                    "$fileName must never filter 'vsm' variant",
                    parsed.variantFilter.any { it.equals("vsm", ignoreCase = true) },
                )
            }
            val paramsByName = parsed.parameters.associateBy { it.name }
            for ((paramName, expectedType) in expectedAerialParams) {
                assertEquals(
                    "$fileName must declare $paramName as $expectedType",
                    expectedType,
                    paramsByName[paramName]?.type,
                )
            }
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must remain within Filament FL1 9-sampler limit (got $samplerCount)",
                samplerCount <= 9,
            )
            val filterMask = MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter)
            assertTrue(
                "$fileName variantFilter mask must set UserVariantFilterBit.FOG",
                (filterMask and Material.UserVariantFilterBit.FOG) != 0,
            )
            assertEquals(
                "$fileName variantFilter mask must not set UserVariantFilterBit.SSR",
                0,
                filterMask and Material.UserVariantFilterBit.SSR,
            )
            if (isLowTier) {
                assertTrue(
                    "$fileName variantFilter mask must set UserVariantFilterBit.VSM",
                    (filterMask and Material.UserVariantFilterBit.VSM) != 0,
                )
            } else {
                assertEquals(
                    "$fileName variantFilter mask must not set UserVariantFilterBit.VSM",
                    0,
                    filterMask and Material.UserVariantFilterBit.VSM,
                )
            }
        }
    }

    @Test
    fun allMaterialsFilterBuiltInFilamentFogVariant() {
        val matFiles = materialsDir()
            .listFiles { file -> file.isFile && file.extension == "mat" }
            ?.sortedBy { it.name }
            .orEmpty()
        assertTrue("Expected .mat definitions in ${materialsDir().path}", matFiles.isNotEmpty())

        for (file in matFiles) {
            val parsed = MatFileParser.parse(mat(file.name))
            assertTrue(
                "${file.name} must filter built-in Filament 'fog' variant (Linkpoint disables View.FogOptions in favor of Z-up shader fog)",
                parsed.variantFilter.any { it.equals("fog", ignoreCase = true) },
            )
            val filterMask = MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter)
            assertTrue(
                "${file.name} variantFilter mask must set UserVariantFilterBit.FOG",
                (filterMask and Material.UserVariantFilterBit.FOG) != 0,
            )
        }
    }

    @Test
    fun avatarSkinSubsurfaceMaterialsSatisfyShadingModelVariantFilterPrepareOrderAndSamplerBudget() {
        val specs = listOf(
            Triple("avatar_skin_sss.mat", "opaque", false),
            Triple("avatar_skin_sss_mask.mat", "masked", true),
        )
        val normalAssignPattern = Regex("""\bmaterial\.normal\s*=""")
        val doubleSidedFalsePattern = Regex("""\bdoubleSided\s*:\s*false\b""")
        val doubleSidedTruePattern = Regex("""\bdoubleSided\s*:\s*true\b""")
        val vertexDomainObjectPattern = Regex("""\bvertexDomain\s*:\s*object\b""")

        for ((fileName, expectedBlending, expectAlphaToCoverage) in specs) {
            val raw = File(materialsDir(), fileName).readText()
            val header = extractMaterialHeaderBlock(raw)
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)

            assertEquals("$fileName must declare shadingModel : subsurface", "subsurface", parsed.shadingModel)
            assertEquals("$fileName must declare blending : $expectedBlending", expectedBlending, parsed.blending)
            assertEquals("$fileName must declare vertexDomain : object", "object", parsed.vertexDomain)
            assertTrue("$fileName header must explicitly declare vertexDomain : object", vertexDomainObjectPattern.containsMatchIn(header))
            assertTrue("$fileName header must explicitly declare doubleSided : false", doubleSidedFalsePattern.containsMatchIn(header))
            assertFalse("$fileName header must not declare doubleSided : true", doubleSidedTruePattern.containsMatchIn(header))
            assertFalse("$fileName parsed doubleSided must be false", parsed.doubleSided)
            assertEquals("$fileName alphaToCoverage mismatch", expectAlphaToCoverage, parsed.alphaToCoverage)

            assertTrue("$fileName must filter stereo variant", parsed.variantFilter.any { it.equals("stereo", ignoreCase = true) })
            assertTrue("$fileName must filter fog variant", parsed.variantFilter.any { it.equals("fog", ignoreCase = true) })
            assertFalse("$fileName must NEVER filter ssr variant", parsed.variantFilter.any { it.equals("ssr", ignoreCase = true) })
            assertFalse("$fileName must NEVER filter vsm variant", parsed.variantFilter.any { it.equals("vsm", ignoreCase = true) })
            val filterMask = MobileMaterialCompiler.mapVariantFilterMask(parsed.variantFilter)
            assertEquals("$fileName variantFilter mask must not set SSR", 0, filterMask and Material.UserVariantFilterBit.SSR)
            assertEquals("$fileName variantFilter mask must not set VSM", 0, filterMask and Material.UserVariantFilterBit.VSM)

            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertEquals("$fileName must stay at exactly 9 user samplers (zero extra samplers)", 9, samplerCount)
            val paramsByName = parsed.parameters.associateBy { it.name }
            assertEquals("$fileName must declare uSubsurfaceThickness as float", "float", paramsByName["uSubsurfaceThickness"]?.type)
            assertEquals("$fileName must declare uSubsurfacePower as float", "float", paramsByName["uSubsurfacePower"]?.type)
            assertEquals("$fileName must declare uSubsurfaceColor as float3", "float3", paramsByName["uSubsurfaceColor"]?.type)

            val materialFnStart = expanded.indexOf("void material(inout MaterialInputs material)")
            assertTrue("$fileName: material() entry point must exist", materialFnStart >= 0)
            val body = expanded.substring(materialFnStart)
            val gateIndex = body.indexOf("if (materialParams.uUseNormalMap > 0.5)")
            val prepareIndex = body.indexOf("prepareMaterial(material);")
            val normalMatch = normalAssignPattern.find(body)
            assertTrue("$fileName: normal map gate must exist", gateIndex >= 0)
            assertTrue("$fileName: prepareMaterial(material) must exist", prepareIndex >= 0)
            assertNotNull("$fileName: material.normal assignment must exist", normalMatch)
            assertTrue("$fileName: normal map gate must precede material.normal", gateIndex < normalMatch!!.range.first)
            assertTrue("$fileName: material.normal must precede prepareMaterial(material)", normalMatch.range.first < prepareIndex)
            assertFalse(
                "$fileName: material.normal must not be assigned after prepareMaterial(material)",
                normalAssignPattern.containsMatchIn(body.substring(prepareIndex)),
            )

            assertTrue("$fileName must define PBR_LIT_SUBSURFACE", body.contains("#define PBR_LIT_SUBSURFACE 1"))
            assertTrue("$fileName must assign material.thickness", body.contains("material.thickness = clamp(materialParams.uSubsurfaceThickness, 0.0, 1.0);"))
            assertTrue("$fileName must assign material.subsurfacePower", body.contains("material.subsurfacePower = max(materialParams.uSubsurfacePower, 0.001);"))
            assertTrue("$fileName must assign material.subsurfaceColor", body.contains("material.subsurfaceColor = max(materialParams.uSubsurfaceColor, vec3(0.0));"))
        }
    }

    @Test
    fun allSixteenLocalProbeLitVariantsGateNativeIblAndEvaluateSecondaryClearcoatAndSheenLobesWithinNineSamplers() {
        val coreLitProbeVariants = listOf(
            "prim_lit.mat",
            "prim_lit_instanced.mat",
            "prim_lit_mask.mat",
            "prim_lit_mask_instanced.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
        )
        val subsurfaceProbeVariants = listOf(
            "avatar_skin_sss.mat",
            "avatar_skin_sss_mask.mat",
        )
        val extProbeVariants = listOf(
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_instanced.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_mask_instanced.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        val allFourteen = coreLitProbeVariants + subsurfaceProbeVariants + extProbeVariants
        assertEquals("Expected 14 FL1 lit local-probe variants", 14, allFourteen.size)

        for (fileName in allFourteen) {
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must stay within 9-sampler Filament FL1 budget (got $samplerCount)",
                samplerCount <= 9,
            )
            assertTrue(
                "$fileName must gate local probe replacement on uLocalProbeParams.w <= 0.5 so camera-enclosing probes preserve native IBL and SSAO",
                expanded.contains("if (materialParams.uLocalProbeWeight > 0.001 && materialParams.uLocalProbeParams.w <= 0.5)"),
            )
            if (fileName in subsurfaceProbeVariants) {
                assertTrue(
                    "$fileName must guard clearcoat/sheen lobes with #ifndef PBR_LIT_SUBSURFACE",
                    expanded.contains("#define PBR_LIT_SUBSURFACE 1") && expanded.contains("#ifndef PBR_LIT_SUBSURFACE"),
                )
            } else {
                assertTrue(
                    "$fileName must evaluate analytic secondary-probe sheen IBL lobe via pbrSheenDfg",
                    expanded.contains("float probeSheenDfg = pbrSheenDfg(probeNdotV, probeSheenRoughness);") &&
                        expanded.contains("probeSheenScaling = clamp(1.0 - probeSheenMax * probeSheenDfg, 0.0, 1.0);"),
                )
                assertTrue(
                    "$fileName must evaluate analytic secondary-probe clearcoat IBL lobe with Fresnel attenuation (1.0 - Fc)",
                    expanded.contains("float probeCcFc = pbrClearCoatFresnel(probeCcNoV, probeCcStrength);") &&
                        expanded.contains("probeCcAttenuation = 1.0 - probeCcFc;") &&
                        expanded.contains("float probeBaseEnergyScale = probeSheenScaling * probeCcAttenuation;") &&
                        expanded.contains("probeContribution *= probeBaseEnergyScale;") &&
                        expanded.contains("probeDiffuseSh *= probeBaseEnergyScale;") &&
                        expanded.contains("postAdd += probeSheenContribution * probeCcAttenuation + probeCcContribution;"),
                )
                if (fileName in extProbeVariants) {
                    assertTrue(
                        "$fileName must transform material.clearCoatNormal via getWorldTangentFrame()",
                        expanded.contains("vec3 probeCcNormal = normalize(getWorldTangentFrame() * material.clearCoatNormal);"),
                    )
                } else {
                    assertTrue(
                        "$fileName must evaluate core clearcoat lobe with geometric world normal",
                        expanded.contains("vec3 probeCcNormal = getWorldGeometricNormalVector();"),
                    )
                }
            }
        }
    }

    @Test
    fun coreAndExtendedLocalProbeShadersShareSphericalAndBoxParallaxInclude() {
        val includeDir = File(materialsDir(), "include")
        val corePost = File(includeDir, "pbr_lit_normal_and_post.glsl").readText()
        val extPost = File(includeDir, "pbr_lit_ext_post.glsl").readText()
        assertTrue(
            "pbr_lit_normal_and_post.glsl must include shared pbr_local_probe_post.glsl",
            corePost.contains("//!include pbr_local_probe_post.glsl"),
        )
        assertTrue(
            "pbr_lit_ext_post.glsl must include shared pbr_local_probe_post.glsl",
            extPost.contains("//!include pbr_local_probe_post.glsl"),
        )

        val probeMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        for (fileName in probeMaterials) {
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue("$fileName must stay within 9 Filament FL1 samplers (got $samplerCount)", samplerCount <= 9)
            assertTrue(
                "$fileName must branch on materialParams.uLocalProbeParams.z > 0.5",
                expanded.contains("materialParams.uLocalProbeParams.z > 0.5"),
            )
            assertTrue(
                "$fileName must support radial ellipsoid smoothstep falloff and preserve box Chebyshev-norm falloff",
                expanded.contains("length(probeSignedNormPos)") &&
                    expanded.contains("max(abs(probeSignedNormPos.x), max(abs(probeSignedNormPos.y), abs(probeSignedNormPos.z)))") &&
                    expanded.contains("1.0 - smoothstep(0.85, 1.0, probeDistNorm)"),
            )
            assertTrue(
                "$fileName must implement quadratic ray-ellipsoid intersection and preserve box AABB slab intersection",
                expanded.contains("float probeDisc = probeB * probeB - probeA * probeC;") &&
                    expanded.contains("probeTHit = max((-probeB + sqrt(probeDisc)) / probeA, 0.0);") &&
                    expanded.contains("vec3 probeTLargest = max(probeTMax, probeTMin);"),
            )
        }
    }

    @Test
    fun allLitShadersDeclareNativeDiffuseTransmissionWithinNineSamplers() {
        val baseLitMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_low.mat",
            "prim_lit_instanced.mat",
        )
        for (fileName in baseLitMaterials) {
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val paramsByName = parsed.parameters.associateBy { it.name }
            assertEquals(
                "$fileName must declare uDiffuseTransmissionFactor as float",
                "float",
                paramsByName["uDiffuseTransmissionFactor"]?.type,
            )
            assertEquals(
                "$fileName must declare uDiffuseTransmissionColor as float3",
                "float3",
                paramsByName["uDiffuseTransmissionColor"]?.type,
            )
            val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
            assertTrue(
                "$fileName must remain within Filament FL1 9-sampler budget (got $samplerCount)",
                samplerCount <= 9,
            )
            assertTrue(
                "$fileName must assign material.diffuseTransmission from uDiffuseTransmissionFactor",
                expanded.contains("material.diffuseTransmission = clamp(materialParams.uDiffuseTransmissionFactor, 0.0, 1.0);"),
            )
            assertTrue(
                "$fileName must assign material.diffuseTransmissionColor from uDiffuseTransmissionColor",
                expanded.contains("material.diffuseTransmissionColor = clamp(materialParams.uDiffuseTransmissionColor, vec3(0.0), vec3(1.0));"),
            )
            assertTrue(
                "$fileName must zero material.diffuseTransmission on the legacy specular path",
                expanded.contains("material.diffuseTransmission = 0.0;") &&
                    expanded.contains("material.diffuseTransmissionColor = vec3(0.0);"),
            )
        }

        val fl1ExtMaterials = listOf(
            "prim_lit_ext.mat",
            "prim_lit_ext_mask.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_mask.mat",
            "prim_lit_ext_probe_blend.mat",
        )
        val fl2ExtMaterials = listOf(
            "prim_lit_ext_fl2.mat",
            "prim_lit_ext_fl2_mask.mat",
            "prim_lit_ext_fl2_blend.mat",
        )
        for (fileName in fl1ExtMaterials + fl2ExtMaterials) {
            val expanded = mat(fileName)
            val parsed = MatFileParser.parse(expanded)
            val paramsByName = parsed.parameters.associateBy { it.name }
            assertEquals(
                "$fileName must declare uDiffuseTransmissionFactor as float",
                "float",
                paramsByName["uDiffuseTransmissionFactor"]?.type,
            )
            assertEquals(
                "$fileName must declare uDiffuseTransmissionColor as float3",
                "float3",
                paramsByName["uDiffuseTransmissionColor"]?.type,
            )
            assertEquals(
                "$fileName must declare uDiffuseTransmissionChannelMask as float",
                "float",
                paramsByName["uDiffuseTransmissionChannelMask"]?.type,
            )
            assertEquals(
                "$fileName must declare uKhrDiffuseTransmissionXform as float4",
                "float4",
                paramsByName["uKhrDiffuseTransmissionXform"]?.type,
            )
            assertEquals(
                "$fileName must declare uKhrDiffuseTransmissionRotation as float2",
                "float2",
                paramsByName["uKhrDiffuseTransmissionRotation"]?.type,
            )
            if (fileName in fl1ExtMaterials) {
                val samplerCount = parsed.parameters.count { it.type.startsWith("sampler") }
                assertTrue(
                    "$fileName must remain within Filament FL1 9-sampler budget (got $samplerCount)",
                    samplerCount <= 9,
                )
            }
            assertTrue(
                "$fileName must sample diffuse transmission factor (A) and color (RGB) from materialParams_uSheenMap",
                expanded.contains("materialParams.uDiffuseTransmissionChannelMask > 0.5") &&
                    expanded.contains("texture(materialParams_uSheenMap, dtUv)") &&
                    expanded.contains("dtFactor *= dtTex.a;") &&
                    expanded.contains("dtColor *= dtTex.rgb;") &&
                    expanded.contains("material.diffuseTransmission = clamp(dtFactor, 0.0, 1.0);") &&
                    expanded.contains("material.diffuseTransmissionColor = clamp(dtColor, vec3(0.0), vec3(1.0));"),
            )
            assertTrue(
                "$fileName must zero material.diffuseTransmission on the legacy specular path",
                expanded.contains("material.diffuseTransmission = 0.0;") &&
                    expanded.contains("material.diffuseTransmissionColor = vec3(0.0);"),
            )
        }

        for (sssFile in listOf("avatar_skin_sss.mat", "avatar_skin_sss_mask.mat")) {
            val expanded = mat(sssFile)
            assertTrue(
                "$sssFile must guard diffuseTransmission assignments behind #ifndef PBR_LIT_SUBSURFACE",
                expanded.contains("#define PBR_LIT_SUBSURFACE 1") &&
                    expanded.contains("#ifndef PBR_LIT_SUBSURFACE"),
            )
        }
    }

    @Test
    fun fl2RefractiveShadersEnableLocalProbePostLightingWithinTenSamplers() {
        for ((fileName, expectedRefractionType) in listOf(
            "prim_lit_refract_fl2.mat" to "solid",
            "prim_lit_refract_thin_fl2.mat" to "thin",
        )) {
            val src = mat(fileName)
            val parsed = MatFileParser.parse(src)
            val parameterNames = parsed.parameters.map { it.name }.toSet()
            assertEquals("$fileName must declare featureLevel : 2", 2, parsed.featureLevel)
            assertEquals(
                "$fileName must declare exactly 10 user samplers (9 refractive + uLocalProbeMap)",
                10,
                Regex("""type\s*:\s*sampler(?:2d|Cubemap)\b""").findAll(src).count(),
            )
            assertTrue(
                "$fileName must declare transmission/thickness, local probe, and 2-band diffuse SH uniforms",
                "uTransmissionThicknessMap" in parameterNames &&
                    "uLocalProbeMap" in parameterNames &&
                    "uLocalProbeWeight" in parameterNames &&
                    "uIblDiffuseSh0" in parameterNames &&
                    "uIblDiffuseSh1" in parameterNames &&
                    "uIblDiffuseSh2" in parameterNames &&
                    "uIblDiffuseSh3" in parameterNames,
            )
            assertFalse(
                "$fileName must not define PBR_LIT_SKIP_LOCAL_BOX_PROBE",
                "#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1" in src,
            )
            assertTrue(
                "$fileName must evaluate local probe specular + diffuse SH using refractive IOR F0",
                Regex("""refractionMode\s*:\s*screenspace\b""").containsMatchIn(src) &&
                    Regex("""refractionType\s*:\s*$expectedRefractionType\b""").containsMatchIn(src) &&
                    src.contains("#define PBR_LIT_REFRACTIVE 1") &&
                    src.contains("vec3 evalShDiffuse(") &&
                    src.contains("float probeIor = max(materialParams.uIor, 1.0);") &&
                    src.contains("vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;") &&
                    src.contains("material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);"),
            )
            if (expectedRefractionType == "thin") {
                assertFalse("$fileName must omit material.dispersion", src.contains("material.dispersion"))
            } else {
                assertTrue("$fileName must keep material.dispersion", src.contains("material.dispersion = max(materialParams.uDispersion, 0.0);"))
            }
        }
    }

    @Test
    fun postLightingDiffuseTermsAttenuateByTransmissionWhileKeepingSpecularUnattenuated() {
        val refractiveMaterials = listOf(
            "prim_lit_refract.mat",
            "prim_lit_refract_fl2.mat",
            "prim_lit_refract_thin.mat",
            "prim_lit_refract_thin_fl2.mat",
        )
        val standardLitMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_mask.mat",
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_low.mat",
        )
        val extendedLitMaterials = listOf(
            "prim_lit_ext.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_proj.mat",
            "prim_lit_ext_fl2.mat",
            "prim_lit_ext_fl3.mat",
        )
        val terrainMaterials = listOf(
            "terrain.mat",
            "terrain_low.mat",
        )
        val subsurfaceMaterials = listOf(
            "avatar_skin_sss.mat",
            "avatar_skin_sss_mask.mat",
        )

        val corePostMaterials = refractiveMaterials + standardLitMaterials + terrainMaterials + subsurfaceMaterials
        for (fileName in corePostMaterials) {
            val src = mat(fileName)
            assertTrue(
                "$fileName must initialize postDiffuseTransmissionScale and guard diffuseTransmission/transmission fields",
                src.contains("float postDiffuseTransmissionScale = 1.0;") &&
                    src.contains("#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SUBSURFACE)\n        postDiffuseTransmissionScale *= (1.0 - material.diffuseTransmission);\n#endif") &&
                    src.contains("#ifdef PBR_LIT_REFRACTIVE\n        postDiffuseTransmissionScale *= (1.0 - material.transmission);\n#endif"),
            )
            assertEquals(
                "$fileName must pass attenuated baseColor.rgb to both evalProjectorSlot calls",
                2,
                Regex("""material\.baseColor\.rgb \* postDiffuseTransmissionScale,""").findAll(src).count(),
            )
            assertTrue(
                "$fileName must attenuate amblitTerm by postDiffuseTransmissionScale",
                src.contains("* (material.baseColor.rgb / 3.14159265) * postDiffuseTransmissionScale"),
            )
            assertTrue(
                "$fileName must keep projF0 unattenuated",
                src.contains("vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);") &&
                    src.contains("vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);"),
            )
            if (fileName in terrainMaterials) {
                assertTrue("$fileName must define TERRAIN_SKIP_LOCAL_BOX_PROBE", src.contains("#define TERRAIN_SKIP_LOCAL_BOX_PROBE 1"))
            }
            if (fileName in subsurfaceMaterials) {
                assertTrue("$fileName must define PBR_LIT_SUBSURFACE", src.contains("#define PBR_LIT_SUBSURFACE 1"))
            }
            if (fileName in refractiveMaterials) {
                assertTrue("$fileName must define PBR_LIT_REFRACTIVE", src.contains("#define PBR_LIT_REFRACTIVE 1"))
            }
        }

        for (fileName in extendedLitMaterials) {
            val src = mat(fileName)
            assertTrue(
                "$fileName must compute postDiffuseTransmissionScale from material.diffuseTransmission",
                src.contains("float postDiffuseTransmissionScale = 1.0 - material.diffuseTransmission;"),
            )
            assertEquals(
                "$fileName must pass attenuated baseColor.rgb to both evalProjectorSlot calls",
                2,
                Regex("""material\.baseColor\.rgb \* postDiffuseTransmissionScale,""").findAll(src).count(),
            )
            assertTrue(
                "$fileName must attenuate amblitTerm by postDiffuseTransmissionScale",
                src.contains("* (material.baseColor.rgb / 3.14159265) * postDiffuseTransmissionScale"),
            )
            assertTrue(
                "$fileName must keep projF0 unattenuated",
                src.contains("vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);") &&
                    src.contains("vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);"),
            )
        }

        val localProbeMaterials = listOf(
            "prim_lit.mat",
            "prim_lit_blend.mat",
            "prim_lit_refract_fl2.mat",
            "prim_lit_refract_thin_fl2.mat",
            "prim_lit_ext_probe.mat",
            "prim_lit_ext_probe_blend.mat",
            "avatar_skin_sss.mat",
        )
        for (fileName in localProbeMaterials) {
            val src = mat(fileName)
            assertTrue(
                "$fileName must attenuate probeDiffuseColor by postDiffuseTransmissionScale while preserving probeDiffuseSh and unattenuated specular probeF0",
                src.contains("vec3 probeDiffuseColor = c.rgb * (1.0 - material.metallic) * postDiffuseTransmissionScale;") &&
                    src.contains("vec3 probeDiffuseColor = material.baseColor.rgb * (1.0 - material.metallic) * postDiffuseTransmissionScale;") &&
                    src.contains("vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;") &&
                    src.contains("vec3 probeF0 = mix(probeDielectricF0, c.rgb, material.metallic);") &&
                    src.contains("vec3 probeF0 = mix(probeDielectricF0, material.baseColor.rgb, material.metallic);"),
            )
        }
    }

    @Test
    fun uvRotationHelpersPrecomputeCosSinWithoutFragmentTrig() {
        val helpersSrc = File(File(materialsDir(), "include"), "pbr_lit_helpers.glsl").readText()
        // Strip single-line comments so doc comments explaining rot = vec2(cos(angle), sin(angle)) don't false-positive.
        val helpersCode = helpersSrc.lineSequence()
            .map { line -> line.substringBefore("//") }
            .joinToString("\n")
        assertFalse(
            "pbr_lit_helpers.glsl must not call cos() per fragment",
            Regex("""\bcos\s*\(""").containsMatchIn(helpersCode),
        )
        assertFalse(
            "pbr_lit_helpers.glsl must not call sin() per fragment",
            Regex("""\bsin\s*\(""").containsMatchIn(helpersCode),
        )
        assertTrue(
            "teUv must accept precomputed vec2 rot with Second Life (-sin, +sin) sign convention",
            helpersCode.contains("vec2 teUv(vec2 uv, vec2 repeat, vec2 offset, vec2 rot)") &&
                helpersCode.contains("return vec2(centered.x * rot.x - centered.y * rot.y, centered.x * rot.y + centered.y * rot.x) * repeat + vec2(0.5) + offset;"),
        )
        assertTrue(
            "khrUv must accept precomputed vec2 rot with glTF KHR_texture_transform (+sin, -sin) sign convention",
            helpersCode.contains("vec2 khrUv(vec2 uv, vec4 xform, vec2 rot)") &&
                helpersCode.contains("return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;"),
        )

        val targets = litShaders.map { it.fileName } + listOf(
            "prim_mirror.mat",
            "prim.mat",
            "prim_instanced.mat",
            "prim_mask.mat",
            "prim_mask_instanced.mat",
            "prim_blend.mat",
            "prim_blend_2pass.mat",
        )
        val rotationParamRegex = Regex("""\{\s*type\s*:\s*([^,\s]+)\s*,\s*name\s*:\s*(u(?:Khr[A-Za-z]*)?Rotation)\b([^}]*)\}""")
        for (fileName in targets) {
            val src = mat(fileName)
            val matches = rotationParamRegex.findAll(src).toList()
            assertTrue("$fileName must declare at least uRotation", matches.any { it.groupValues[2] == "uRotation" })
            for (match in matches) {
                val type = match.groupValues[1]
                val name = match.groupValues[2]
                val tail = match.groupValues[3]
                assertEquals("$fileName: $name must be declared as float2", "float2", type)
                assertTrue(
                    "$fileName: $name must declare default : [1.0, 0.0] to avoid zero-vector UV collapse",
                    Regex("""default\s*:\s*\[\s*1\.0\s*,\s*0\.0\s*]""").containsMatchIn(tail),
                )
            }
        }
    }
}
