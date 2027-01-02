package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * TE glow as an emissive additive in the lit materials (design §6, E-5
 * emissive-alpha + PASS_GLOW; session 258). All three unified lit materials
 * (`prim_lit.mat`, `prim_lit_mask.mat`, and `prim_lit_blend.mat`) declare
 * `uGlow` and add `c.rgb * materialParams.uGlow` into `material.emissive` so
 * glowing opaque, masked, and blended faces preserve lit PBR shading while
 * triggering Filament bloom.
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class GlowFaceMaterialTest {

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

    private fun mat(name: String): String {
        val dir = materialsDir()
        val f = File(dir, name)
        assertTrue("$name missing under $dir", f.isFile)
        return MatFileParser.expandIncludes(f.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    private val litMaterials
        get() = listOf(
            "prim_lit.mat" to mat("prim_lit.mat"),
            "prim_lit_mask.mat" to mat("prim_lit_mask.mat"),
            "prim_lit_blend.mat" to mat("prim_lit_blend.mat"),
            "prim_lit_blend_2pass.mat" to mat("prim_lit_blend_2pass.mat"),
        )

    @Test fun glowParameterDeclaredInAllLitMaterials() {
        for ((name, src) in litMaterials) {
            assertTrue("$name: uGlow parameter", src.contains("{ type : float,  name : uGlow }"))
        }
    }

    @Test fun glowAdditiveFeedsEmissiveInAllLitMaterials() {
        // The face colour times the TE glow, added to the resolved emissive
        // (factor × map) before it is assigned to material.emissive.
        // Transparent blend materials premultiply glTF emissive and TE glow by
        // alpha for Filament transparent blending.
        for ((name, src) in litMaterials) {
            val isBlend = name == "prim_lit_blend.mat" || name == "prim_lit_blend_2pass.mat"
            val expectedLine = if (isBlend) {
                "emissive += c.rgb * c.a * materialParams.uGlow;"
            } else {
                "emissive += c.rgb * materialParams.uGlow;"
            }
            assertTrue("$name: glow additive", src.contains(expectedLine))
            val additive = src.indexOf(expectedLine)
            val assignment = src.indexOf("material.emissive = vec4(emissive, 1.0);")
            assertTrue("$name: additive precedes the emissive assignment", additive in 0 until assignment)
            if (isBlend) {
                val gltfEmissiveEnd = src.indexOf("emissive *= emissiveTex;")
                val premultiply = src.indexOf("emissive *= c.a;")
                assertTrue("$name: glTF emissive premultiplied by c.a after channel computation", premultiply > gltfEmissiveEnd && gltfEmissiveEnd >= 0)
                assertTrue("$name: glTF emissive premultiplied before TE glow additive", premultiply < additive)
            } else {
                assertTrue("$name: opaque/masked material must not premultiply emissive by c.a", !src.contains("emissive *= c.a;"))
            }
        }
    }

    @Test fun unlitMaterialsAddLinearEmissiveAndGlowBeforeLinearToSrgbAndPremultiply() {
        val unlitMaterials = listOf(
            "prim.mat" to mat("prim.mat"),
            "prim_mask.mat" to mat("prim_mask.mat"),
            "prim_blend.mat" to mat("prim_blend.mat"),
            "prim_blend_2pass.mat" to mat("prim_blend_2pass.mat"),
        )
        for ((name, src) in unlitMaterials) {
            val khrIdx = src.indexOf("vec2 euv = khrUv(uv, materialParams.uKhrEmissiveXform, materialParams.uKhrEmissiveRotation);")
            val sampleIdx = src.indexOf("vec3 emissiveTex = texture(materialParams_uEmissiveMap, euv).rgb;")
            val srgbIdx = src.indexOf("emissiveTex = srgbToLinear(emissiveTex);")
            val finalIdx = src.indexOf("vec3 finalColor = c.rgb * light + c.rgb * materialParams.uGlow + emissive;")
            val toSrgbIdx = src.indexOf("linearToSrgb(", startIndex = finalIdx.coerceAtLeast(0))
            val baseColorIdx = src.indexOf("material.baseColor =", startIndex = finalIdx.coerceAtLeast(0))

            assertTrue("$name: must transform emissive UV with khrUv", khrIdx >= 0)
            assertTrue("$name: must sample uEmissiveMap after khrUv", sampleIdx > khrIdx)
            assertTrue("$name: must decode sRGB emissiveTex when uUseEmissiveMap > 1.5", srgbIdx > sampleIdx)
            assertTrue("$name: must add linear uGlow and emissive to finalColor", finalIdx > srgbIdx)
            assertTrue("$name: finalColor must precede linearToSrgb", toSrgbIdx > finalIdx)
            assertTrue("$name: linearToSrgb must precede material.baseColor assignment", baseColorIdx > toSrgbIdx)
            if (name.startsWith("prim_blend")) {
                val premultIdx = src.indexOf("material.baseColor = vec4(outColor * c.a, c.a);")
                assertTrue("$name: must premultiply alpha after linearToSrgb", premultIdx > toSrgbIdx)
            }
        }
    }

    @Test fun unlitAndLitUvRotationHelpersAvoidFragmentTrigAndUseFloat2Defaults() {
        val helpersSrc = File(File(materialsDir(), "include"), "pbr_lit_helpers.glsl").readText()
        val helpersCode = helpersSrc.lineSequence()
            .map { line -> line.substringBefore("//") }
            .joinToString("\n")
        assertTrue(
            "pbr_lit_helpers.glsl must not call cos() or sin() per fragment",
            !Regex("""\b(?:cos|sin)\s*\(""").containsMatchIn(helpersCode),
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
        val rotationParamRegex = Regex("""\{\s*type\s*:\s*([^,\s]+)\s*,\s*name\s*:\s*(u(?:Khr[A-Za-z]*)?Rotation)\b([^}]*)\}""")
        for (name in listOf(
            "prim.mat",
            "prim_instanced.mat",
            "prim_mask.mat",
            "prim_mask_instanced.mat",
            "prim_blend.mat",
            "prim_blend_2pass.mat",
            "prim_mirror.mat",
            "prim_lit.mat",
            "prim_lit_ext.mat",
            "prim_lit_refract.mat",
        )) {
            val src = mat(name)
            val matches = rotationParamRegex.findAll(src).toList()
            assertTrue("$name must declare uRotation", matches.any { it.groupValues[2] == "uRotation" })
            for (match in matches) {
                assertTrue("$name: ${match.groupValues[2]} must be float2", match.groupValues[1] == "float2")
                assertTrue(
                    "$name: ${match.groupValues[2]} must default to [1.0, 0.0]",
                    Regex("""default\s*:\s*\[\s*1\.0\s*,\s*0\.0\s*]""").containsMatchIn(match.groupValues[3]),
                )
            }
        }
    }
}
