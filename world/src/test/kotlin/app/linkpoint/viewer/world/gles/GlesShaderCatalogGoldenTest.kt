package app.linkpoint.viewer.world.gles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest

/**
 * Byte-for-byte golden digest regression test for [GlesShaderCatalog].
 *
 * Digests were captured pre-split from the monolithic `GlesShaderLibrary.kt` across
 * every `(GlesShaderProgramId, useEs3, GlesShaderProfile)` combination and every
 * `instancedShaderPair` combination.
 */
class GlesShaderCatalogGoldenTest {
    @Test
    fun `every standard shaderPair matches pre-split GLSL output byte-for-byte`() {
        var checked = 0
        val mismatches = mutableListOf<String>()
        for (id in GlesShaderProgramId.entries) {
            for (useEs3 in listOf(false, true)) {
                for (profile in GlesShaderProfile.entries) {
                    val key = Triple(id, useEs3, profile)
                    val expected = EXPECTED_STANDARD_DIGESTS[key]
                        ?: error("Missing golden digest for $key")
                    val pair = GlesShaderCatalog.shaderPair(id, useEs3 = useEs3, profile = profile)
                    val actual = sha256(pair)
                    if (actual != expected) {
                        mismatches += "GLSL mismatch for $key expected=$expected actual=$actual"
                    }
                    checked++
                }
            }
        }
        assertEquals(EXPECTED_STANDARD_DIGESTS.size, checked)
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun `every instancedShaderPair matches pre-split GLSL output byte-for-byte`() {
        var nonNullCount = 0
        val mismatches = mutableListOf<String>()
        for (id in GlesShaderProgramId.entries) {
            for (profile in GlesShaderProfile.entries) {
                val key = id to profile
                val pair = GlesShaderCatalog.instancedShaderPair(id, profile = profile)
                val expected = EXPECTED_INSTANCED_DIGESTS[key]
                if (expected == null) {
                    assertNull("Expected null instanced shader for $key", pair)
                } else {
                    val actual = requireNotNull(pair) { "Expected non-null instanced shader for $key" }
                    val digest = sha256(actual)
                    if (digest != expected) {
                        mismatches += "Instanced GLSL mismatch for $key expected=$expected actual=$digest"
                    }
                    nonNullCount++
                }
            }
        }
        assertEquals(EXPECTED_INSTANCED_DIGESTS.size, nonNullCount)
        assertEquals(emptyList<String>(), mismatches)
    }

    @Test
    fun `every generated shader satisfies GLSL cubemap precision, function declarations, and arity contracts`() {
        val shaderEntries = collectAllGeneratedShaders()
        val violations = mutableListOf<String>()
        for ((label, stage, source) in shaderEntries) {
            violations += validateGlslContracts(label = "$label[$stage]", source = source)
        }

        val glslangPath = findGlslangValidator()
        if (glslangPath != null) {
            val tempDir = Files.createTempDirectory("linkpoint-glsl-validate")
            try {
                for ((index, entry) in shaderEntries.withIndex()) {
                    val (label, stage, source) = entry
                    val ext = if (stage == "vert") "vert" else "frag"
                    val shaderFile = tempDir.resolve("shader_$index.$ext").toFile()
                    shaderFile.writeText(source)
                    val process = ProcessBuilder(glslangPath, shaderFile.absolutePath)
                        .redirectErrorStream(true)
                        .start()
                    val output = process.inputStream.bufferedReader().readText().trim()
                    val exitCode = process.waitFor()
                    if (exitCode != 0) {
                        violations += "glslangValidator failed for $label[$stage] (exit=$exitCode): $output"
                    }
                }
            } finally {
                val deleted = tempDir.toFile().deleteRecursively()
                assertTrue("Failed to clean up temporary GLSL validation directory", deleted)
            }
        }

        assertEquals(emptyList<String>(), violations)
    }

    @Test
    fun `extended PBR fragment shaders maintain ES 3 precision, probe, projector, and lighting parity`() {
        for (instanced in listOf(false, true)) {
            val src = GlesLitExtShaders.litExtFragmentShader(instanced = instanced)
            val tag = "litExtFragmentShader(instanced=$instanced)"
            assertTrue("$tag must declare precision mediump samplerCube;", src.contains("precision mediump samplerCube;"))
            assertTrue("$tag must call sampleLocalProbeRadiance", src.contains("sampleLocalProbeRadiance("))
            assertTrue(
                "$tag must pass 4 arguments to evalSpotProjectorsDiffuse",
                src.contains("evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb, viewDir)"),
            )
            assertTrue("$tag must scale IBL by uIblParams.z * uIblAmbiance", src.contains("uIblParams.z * uIblAmbiance"))
            assertTrue("$tag must scale point lights by att * 2.2", src.contains("att * 2.2"))
            assertTrue("$tag must scale PBR skin SSS by (1.0 - metallic)", src.contains(") * (1.0 - metallic);"))
            assertTrue("$tag must add pointLightSss in non-PBR skin SSS", src.contains("+ pointLightSss;"))
        }
    }

    private fun collectAllGeneratedShaders(): List<Triple<String, String, String>> {
        val result = mutableListOf<Triple<String, String, String>>()
        for (id in GlesShaderProgramId.entries) {
            for (useEs3 in listOf(false, true)) {
                for (profile in GlesShaderProfile.entries) {
                    val pair = GlesShaderCatalog.shaderPair(id, useEs3 = useEs3, profile = profile)
                    val label = "standard($id, es3=$useEs3, profile=$profile)"
                    result += Triple(label, "vert", pair.vertexSource)
                    result += Triple(label, "frag", pair.fragmentSource)
                }
            }
            for (profile in GlesShaderProfile.entries) {
                val pair = GlesShaderCatalog.instancedShaderPair(id, profile = profile) ?: continue
                val label = "instanced($id, profile=$profile)"
                result += Triple(label, "vert", pair.vertexSource)
                result += Triple(label, "frag", pair.fragmentSource)
            }
        }
        return result
    }

    private fun validateGlslContracts(
        label: String,
        source: String,
    ): List<String> {
        val violations = mutableListOf<String>()
        val stripped = GLSL_COMMENT_REGEX.replace(source, "")
        val isEs3 = ES3_VERSION_REGEX.containsMatchIn(stripped)

        // 1. Check GLSL ES 3.00 section 4.5.4: samplerCube has no default precision.
        if (isEs3) {
            var hasDefaultSamplerCubePrecision = false
            for (rawLine in stripped.lines()) {
                val line = rawLine.trim()
                if (line.isEmpty() || line.startsWith("#")) continue
                if (SAMPLER_CUBE_PRECISION_REGEX.containsMatchIn(line)) {
                    hasDefaultSamplerCubePrecision = true
                    continue
                }
                val uniformMatch = UNIFORM_SAMPLER_CUBE_REGEX.find(line)
                if (uniformMatch != null) {
                    val inlinePrecision = uniformMatch.groupValues[1]
                    if (inlinePrecision.isEmpty() && !hasDefaultSamplerCubePrecision) {
                        val uniformName = uniformMatch.groupValues[2]
                        violations += "$label: unqualified 'uniform samplerCube $uniformName' without 'precision <qual> samplerCube;'"
                    }
                }
            }
        }

        // 2. Collect function-like macros and strip preprocessor directive lines.
        val functionMacros = HashSet<String>()
        val codeWithoutDirectives = StringBuilder()
        for (rawLine in stripped.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.startsWith("#")) {
                val macroMatch = FUNC_MACRO_REGEX.find(trimmed)
                if (macroMatch != null) {
                    val added = functionMacros.add(macroMatch.groupValues[1])
                    check(added || macroMatch.groupValues[1] in functionMacros)
                }
                codeWithoutDirectives.appendLine()
            } else {
                codeWithoutDirectives.appendLine(rawLine)
            }
        }
        val code = codeWithoutDirectives.toString()

        // 3. Parse all user-defined function definitions & prototypes (name -> set of arities).
        val declaredFunctions = LinkedHashMap<String, MutableSet<Int>>()
        val declarationCallPositions = HashSet<Int>()
        for (match in FUNC_DECL_REGEX.findAll(code)) {
            val name = match.groupValues[1]
            if (name in GLSL_KEYWORDS || name in GLSL_TYPE_CONSTRUCTORS) continue
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(code, openParenIdx) ?: continue
            val afterParen = nextNonWhitespaceChar(code, closeParenIdx + 1)
            if (afterParen != '{' && afterParen != ';') continue
            val paramsText = code.substring(openParenIdx + 1, closeParenIdx).trim()
            val arity = countGlslArgs(paramsText, treatVoidAsZero = true)
            val arities = declaredFunctions.getOrPut(name) { LinkedHashSet() }
            val added = arities.add(arity)
            check(added || arity in arities)
            val nameStart = match.groups[1]?.range?.first ?: continue
            val tracked = declarationCallPositions.add(nameStart)
            check(tracked || nameStart in declarationCallPositions)
        }

        // 4. Scan all function call sites and verify declaration + argument count.
        for (match in CALL_SITE_REGEX.findAll(code)) {
            val nameGroup = match.groups[1] ?: continue
            val name = nameGroup.value
            val nameStart = nameGroup.range.first
            if (nameStart in declarationCallPositions) continue
            if (nameStart > 0 && code[nameStart - 1] == '.') continue
            if (name in GLSL_KEYWORDS || name in GLSL_TYPE_CONSTRUCTORS || name in GLSL_BUILTINS || name in functionMacros) {
                continue
            }
            val openParenIdx = match.range.last
            val closeParenIdx = findMatchingCloseParen(code, openParenIdx) ?: continue
            val argsText = code.substring(openParenIdx + 1, closeParenIdx).trim()
            val argCount = countGlslArgs(argsText, treatVoidAsZero = false)

            val declaredArities = declaredFunctions[name]
            if (declaredArities == null) {
                violations += "$label: call to undeclared function '$name(...)' with $argCount argument(s)"
            } else if (argCount !in declaredArities) {
                violations += "$label: call to '$name(...)' passed $argCount argument(s), expected one of $declaredArities"
            }
        }

        return violations
    }

