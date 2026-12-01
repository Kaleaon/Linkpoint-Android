package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The unlit path deliberately does NOT decode sRGB (design §6, sRGB bullet;
 * session 198). The mapping lives entirely in the two unlit materials'
 * fragment shaders, so this pins the shader source itself (same pattern as
 * SrgbDecodeTest):
 *
 * - spec-capture (live-browser read, pinned official viewer cf58687):
 *   `simpleF.glsl` (`class1/objects/simpleF.glsl`) is a stub that only
 *   calls `default_lighting()`; the definition the simple program assembles
 *   is `lighting/lightAlphaMaskNonIndexedF.glsl:38-54` (program
 *   `gObjectAlphaMaskNoColorProgram`, `llviewershadermgr.cpp:3042-3053`):
 *   `texture(diffuseMap, vary_texcoord0.xy)` at `:40`, alpha-mask discard
 *   `:42-45`, `color *= vertex_color` at `:47`, `atmosLighting` `:49`,
 *   `scaleSoftClip` `:51` (identity — `windlight/gammaF.glsl:41-44`,
 *   deprecated), `frag_color = max(color, vec4(0))` at `:53` — no
 *   `srgb_to_linear` on the sample anywhere, and no gamma/linear conversion
 *   on the output. The other three `default_lighting()` definitions agree
 *   (`lightF.glsl:34-43`, `lightNonIndexedF.glsl:36-45`,
 *   `lightAlphaMaskF.glsl:36-51`); the only `srgb_to_linear` in the
 *   assembled simple program is inside `atmosLighting` on the atmospheric
 *   additive (`windlight/atmosphericsF.glsl:38`), not the texture;
 * - so the trunk's `prim.mat` / `prim_blend.mat` sample the diffuse texture
 *   as-is and multiply by the face colour, with no decode helper at all —
 *   the lit/unlit asymmetry is the viewer's own (PBR decodes in-shader,
 *   simple does not), and adding a decode here would double-decode nothing
 *   but would diverge from the viewer;
 * - the trunk's own lighting model (the 1/2.2 gamma on the light term
 *   only) is untouched by this rule.
 *
 * The one exception (session 247, E-4, water fog): `prim_blend.mat` defines
 * a `srgbToLinear` helper used ONLY on the water-fog colour
 * (`uWaterFogColor`) — the viewer linearises the fog colour itself
 * (`waterFogF.glsl:73`, `srgb_to_linear(kc.rgb)`), the same
 * atmospheric-additive decode the simple program already carries inside
 * `atmosFragLighting` (`atmosphericsF.glsl:38`). That is not a texture
 * decode, and `noSrgbDecodeHelperExists` pins it to exactly one definition
 * + one call on the fog colour. `prim.mat` keeps the un-narrowed rule.
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class UnlitSrgbTest {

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
        val f = File(materialsDir(), name)
        assertTrue("$name missing under ${materialsDir()}", f.isFile)
        return f.readText()
    }

    private fun unlitMats(): List<Pair<String, String>> =
        listOf("prim.mat", "prim_blend.mat").map { it to mat(it) }

    @Test
    fun noSrgbDecodeHelperExists() {
        // prim.mat: no decode anywhere (unchanged rule — there is no decode
        // to apply on the opaque unlit path, so no helper may exist even unused).
        assertFalse("prim.mat: unlit materials must not define srgbToLinear",
            mat("prim.mat").contains("srgbToLinear"))
        // prim_blend.mat: the ONE exception is the water-fog colour (design
        // §6, underwater bullet; session 247, E-4): the viewer linearises the
        // fog colour itself (`waterFogF.glsl:73`, `srgb_to_linear(kc.rgb)`) —
        // the same atmospheric-additive decode the simple program already
        // carries inside `atmosFragLighting` (`atmosphericsF.glsl:38`), not a
        // texture decode. The helper must be defined once and called ONLY on
        // `uWaterFogColor` — never on the diffuse sample or the face colour.
        val blend = mat("prim_blend.mat")
        val defCount = "vec3 srgbToLinear\\(vec3 c\\)".toRegex().findAll(blend).count()
        val fogCallCount = "srgbToLinear\\(materialParams\\.uWaterFogColor\\)".toRegex().findAll(blend).count()
        val allCount = "srgbToLinear\\(".toRegex().findAll(blend).count()
        assertEquals("prim_blend.mat: exactly one srgbToLinear definition", 1, defCount)
        assertEquals("prim_blend.mat: exactly one srgbToLinear call, on the fog colour", 1, fogCallCount)
        assertEquals("prim_blend.mat: srgbToLinear must appear only as that definition + that call",
            defCount + fogCallCount, allCount)
    }

    @Test
    fun diffuseSampleIsUsedAsIs() {
        for ((name, src) in unlitMats()) {
            assertTrue("$name: diffuse texture must be sampled directly",
                src.contains("vec4 tex = texture(materialParams_uTexture, uv);"))
            // The sample feeds the face-colour multiply with no transform in
            // between — the viewer's order is sample, then vertex colour.
            val sampleAt = src.indexOf("vec4 tex = texture(materialParams_uTexture, uv);")
            val multiplyAt = src.indexOf("vec4 c = base * materialParams.uColor;")
            assertTrue("$name: sample must precede the colour multiply", sampleAt in 1..<multiplyAt)
        }
    }

    @Test
    fun noSrgbTextureFormatIsUsed() {
        // The viewer never uploads a diffuse texture as sRGB on the simple
        // path either (llviewertexture.cpp contains no sRGB at all — session
        // 194), and there is no shader decode to pair one with, so the
        // trunk must not use a Filament SRGB8 upload here. A .mat file has
        // no mechanism to select a texture format, so the pin is that SRGB8
        // never appears in the unlit materials at all — not even in a comment.
        for ((name, src) in unlitMats()) {
            assertFalse("$name: SRGB8 must not appear in unlit materials", src.contains("SRGB8"))
        }
    }

    @Test
    fun lightTermGammaIsUntouched() {
        // The trunk's own lighting model — gamma-correcting the light term
        // only (pow 1/2.2 on ambient + directional, clamped to 1) — is
        // separate from the texture decode question and must stay exactly
        // as it is.
        for ((name, src) in unlitMats()) {
            assertTrue("$name: light-term gamma must be intact",
                src.contains("vec3(1.0 / 2.2)"))
            assertTrue("$name: fullbright must still bypass lighting",
                src.contains("mix(light, vec3(1.0), materialParams.uFullbright)"))
        }
    }
}
