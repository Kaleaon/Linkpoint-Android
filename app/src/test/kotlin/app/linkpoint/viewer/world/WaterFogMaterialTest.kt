package app.linkpoint.viewer.world

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Water fog — the underwater look for objects seen through water (design
 * §6, underwater bullet; session 247, all-effects audit E-4). The viewer
 * fogs objects ONLY in the alpha/blend passes (`waterFogF.glsl`,
 * `applySkyAndWaterFog` callers at cf58687: `fullbrightF.glsl:92` IS_ALPHA,
 * `materialF.glsl:419` BLEND, `alphaF.glsl:305`, `pbralphaF.glsl:214`,
 * `pbrmetallicroughnessF.glsl:318` ALPHA_BLEND) — never on the opaque lit
 * path, whose objects are fogged through the water surface's framebuffer
 * sample (`waterF.glsl:282-283`). So the trunk fogs `prim_blend.mat` (the
 * transparent unlit path) + `prim_lit_mask.mat` (the masked lit path) and
 * deliberately NOT `prim_lit.mat` (opaque) or `prim.mat` (opaque unlit;
 * masked-fullbright faces share it, a recorded gap).
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class WaterFogMaterialTest {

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

    private val blend get() = mat("prim_blend.mat")
    private val masked get() = mat("prim_lit_mask.mat")
    private val opaqueLit get() = mat("prim_lit.mat")
    private val opaqueUnlit get() = mat("prim.mat")

    // The NoClip core (waterFogF.glsl:40-73) — the same five lines in both
    // fogged materials; a changed constant moves a pinned value.
    private val noClipLines = listOf(
        "float t1 = -kd * pow(0.98, ks * e0);",
        "float t2 = kd + ks * es;",
        "float t3 = pow(0.98, t2 * l) - 1.0;",
        "float L = pow(min(t1 / t2 * t3, 1.0), 1.0 / 1.7);",
        "float D = pow(0.98, l * kd);",
    )

    @Test fun fogParametersDeclaredInBothFoggedMaterials() {
        for ((name, src) in listOf("prim_blend.mat" to blend, "prim_lit_mask.mat" to masked)) {
            assertTrue("$name: fog colour", src.contains("{ type : float3, name : uWaterFogColor }"))
            assertTrue("$name: density", src.contains("{ type : float,  name : uWaterFogDensity }"))
            assertTrue("$name: KS", src.contains("{ type : float,  name : uWaterFogKS }"))
            assertTrue("$name: height", src.contains("{ type : float,  name : uWaterHeight }"))
            assertTrue("$name: eye", src.contains("{ type : float3, name : uEyePos }"))
        }
    }

    @Test fun noClipCoreIdenticalInBothFoggedMaterials() {
        for (line in noClipLines) {
            assertTrue("prim_blend.mat: $line", blend.contains(line))
            assertTrue("prim_lit_mask.mat: $line", masked.contains(line))
        }
    }

    @Test fun planeGateAndEyeTermsInBothFoggedMaterials() {
        for ((name, src) in listOf("prim_blend.mat" to blend, "prim_lit_mask.mat" to masked)) {
            assertTrue("$name: plane gate", src.contains("fragPos.z > materialParams.uWaterHeight"))
            assertTrue("$name: es", src.contains("float es = -view.z;"))
            assertTrue("$name: e0", src.contains("float e0 = max(materialParams.uWaterHeight - eyePos.z, 0.0);"))
            assertTrue("$name: entry mix", src.contains("mix(eyePos + view * t, eyePos, step(eyePos.z, materialParams.uWaterHeight))"))
            assertTrue("$name: path clamp", src.contains("float l = max(depth, 0.1);"))
            assertTrue("$name: fog colour linearised", src.contains("srgbToLinear(materialParams.uWaterFogColor)"))
        }
    }

    @Test fun unlitFogUsesTheMaterialGammaPair() {
        // The unlit path is display-encoded end to end (the hand-rolled model
        // gamma-encodes with pow 1/2.2), so its fog linearises with pow 2.2
        // and re-encodes — a trunk adaptation, not the viewer's exact EOTF.
        // Filament unlit transparent blending uses premultiplied alpha
        // (GL_ONE, GL_ONE_MINUS_SRC_ALPHA), so RGB must be multiplied by c.a.
        assertTrue(blend.contains("depthWrite : false"))
        assertTrue(blend.contains("vec3 lin = pow(color, vec3(2.2));"))
        assertTrue(blend.contains("lin = lin * D + srgbToLinear(materialParams.uWaterFogColor) * L;"))
        assertTrue(blend.contains("return pow(lin, vec3(1.0 / 2.2));"))
        assertTrue(blend.contains("vec3 fogged = waterFog(finalColor, getWorldPosition());"))
        assertTrue(blend.contains("material.baseColor = vec4(fogged * c.a, c.a);"))
    }

    @Test fun transparentAndParticleMaterialsPremultiplyAlphaAndStaySyncedWithAssets() {
        val particle = mat("particle.mat")
        val particleAdd = mat("particle_add.mat")
        assertTrue("prim_blend.mat must disable depthWrite", blend.contains("depthWrite : false"))
        assertTrue("particle.mat must premultiply RGB by alpha", particle.contains("material.baseColor = vec4(c.rgb * c.a, c.a);"))
        assertTrue("particle_add.mat must weight additive RGB by alpha", particleAdd.contains("material.baseColor = vec4(c.rgb * c.a, c.a);"))

        val assetsMaterialsDir = listOf(
            File("src/main/assets/materials"),
            File("app/src/main/assets/materials"),
        ).firstOrNull { it.isDirectory }
        if (assetsMaterialsDir != null) {
            val canonicalMats = materialsDir().listFiles { f -> f.isFile && f.extension == "mat" }.orEmpty()
            assertTrue("Expected canonical .mat files under ${materialsDir()}", canonicalMats.isNotEmpty())
            for (matFile in canonicalMats) {
                val filamat = File(assetsMaterialsDir, "${matFile.nameWithoutExtension}.filamat")
                assertTrue(
                    "Precompiled ${filamat.name} must exist and be non-empty under $assetsMaterialsDir",
                    filamat.isFile && filamat.length() > 0L,
                )
            }
            val strayMats = assetsMaterialsDir.listFiles { f -> f.isFile && f.extension == "mat" }.orEmpty()
            assertTrue(
                "assets/materials must not carry duplicate .mat copies: ${strayMats.map { it.name }}",
                strayMats.isEmpty(),
            )
        }
    }

    @Test fun maskedFogIsAPostLightingHookOnTheLinearColour() {
        // The lit colour is linear pre-tone-mapping, so the viewer formula
        // applies verbatim — multiply by D, add the linear fog colour × L.
        assertTrue(masked.contains("void postLighting(inout vec4 color, vec2 uv) {"))
        assertTrue(masked.contains("color.rgb = color.rgb * D + srgbToLinear(materialParams.uWaterFogColor) * L;"))
    }

    @Test fun opaqueMaterialsCarryNoFogTerm() {
        // Viewer-faithful: the opaque lit path (materialF non-BLEND) and the
        // opaque unlit path never call applySkyAndWaterFog.
        for ((name, src) in listOf("prim_lit.mat" to opaqueLit, "prim.mat" to opaqueUnlit)) {
            assertFalse("$name: no fog colour param", src.contains("uWaterFogColor"))
            assertFalse("$name: no fog density param", src.contains("uWaterFogDensity"))
            assertFalse("$name: no fog KS param", src.contains("uWaterFogKS"))
            assertFalse("$name: no fog height param", src.contains("uWaterFogHeight"))
            assertFalse("$name: no fog term", src.contains("waterFog("))
            assertFalse("$name: no NoClip core", src.contains("float t1 = -kd * pow(0.98, ks * e0);"))
        }
        assertFalse("prim_lit.mat: no postLighting fog hook", opaqueLit.contains("void postLighting(inout vec4 color, vec2 uv) {"))
    }
}