    private fun findMatchingCloseParen(
        text: String,
        openParenIdx: Int,
    ): Int? {
        var depth = 0
        for (i in openParenIdx until text.length) {
            when (text[i]) {
                '(' -> depth++

                ')' -> {
                    depth--
                    if (depth == 0) return i
                }
            }
        }
        return null
    }

    private fun nextNonWhitespaceChar(
        text: String,
        startIdx: Int,
    ): Char? {
        for (i in startIdx until text.length) {
            val ch = text[i]
            if (!ch.isWhitespace()) return ch
        }
        return null
    }

    private fun countGlslArgs(
        argsText: String,
        treatVoidAsZero: Boolean,
    ): Int {
        if (argsText.isEmpty()) return 0
        if (treatVoidAsZero && argsText == "void") return 0
        var depth = 0
        var commas = 0
        for (ch in argsText) {
            when (ch) {
                '(', '[', '{' -> depth++
                ')', ']', '}' -> depth--
                ',' -> if (depth == 0) commas++
            }
        }
        return commas + 1
    }

    private fun findGlslangValidator(): String? {
        val pathEnv = System.getenv("PATH") ?: return null
        for (dir in pathEnv.split(File.pathSeparatorChar)) {
            if (dir.isBlank()) continue
            val candidate = File(dir, "glslangValidator")
            if (candidate.isFile && candidate.canExecute()) {
                return candidate.absolutePath
            }
        }
        return null
    }

