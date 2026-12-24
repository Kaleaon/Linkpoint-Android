package app.linkpoint.viewer.world.gles

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlesShaderCatalogTestFixturesTest {
    private data class ResolvedUniform(
        val type: String,
        val precision: String,
    )

    @Test
    fun `domain fixture groups partition every GlesShaderProgramId without overlap`() {
        val seen = HashSet<GlesShaderProgramId>()
        for (group in GlesShaderCatalogTestFixtures.fixtureGroups) {
            for (id in group.programIds) {
                assertTrue("Duplicate program ownership for $id", seen.add(id))
            }
        }
        assertEquals(GlesShaderProgramId.entries.toSet(), seen)
    }

    @Test
    fun `ES 3 opaque shaders emit layout location 0 color and location 1 material mask while ES 2 stays single-output`() {
        val opaqueMrtPrograms = listOf(
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.RIGGED_MESH,
        )
        for (id in opaqueMrtPrograms) {
            val es3Fs = GlesShaderCatalog.shaderPair(id, useEs3 = true).fragmentSource
            assertTrue(
                "$id ES 3.0 fragment shader must declare layout(location = 0) out vec4 fragColor",
                es3Fs.contains("layout(location = 0) out vec4 fragColor;"),
            )
            assertTrue(
                "$id ES 3.0 fragment shader must declare layout(location = 1) out vec2 fragMaterial",
                es3Fs.contains("layout(location = 1) out vec2 fragMaterial;"),
            )
            assertTrue(
                "$id ES 3.0 fragment shader must write (roughness, metallic) to fragMaterial",
                es3Fs.contains("fragMaterial = vec2("),
            )

            val es2Fs = GlesShaderCatalog.shaderPair(id, useEs3 = false).fragmentSource
            assertFalse(
                "$id ES 2.0 fragment shader must remain single-output without layout(location = 1)",
                es2Fs.contains("layout(location = 1)"),
            )
            assertFalse(
                "$id ES 2.0 fragment shader must not reference fragMaterial",
                es2Fs.contains("fragMaterial"),
            )
            assertTrue(
                "$id ES 2.0 fragment shader must write gl_FragColor",
                es2Fs.contains("gl_FragColor"),
            )
        }
    }

    @Test
    fun `facade resolves non-empty base uniforms and valid es3 uniforms for every program`() {
        for (id in GlesShaderProgramId.entries) {
            val base = GlesShaderCatalogTestFixtures.requiredUniforms(id)
            assertTrue("Expected non-empty base uniforms for $id", base.isNotEmpty())
            val es3 = GlesShaderCatalogTestFixtures.requiredEs3Uniforms(id)
            assertEquals("Duplicate ES3 uniforms for $id", es3.distinct(), es3)
        }
    }

    @Test
    fun `every ES 2 shader pair matches shared uniform precision with and without GL_FRAGMENT_PRECISION_HIGH`() {
        for (fragmentPrecisionHigh in listOf(true, false)) {
            val mode = if (fragmentPrecisionHigh) {
                "GL_FRAGMENT_PRECISION_HIGH defined"
            } else {
                "GL_FRAGMENT_PRECISION_HIGH undefined"
            }
            for (id in GlesShaderProgramId.entries) {
                val pair = GlesShaderCatalog.shaderPair(id, useEs3 = false)
                val vsPreprocessed = preprocessEs2Glsl(pair.vertexSource, fragmentPrecisionHigh)
                val fsPreprocessed = preprocessEs2Glsl(pair.fragmentSource, fragmentPrecisionHigh)

                assertFalse(
                    "$id ($mode) vertex shader left unexpanded HIGHP macro",
                    UNRESOLVED_HIGHP_REGEX.containsMatchIn(vsPreprocessed),
                )
                assertFalse(
                    "$id ($mode) fragment shader left unexpanded HIGHP macro",
                    UNRESOLVED_HIGHP_REGEX.containsMatchIn(fsPreprocessed),
                )

                val vsUniforms = parseUniforms(vsPreprocessed, isVertex = true)
                val fsUniforms = parseUniforms(fsPreprocessed, isVertex = false)

                val sharedNames = vsUniforms.keys.intersect(fsUniforms.keys)
                for (name in sharedNames) {
                    val vs = vsUniforms.getValue(name)
                    val fs = fsUniforms.getValue(name)
                    assertEquals(
                        "$id ($mode) shared uniform '$name' type mismatch across stages",
                        vs.type,
                        fs.type,
                    )
                    assertEquals(
                        "$id ($mode) shared uniform '$name' precision mismatch across stages (VS=${vs.precision}, FS=${fs.precision})",
                        vs.precision,
                        fs.precision,
                    )
                }
            }
        }
    }

    private fun preprocessEs2Glsl(
        source: String,
        fragmentPrecisionHigh: Boolean,
    ): String {
        val withoutComments = GLSL_COMMENT_REGEX.replace(source, "")
        val definedMacros = LinkedHashMap<String, String>()
        if (fragmentPrecisionHigh) {
            definedMacros["GL_FRAGMENT_PRECISION_HIGH"] = "1"
        }
        val branchStack = ArrayDeque<Boolean>()
        val output = StringBuilder()

        for (rawLine in withoutComments.lines()) {
            val trimmed = rawLine.trim()
            when {
                trimmed.startsWith("#ifdef ") -> {
                    val macro = trimmed.removePrefix("#ifdef ").trim()
                    val parentActive = branchStack.lastOrNull() ?: true
                    branchStack.addLast(parentActive && macro in definedMacros)
                }

                trimmed.startsWith("#ifndef ") -> {
                    val macro = trimmed.removePrefix("#ifndef ").trim()
                    val parentActive = branchStack.lastOrNull() ?: true
                    branchStack.addLast(parentActive && macro !in definedMacros)
                }

                trimmed == "#else" -> {
                    val current = branchStack.removeLast()
                    val parentActive = branchStack.lastOrNull() ?: true
                    branchStack.addLast(parentActive && !current)
                }

                trimmed == "#endif" -> {
                    branchStack.removeLast()
                }

                trimmed.startsWith("#define ") -> {
                    if (branchStack.lastOrNull() ?: true) {
                        val rest = trimmed.removePrefix("#define ").trim()
                        val parts = rest.split(WHITESPACE_REGEX, limit = 2)
                        definedMacros[parts[0]] = parts.getOrElse(1) { "" }
                    }
                }

                trimmed.startsWith("#") -> {
                    // Ignore #version and other directives for uniform precision resolution.
                }

                else -> {
                    if (branchStack.lastOrNull() ?: true) {
                        var expanded = rawLine
                        for ((macro, replacement) in definedMacros) {
                            if (macro != "GL_FRAGMENT_PRECISION_HIGH") {
                                expanded = Regex("""\b${Regex.escape(macro)}\b""").replace(expanded, replacement)
                            }
                        }
                        output.appendLine(expanded)
                    }
                }
            }
        }
        return output.toString()
    }

    private fun parseUniforms(
        preprocessedGlsl: String,
        isVertex: Boolean,
    ): Map<String, ResolvedUniform> {
        // GLSL ES 1.00 section 4.5.3 default precision qualifiers.
        var defaultFloatPrecision: String? = if (isVertex) "highp" else null
        var defaultIntPrecision: String = if (isVertex) "highp" else "mediump"
        val uniforms = LinkedHashMap<String, ResolvedUniform>()

        for (rawLine in preprocessedGlsl.lines()) {
            val line = rawLine.trim()
            if (line.isEmpty()) continue

            val defaultMatch = DEFAULT_PRECISION_REGEX.matchEntire(line)
            if (defaultMatch != null) {
                val qual = defaultMatch.groupValues[1]
                when (defaultMatch.groupValues[2]) {
                    "float" -> defaultFloatPrecision = qual
                    "int" -> defaultIntPrecision = qual
                }
                continue
            }

            val uniformMatch = UNIFORM_DECL_REGEX.matchEntire(line)
            if (uniformMatch != null) {
                val explicitPrecision = uniformMatch.groupValues[1].ifEmpty { null }
                val type = uniformMatch.groupValues[2]
                val name = uniformMatch.groupValues[3]
                val resolvedPrecision = when {
                    type == "bool" || type.startsWith("bvec") -> "none"

                    explicitPrecision != null -> explicitPrecision

                    type == "float" || type.startsWith("vec") || type.startsWith("mat") -> {
                        requireNotNull(defaultFloatPrecision) {
                            "Uniform '$name' of type '$type' has no precision qualifier and no default float precision"
                        }
                    }

                    type == "int" || type.startsWith("ivec") -> defaultIntPrecision

                    type.startsWith("sampler") -> "lowp"

                    else -> error("Unhandled GLSL uniform type '$type' for '$name'")
                }
                uniforms[name] = ResolvedUniform(type = type, precision = resolvedPrecision)
            }
        }
        return uniforms
    }

    private companion object {
        val GLSL_COMMENT_REGEX = Regex("""//[^\n]*|/\*[\s\S]*?\*/""")
        val WHITESPACE_REGEX = Regex("""\s+""")
        val UNRESOLVED_HIGHP_REGEX = Regex("""\bHIGHP\b""")
        val DEFAULT_PRECISION_REGEX = Regex("""precision\s+(highp|mediump|lowp)\s+(float|int)\s*;""")
        val UNIFORM_DECL_REGEX = Regex(
            """uniform\s+(?:(highp|mediump|lowp)\s+)?(float|vec[234]|mat[234]|int|ivec[234]|bool|bvec[234]|sampler2D|samplerCube)\s+(\w+)(?:\s*\[[^\]]+])?\s*;""",
        )
    }
}
