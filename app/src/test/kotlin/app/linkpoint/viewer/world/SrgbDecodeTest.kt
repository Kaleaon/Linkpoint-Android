package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The sRGB→linear decode of the PBR texture channels (design §6, sRGB bullet;
 * session 194). The mapping lives entirely in the two lit materials' fragment
 * shaders, so this pins the shader source itself (same pattern as
 * OcclusionTest):
 *
 * - the viewer uploads every PBR texture LINEAR — `LLViewerFetchedTexture`
 *   never sets an sRGB format (`llviewertexture.cpp` at pinned commit
 *   cf58687 contains no sRGB at all; the only `GL_SRGB8_ALPHA8` caller in
 *   the repo is environment cubemaps, `llcubemap.cpp:82-85`) — and decodes
 *   in the shader (`pbropaqueF.glsl:72-73` base colour, `:103-104`
 *   emissive), so the trunk must NOT use a Filament SRGB8_ALPHA8 upload
 *   (that would decode twice);
 * - base-colour RGB is decoded after sampling, before the face-colour
 *   multiply; alpha is NOT decoded (the viewer's discard tests
 *   `basecolor.a` after the RGB-only decode, `:75-77`);
 * - emissive RGB is decoded after sampling, before the factor multiply;
 * - normal and metallic-roughness samples are NEVER decoded (the viewer
 *   samples them as-is, `:85`, `:98-101`);
 * - the decode is the standard sRGB EOTF (`srgbF.glsl:26-42`: /12.92 below
 *   0.04045, pow((c+0.055)/1.055, 2.4) above).
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class SrgbDecodeTest {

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

    private fun litMats(): List<Pair<String, String>> = listOf("prim_lit.mat", "prim_lit_mask.mat", "prim_lit_blend.mat").map { it to mat(it) }

    @Test
    fun decodeHelperUsesTheStandardSrgbEotf() {
        for ((name, src) in litMats()) {
            assertTrue("$name: srgbToLinear helper must be defined", src.contains("vec3 srgbToLinear(vec3 c)"))
            assertEquals("$name: helper must be defined exactly once", 1, src.split("vec3 srgbToLinear(vec3 c)").size - 1)
            assertTrue("$name: low-range threshold 0.04045", src.contains("0.04045"))
            assertTrue("$name: low-range divisor 12.92", src.contains("12.92"))
            assertTrue("$name: high-range offset 0.055 / 1.055", src.contains("0.055") && src.contains("1.055"))
            assertTrue("$name: high-range exponent 2.4", src.contains("2.4"))
        }
    }

    @Test
    fun baseColourRgbIsDecodedAndAlphaIsNot() {
        for ((name, src) in litMats()) {
            assertTrue(
                "$name: base-colour RGB must be decoded after sampling",
                src.contains("tex.rgb = srgbToLinear(tex.rgb);"),
            )
            // No decode may ever touch alpha: the viewer's discard tests
            // basecolor.a after an RGB-only decode.
            assertFalse(
                "$name: alpha must never be decoded",
                src.contains("srgbToLinear(tex.a)") || src.contains("srgbToLinear(base.a") ||
                    src.contains("tex.a = srgbToLinear"),
            )
            // The decode must happen before the face-colour multiply (the
            // viewer decodes, then multiplies by vertex colour).
            val decodeAt = src.indexOf("tex.rgb = srgbToLinear(tex.rgb);")
            val multiplyAt = src.indexOf("vec4 c = base * materialParams.uColor;")
            assertTrue("$name: decode must precede the colour multiply", decodeAt in 1..<multiplyAt)
        }
    }

    @Test
    fun emissiveRgbIsDecoded() {
        for ((name, src) in litMats()) {
            assertTrue(
                "$name: emissive RGB must be decoded after sampling",
                src.contains("emissive *= srgbToLinear(texture(materialParams_uEmissiveMap, euv).rgb);"),
            )
        }
    }

    @Test
    fun normalAndMetallicRoughnessAreNeverDecoded() {
        for ((name, src) in litMats()) {
            for (line in src.lines()) {
                if (line.contains("uNormalMap") && line.contains("texture(")) {
                    assertFalse("$name: normal sample must not be decoded: $line", line.contains("srgbToLinear"))
                }
                if (line.contains("uMetallicRoughnessMap") && line.contains("texture(")) {
                    assertFalse("$name: MR sample must not be decoded: $line", line.contains("srgbToLinear"))
                }
            }
        }
    }

    @Test
    fun noSrgbTextureFormatIsUsed() {
        // Pinned: the viewer never uploads a PBR texture as sRGB, so the
        // trunk must not either — a Filament SRGB8_ALPHA8 upload would decode
        // base colour / emissive a second time on top of the shader decode.
        // A .mat file has no mechanism to select a texture format (formats
        // are chosen in Kotlin at upload), so the pin is that any SRGB8
        // mention here is confined to the explanatory comment, never code.
        for ((name, src) in litMats()) {
            for (line in src.lines()) {
                if (line.contains("SRGB8")) {
                    assertTrue(
                        "$name: SRGB8 may only appear in a comment, never code: $line",
                        line.trimStart().startsWith("//"),
                    )
                }
            }
        }
    }
}