    private fun sha256(pair: GlesShaderPair): String {
        val md = MessageDigest.getInstance("SHA-256")
        md.update(pair.glslVersionLabel.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(pair.vertexSource.toByteArray(Charsets.UTF_8))
        md.update(0)
        md.update(pair.fragmentSource.toByteArray(Charsets.UTF_8))
        return md.digest().toHexString()
    }

    private companion object {
        val GLSL_COMMENT_REGEX = Regex("""//[^\n]*|/\*[\s\S]*?\*/""")
        val ES3_VERSION_REGEX = Regex("""(?m)^\s*#version\s+300\s+es\b""")
        val SAMPLER_CUBE_PRECISION_REGEX = Regex("""^precision\s+(?:lowp|mediump|highp)\s+samplerCube\s*;""")
        val UNIFORM_SAMPLER_CUBE_REGEX = Regex("""\buniform\s+(?:(lowp|mediump|highp)\s+)?samplerCube\s+(\w+)\b""")
        val FUNC_MACRO_REGEX = Regex("""^#\s*define\s+(\w+)\s*\(""")
        val FUNC_DECL_REGEX = Regex(
            """(?<![.\w])(?:(?:lowp|mediump|highp)\s+)?(?:void|bool|int|uint|float|vec[234]|ivec[234]|uvec[234]|bvec[234]|mat[234](?:x[234])?)\s+(\w+)\s*\(""",
        )
        val CALL_SITE_REGEX = Regex("""(?<!\w)(\w+)\s*\(""")

        val GLSL_KEYWORDS = setOf(
            "if",
            "for",
            "while",
            "switch",
            "return",
            "layout",
            "defined",
        )

        val GLSL_TYPE_CONSTRUCTORS = setOf(
            "bool",
            "int",
            "uint",
            "float",
            "vec2",
            "vec3",
            "vec4",
            "ivec2",
            "ivec3",
            "ivec4",
            "uvec2",
            "uvec3",
            "uvec4",
            "bvec2",
            "bvec3",
            "bvec4",
            "mat2",
            "mat3",
            "mat4",
            "mat2x2",
            "mat2x3",
            "mat2x4",
            "mat3x2",
            "mat3x3",
            "mat3x4",
            "mat4x2",
            "mat4x3",
            "mat4x4",
        )

        val GLSL_BUILTINS = setOf(
            // Angle & trigonometry
            "radians",
            "degrees",
            "sin",
            "cos",
            "tan",
            "asin",
            "acos",
            "atan",
            "sinh",
            "cosh",
            "tanh",
            "asinh",
            "acosh",
            "atanh",
            // Exponential
            "pow",
            "exp",
            "log",
            "exp2",
            "log2",
            "sqrt",
            "inversesqrt",
            // Common
            "abs",
            "sign",
            "floor",
            "trunc",
            "round",
            "roundEven",
            "ceil",
            "fract",
            "mod",
            "modf",
            "min",
            "max",
            "clamp",
            "mix",
            "step",
            "smoothstep",
            "isnan",
            "isinf",
            "floatBitsToInt",
            "floatBitsToUint",
            "intBitsToFloat",
            "uintBitsToFloat",
            // Geometric
            "length",
            "distance",
            "dot",
            "cross",
            "normalize",
            "faceforward",
            "reflect",
            "refract",
            // Matrix
            "matrixCompMult",
            "outerProduct",
            "transpose",
            "determinant",
            "inverse",
            // Vector relational
            "lessThan",
            "lessThanEqual",
            "greaterThan",
            "greaterThanEqual",
            "equal",
            "notEqual",
            "any",
            "all",
            "not",
            // Texture lookup (ES 1.00 & ES 3.00)
            "texture2D",
            "texture2DProj",
            "texture2DLod",
            "texture2DProjLod",
            "textureCube",
            "textureCubeLod",
            "texture",
            "textureProj",
            "textureLod",
            "textureOffset",
            "texelFetch",
            "texelFetchOffset",
            "textureProjOffset",
            "textureLodOffset",
            "textureProjLod",
            "textureProjLodOffset",
            "textureGrad",
            "textureGradOffset",
            "textureProjGrad",
            "textureProjGradOffset",
            "textureSize",
            // Fragment derivatives
            "dFdx",
            "dFdy",
            "fwidth",
            // Floating-point pack/unpack
            "packSnorm2x16",
            "unpackSnorm2x16",
            "packUnorm2x16",
            "unpackUnorm2x16",
            "packHalf2x16",
            "unpackHalf2x16",
        )

        val EXPECTED_STANDARD_DIGESTS: Map<Triple<GlesShaderProgramId, Boolean, GlesShaderProfile>, String> =
            mapOf(
                Triple(GlesShaderProgramId.SKY, false, GlesShaderProfile.STANDARD) to
                    "ee049619c0a338a5662c4f0437fdeaea16d40cd5d7c62f92dc0e8d0206530791",
                Triple(GlesShaderProgramId.SKY, false, GlesShaderProfile.CONSTRAINED) to
                    "ee049619c0a338a5662c4f0437fdeaea16d40cd5d7c62f92dc0e8d0206530791",
                Triple(GlesShaderProgramId.SKY, true, GlesShaderProfile.STANDARD) to
                    "814451e8d4bfdd262224c84f9f87fc39f1f05e972ae3ac89766cbb893ab42968",
                Triple(GlesShaderProgramId.SKY, true, GlesShaderProfile.CONSTRAINED) to
                    "814451e8d4bfdd262224c84f9f87fc39f1f05e972ae3ac89766cbb893ab42968",
                Triple(GlesShaderProgramId.SKY_CLOUDS, false, GlesShaderProfile.STANDARD) to
                    "2f9344d56d446c922d7be097b9e404186b543d434502fafe9cc1fea6f322b9df",
                Triple(GlesShaderProgramId.SKY_CLOUDS, false, GlesShaderProfile.CONSTRAINED) to
                    "2f9344d56d446c922d7be097b9e404186b543d434502fafe9cc1fea6f322b9df",
                Triple(GlesShaderProgramId.SKY_CLOUDS, true, GlesShaderProfile.STANDARD) to
                    "f174286f8a88563251a2dcfbabd816713851311ce1caa469692e27211cae95a2",
                Triple(GlesShaderProgramId.SKY_CLOUDS, true, GlesShaderProfile.CONSTRAINED) to
                    "4d47b989e886d4b4432f95189b367fd9cc709414b3a283b9de7db7c88fa53351",
                Triple(GlesShaderProgramId.TERRAIN, false, GlesShaderProfile.STANDARD) to
                    "0968f8d0bf40c62820adc343493cc2169b18f8fba8666c35182c9dc8822092b6",
                Triple(GlesShaderProgramId.TERRAIN, false, GlesShaderProfile.CONSTRAINED) to
                    "0968f8d0bf40c62820adc343493cc2169b18f8fba8666c35182c9dc8822092b6",
                Triple(GlesShaderProgramId.TERRAIN, true, GlesShaderProfile.STANDARD) to
                    "b443864a2f4bbbfdf67d6b9615e15d0d50d0e39d36b3ac4681bf7089c5fb7425",
                Triple(GlesShaderProgramId.TERRAIN, true, GlesShaderProfile.CONSTRAINED) to
                    "b443864a2f4bbbfdf67d6b9615e15d0d50d0e39d36b3ac4681bf7089c5fb7425",
                Triple(GlesShaderProgramId.PRIM_LIT, false, GlesShaderProfile.STANDARD) to
                    "f478c2cc30ee4b074c91ef861a551202584dd030b86f72aabad12eb9d2c34c97",
                Triple(GlesShaderProgramId.PRIM_LIT, false, GlesShaderProfile.CONSTRAINED) to
                    "f478c2cc30ee4b074c91ef861a551202584dd030b86f72aabad12eb9d2c34c97",
                Triple(GlesShaderProgramId.PRIM_LIT, true, GlesShaderProfile.STANDARD) to
                    "2b66ba427490dfe38a8d853171a697f5c0e0358078c0b5293f1c16ae6c270f04",
                Triple(GlesShaderProgramId.PRIM_LIT, true, GlesShaderProfile.CONSTRAINED) to
                    "f232364d24b82c204a2633d09040d1988715be315bc43b5a1df8359813f730dd",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, false, GlesShaderProfile.STANDARD) to
                    "f478c2cc30ee4b074c91ef861a551202584dd030b86f72aabad12eb9d2c34c97",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, false, GlesShaderProfile.CONSTRAINED) to
                    "f478c2cc30ee4b074c91ef861a551202584dd030b86f72aabad12eb9d2c34c97",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, true, GlesShaderProfile.STANDARD) to
                    "b4bbedfc46135fabcecb9adc24b0317c0359999722749402dbe8c9a0a9bfa735",
                Triple(GlesShaderProgramId.PRIM_LIT_EXT, true, GlesShaderProfile.CONSTRAINED) to
                    "f232364d24b82c204a2633d09040d1988715be315bc43b5a1df8359813f730dd",
                Triple(GlesShaderProgramId.PRIM_UNLIT, false, GlesShaderProfile.STANDARD) to
                    "cb8aacec3585cfd91d04b3c79462be8dcb987562829aff17de75e8b3fa364f97",
                Triple(GlesShaderProgramId.PRIM_UNLIT, false, GlesShaderProfile.CONSTRAINED) to
                    "cb8aacec3585cfd91d04b3c79462be8dcb987562829aff17de75e8b3fa364f97",
                Triple(GlesShaderProgramId.PRIM_UNLIT, true, GlesShaderProfile.STANDARD) to
                    "71fc64bcc5d9efd12a4c2bd6191a3657ddbdaab882bedae587f51900c252d2ad",
                Triple(GlesShaderProgramId.PRIM_UNLIT, true, GlesShaderProfile.CONSTRAINED) to
                    "3aaa809614530f9be1d465ec5573ef95224067c0414d2251147bae4131122eeb",
                Triple(GlesShaderProgramId.RIGGED_MESH, false, GlesShaderProfile.STANDARD) to
                    "dc38eaf84c1e68a1979619e1b883661475b95ed884881638fca7fc03dacb1ae4",
                Triple(GlesShaderProgramId.RIGGED_MESH, false, GlesShaderProfile.CONSTRAINED) to
                    "dc38eaf84c1e68a1979619e1b883661475b95ed884881638fca7fc03dacb1ae4",
                Triple(GlesShaderProgramId.RIGGED_MESH, true, GlesShaderProfile.STANDARD) to
                    "20e3373b86c84d4888d4d53e61b74a101602477354897719f9684e169dc04644",
                Triple(GlesShaderProgramId.RIGGED_MESH, true, GlesShaderProfile.CONSTRAINED) to
                    "e708cef8baa60cfa27dbdbb45a466cf2ca5f47448361a1b6a154421864e56077",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, false, GlesShaderProfile.STANDARD) to
                    "dc38eaf84c1e68a1979619e1b883661475b95ed884881638fca7fc03dacb1ae4",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, false, GlesShaderProfile.CONSTRAINED) to
                    "dc38eaf84c1e68a1979619e1b883661475b95ed884881638fca7fc03dacb1ae4",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, true, GlesShaderProfile.STANDARD) to
                    "d8a1e4e258b62550ecd8bd5f789c33829796fa6d720023edb57a000f99562756",
                Triple(GlesShaderProgramId.RIGGED_MESH_EXT, true, GlesShaderProfile.CONSTRAINED) to
                    "e708cef8baa60cfa27dbdbb45a466cf2ca5f47448361a1b6a154421864e56077",
                Triple(GlesShaderProgramId.WATER, false, GlesShaderProfile.STANDARD) to
                    "a06c76b179f22e94c2e5d14e1dd7d92ce6cba183b11bf6b431f4ee80624e97e0",
                Triple(GlesShaderProgramId.WATER, false, GlesShaderProfile.CONSTRAINED) to
                    "a06c76b179f22e94c2e5d14e1dd7d92ce6cba183b11bf6b431f4ee80624e97e0",
                Triple(GlesShaderProgramId.WATER, true, GlesShaderProfile.STANDARD) to
                    "72502cf5abbab7886d9110d8ed10b31b7f2b0f93e7c56aaaca23c0602fbda84f",
                Triple(GlesShaderProgramId.WATER, true, GlesShaderProfile.CONSTRAINED) to
                    "72502cf5abbab7886d9110d8ed10b31b7f2b0f93e7c56aaaca23c0602fbda84f",
                Triple(GlesShaderProgramId.PARTICLE, false, GlesShaderProfile.STANDARD) to
                    "8c81662232a4fc9cec3e7635c725cae8c15860b18661e98c4be114e1d4797977",
                Triple(GlesShaderProgramId.PARTICLE, false, GlesShaderProfile.CONSTRAINED) to
                    "8c81662232a4fc9cec3e7635c725cae8c15860b18661e98c4be114e1d4797977",
                Triple(GlesShaderProgramId.PARTICLE, true, GlesShaderProfile.STANDARD) to
                    "d2ed155ff74126bc5313218a70ea48024f7f79c8e4b5733815f064b9b1974c72",
                Triple(GlesShaderProgramId.PARTICLE, true, GlesShaderProfile.CONSTRAINED) to
                    "159e20e79b5b23b246b789fbab5815402689e1f0d25e0bd62ca125479451c819",
                Triple(GlesShaderProgramId.HUD, false, GlesShaderProfile.STANDARD) to
                    "91a4567ee77200934ca706c069ecd6447ab4c9c8882bd31b9e530e38df252875",
                Triple(GlesShaderProgramId.HUD, false, GlesShaderProfile.CONSTRAINED) to
                    "91a4567ee77200934ca706c069ecd6447ab4c9c8882bd31b9e530e38df252875",
                Triple(GlesShaderProgramId.HUD, true, GlesShaderProfile.STANDARD) to
                    "38fe494948de62df9f4883c296c923eefed71aa91de2b125e3e6e28580439c4f",
                Triple(GlesShaderProgramId.HUD, true, GlesShaderProfile.CONSTRAINED) to
                    "38fe494948de62df9f4883c296c923eefed71aa91de2b125e3e6e28580439c4f",
                Triple(GlesShaderProgramId.GOD_RAYS, false, GlesShaderProfile.STANDARD) to
                    "b422411125397bdb633d9d30ddf287e56fcfd12a709ebe57530ee10559d8bf23",
                Triple(GlesShaderProgramId.GOD_RAYS, false, GlesShaderProfile.CONSTRAINED) to
                    "b422411125397bdb633d9d30ddf287e56fcfd12a709ebe57530ee10559d8bf23",
                Triple(GlesShaderProgramId.GOD_RAYS, true, GlesShaderProfile.STANDARD) to
                    "ed21d03651ec60d0d391b5abcaaae8679bc63ff47b47d3aa651f3e03cffc5011",
                Triple(GlesShaderProgramId.GOD_RAYS, true, GlesShaderProfile.CONSTRAINED) to
                    "ed21d03651ec60d0d391b5abcaaae8679bc63ff47b47d3aa651f3e03cffc5011",
                Triple(GlesShaderProgramId.POST_BLOOM, false, GlesShaderProfile.STANDARD) to
                    "0359386f18547f72518251e191fdc6f1e0e2a205dc8276c96468a4f95d33be7e",
                Triple(GlesShaderProgramId.POST_BLOOM, false, GlesShaderProfile.CONSTRAINED) to
                    "0359386f18547f72518251e191fdc6f1e0e2a205dc8276c96468a4f95d33be7e",
                Triple(GlesShaderProgramId.POST_BLOOM, true, GlesShaderProfile.STANDARD) to
                    "4ea35c893a58b18e4e42282df93237198ccc3609059e0889ac4cdfac668ecc52",
                Triple(GlesShaderProgramId.POST_BLOOM, true, GlesShaderProfile.CONSTRAINED) to
                    "4ea35c893a58b18e4e42282df93237198ccc3609059e0889ac4cdfac668ecc52",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, false, GlesShaderProfile.STANDARD) to
                    "950aa375901fb3904e825db84763847a3ed93988d31ec87cf275f032beb257b1",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, false, GlesShaderProfile.CONSTRAINED) to
                    "950aa375901fb3904e825db84763847a3ed93988d31ec87cf275f032beb257b1",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, true, GlesShaderProfile.STANDARD) to
                    "64e003e31bfeb2b35f056de1208fa9aae1e8470c65b10b932a6192b98dc90031",
                Triple(GlesShaderProgramId.SHADOW_DEPTH, true, GlesShaderProfile.CONSTRAINED) to
                    "64e003e31bfeb2b35f056de1208fa9aae1e8470c65b10b932a6192b98dc90031",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, false, GlesShaderProfile.STANDARD) to
                    "8ca1a1572757239fbba02566a8419d946e3c08f7e52b2c7f9c3a291435262f26",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, false, GlesShaderProfile.CONSTRAINED) to
                    "8ca1a1572757239fbba02566a8419d946e3c08f7e52b2c7f9c3a291435262f26",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, true, GlesShaderProfile.STANDARD) to
                    "fcfe27ac8ba73f794c746b187837e30a456c120415af1f8360f38ac068afbce1",
                Triple(GlesShaderProgramId.SHADOW_RIGGED, true, GlesShaderProfile.CONSTRAINED) to
                    "fcfe27ac8ba73f794c746b187837e30a456c120415af1f8360f38ac068afbce1",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, false, GlesShaderProfile.STANDARD) to
                    "9eaaa4fb49c863f004d42958787a807de7494eb63b92726fa30b704ccde7863d",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, false, GlesShaderProfile.CONSTRAINED) to
                    "9eaaa4fb49c863f004d42958787a807de7494eb63b92726fa30b704ccde7863d",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, true, GlesShaderProfile.STANDARD) to
                    "3409493e8973aab1a244221cc4b6ddc8c1584a5003573de1ef609bd42c4d028b",
                Triple(GlesShaderProgramId.SHADOW_DEPTH_MASKED, true, GlesShaderProfile.CONSTRAINED) to
                    "3409493e8973aab1a244221cc4b6ddc8c1584a5003573de1ef609bd42c4d028b",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, false, GlesShaderProfile.STANDARD) to
                    "b7fe0fc460e09d0f8289c59b636d44032228769d7142c3536379fcf4664a75d7",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, false, GlesShaderProfile.CONSTRAINED) to
                    "b7fe0fc460e09d0f8289c59b636d44032228769d7142c3536379fcf4664a75d7",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, true, GlesShaderProfile.STANDARD) to
                    "f71cdeb28124f731b35ec2551f6bbbe1fc9471ff571bc5b5efc791af18c9b367",
                Triple(GlesShaderProgramId.SHADOW_RIGGED_MASKED, true, GlesShaderProfile.CONSTRAINED) to
                    "f71cdeb28124f731b35ec2551f6bbbe1fc9471ff571bc5b5efc791af18c9b367",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, false, GlesShaderProfile.STANDARD) to
                    "f1af7669ea9b2b70099da1578968211d5d033532acb348ca2709fa037b0a90ef",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, false, GlesShaderProfile.CONSTRAINED) to
                    "f1af7669ea9b2b70099da1578968211d5d033532acb348ca2709fa037b0a90ef",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, true, GlesShaderProfile.STANDARD) to
                    "0975161a235a2dd73b4b8b22e58504ddafdfe926ba4d25def8acf30b9eeee7f0",
                Triple(GlesShaderProgramId.WEATHER_PRECIP, true, GlesShaderProfile.CONSTRAINED) to
                    "0975161a235a2dd73b4b8b22e58504ddafdfe926ba4d25def8acf30b9eeee7f0",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, false, GlesShaderProfile.STANDARD) to
                    "f23e8a4062447c68c3f94c5b5f250fe550faecb400ab8c3167a571f05f3a5d3c",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, false, GlesShaderProfile.CONSTRAINED) to
                    "f23e8a4062447c68c3f94c5b5f250fe550faecb400ab8c3167a571f05f3a5d3c",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, true, GlesShaderProfile.STANDARD) to
                    "a96a269440b31fd11bbc30137d5caee2183a04e344267275008bc51161ad4d3e",
                Triple(GlesShaderProgramId.AVATAR_SILHOUETTE, true, GlesShaderProfile.CONSTRAINED) to
                    "a96a269440b31fd11bbc30137d5caee2183a04e344267275008bc51161ad4d3e",
            )

        val EXPECTED_INSTANCED_DIGESTS: Map<Pair<GlesShaderProgramId, GlesShaderProfile>, String> =
            mapOf(
                (GlesShaderProgramId.PRIM_LIT to GlesShaderProfile.STANDARD) to
                    "f8461cc58d902f71a704c5ba8fce43ce918e8faef63e25790c9c4199846fa9a6",
                (GlesShaderProgramId.PRIM_LIT to GlesShaderProfile.CONSTRAINED) to
                    "4f4eec1b9e8f3ec67550078b0b8cf98e90e76494f7d8b6b873dddf29f09cb9f6",
                (GlesShaderProgramId.PRIM_LIT_EXT to GlesShaderProfile.STANDARD) to
                    "0e5bd6fab3a304456c21e09054483e9b6197ec8850cc24ab8e0daa54d320d9d6",
                (GlesShaderProgramId.PRIM_LIT_EXT to GlesShaderProfile.CONSTRAINED) to
                    "4f4eec1b9e8f3ec67550078b0b8cf98e90e76494f7d8b6b873dddf29f09cb9f6",
                (GlesShaderProgramId.PRIM_UNLIT to GlesShaderProfile.STANDARD) to
                    "5efada62b78b295c3c291e82c701efe367b7aaf365bb9d7de7dcdf1c4fea298c",
                (GlesShaderProgramId.PRIM_UNLIT to GlesShaderProfile.CONSTRAINED) to
                    "16688a5e3590197bf070614ba4542a435cc2148a0e4aa86cf7c64e26dd8f5192",
                (GlesShaderProgramId.SHADOW_DEPTH to GlesShaderProfile.STANDARD) to
                    "e376c87e842c60ee77a328dddd6824c68b87e2f9703be771f9616fcdb473a0e3",
                (GlesShaderProgramId.SHADOW_DEPTH to GlesShaderProfile.CONSTRAINED) to
                    "e376c87e842c60ee77a328dddd6824c68b87e2f9703be771f9616fcdb473a0e3",
                (GlesShaderProgramId.SHADOW_DEPTH_MASKED to GlesShaderProfile.STANDARD) to
                    "4941906b4edc268a60d06485de55efca3d41eb94c6f84e0f02447145e368c17e",
                (GlesShaderProgramId.SHADOW_DEPTH_MASKED to GlesShaderProfile.CONSTRAINED) to
                    "4941906b4edc268a60d06485de55efca3d41eb94c6f84e0f02447145e368c17e",
            )
    }
}
