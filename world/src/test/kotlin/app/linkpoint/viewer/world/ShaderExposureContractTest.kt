package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import app.linkpoint.core.scene.ParsedMatFile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract test enforcing Filament camera exposure (`getExposure()`) coverage across every
 * canonical `.mat` shader in `materials/` after expanding `materials/include/` snippets.
 *
 * Filament applies camera exposure automatically to lit BRDF output, but does NOT apply it to:
 *  - `material.postLightingColor` writes in `shadingModel : lit` shaders, or
 *  - `material.baseColor` writes in `shadingModel : unlit` world shaders.
 *
 * Any new world material that writes `postLightingColor` or uses `shadingModel : unlit` must call
 * `getExposure()` (or be explicitly justified in [NON_WORLD_EXPOSURE_ALLOWLIST]).
 */
class ShaderExposureContractTest {

    private companion object {
        /**
         * Explicit allowlist of canonical `.mat` shaders exempt from main-view `getExposure()`:
         * - `ar_shadow_catcher.mat`: Transparent `shadowMultiplier` ground plane outputting pure black alpha-modulated shadow occlusion.
         * - `depth_only.mat`: Offscreen depth-only prepass shader (`colorWrite : false`) used by `SceneDepthPass`; writes no color output.
         * - `god_rays_composite.mat`: Additive upsample composite for the half-resolution god rays texture produced by `god_rays.mat`, which already applies `getExposure()` using the shared main camera; re-applying `getExposure()` here would double-expose the shafts.
         * - `particle_multiply.mat`: Multiply-blend particle transmittance operates on the already pre-exposed HDR framebuffer and must remain dimensionless in `[0, 1]`.
         * - `probe_ggx_prefilter.mat`: Offscreen cubemap-to-cubemap GGX prefilter pass operating on already-captured linear radiance.
         * - `projector_gobo_blit.mat`: Offscreen 2-slot projector gobo atlas compositor writing normalized sRGB texel data without camera exposure.
         */
        val NON_WORLD_EXPOSURE_ALLOWLIST = setOf(
            "ar_shadow_catcher.mat",
            "depth_only.mat",
            "god_rays_composite.mat",
            "particle_multiply.mat",
            "probe_ggx_prefilter.mat",
            "projector_gobo_blit.mat",
        )

        val GET_EXPOSURE_CALL_REGEX = Regex("""\bgetExposure\s*\(\s*\)""")
        val POST_LIGHTING_WRITE_REGEX = Regex("""\bmaterial\.postLightingColor\b""")
        val GLSL_COMMENT_REGEX = Regex("""//[^\n]*|/\*[\s\S]*?\*/""")
    }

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

    private fun loadAllCanonicalMaterials(): Map<String, ParsedMatFile> {
        val dir = materialsDir()
        val includeDir = File(dir, "include")
        val matFiles = dir.listFiles { f -> f.isFile && f.extension == "mat" }
            .orEmpty()
            .sortedBy { it.name }
        assertTrue("Expected canonical .mat files under $dir", matFiles.isNotEmpty())
        return matFiles.associate { file ->
            val expanded = MatFileParser.expandIncludes(file.readText()) { includePath ->
                File(includeDir, includePath).takeIf { it.isFile }?.readText()
                    ?: File(dir, includePath).takeIf { it.isFile }?.readText()
            }
            file.name to MatFileParser.parse(expanded)
        }
    }

    private fun stripComments(glsl: String): String = GLSL_COMMENT_REGEX.replace(glsl, "")

    @Test
    fun `every world unlit and postLightingColor lit shader applies getExposure`() {
        val materials = loadAllCanonicalMaterials()
        val violations = mutableListOf<String>()

        for ((fileName, parsed) in materials) {
            if (fileName in NON_WORLD_EXPOSURE_ALLOWLIST) continue
            val fragment = stripComments(parsed.fragmentCode)
            val isUnlit = parsed.shadingModel == "unlit"
            val writesPostLighting = POST_LIGHTING_WRITE_REGEX.containsMatchIn(fragment)
            if (isUnlit || writesPostLighting) {
                if (!GET_EXPOSURE_CALL_REGEX.containsMatchIn(fragment)) {
                    val reason = if (isUnlit) "unlit world shader" else "lit shader writing material.postLightingColor"
                    violations += "$fileName ($reason) omits getExposure()"
                }
            }
        }

        assertTrue(
            "World shaders missing getExposure():\n${violations.joinToString("\n")}",
            violations.isEmpty(),
        )
    }

    @Test
    fun `allowlist contains only existing shaders that intentionally omit getExposure`() {
        val materials = loadAllCanonicalMaterials()
        for (allowlisted in NON_WORLD_EXPOSURE_ALLOWLIST) {
            val parsed = materials[allowlisted]
            assertTrue("Allowlisted shader '$allowlisted' no longer exists in materials/", parsed != null)
            val fragment = stripComments(parsed!!.fragmentCode)
            assertFalse(
                "Allowlisted shader '$allowlisted' now calls getExposure(); remove it from NON_WORLD_EXPOSURE_ALLOWLIST",
                GET_EXPOSURE_CALL_REGEX.containsMatchIn(fragment),
            )
        }
    }

    @Test
    fun `opaque and masked lit shaders keep postLightingColor alpha transmittance unscaled`() {
        val materials = loadAllCanonicalMaterials()
        for (fileName in listOf("prim_lit.mat", "prim_lit_mask.mat", "terrain.mat")) {
            val fragment = stripComments(materials.getValue(fileName).fragmentCode)
            assertTrue(
                "$fileName must scale above-water postAdd and aerial fog by exposure while keeping fogFactor alpha unscaled",
                fragment.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"),
            )
            assertTrue(
                "$fileName must scale underwater postLightingColor RGB by exposure while keeping transmittance alpha unscaled",
                fragment.contains("(postAdd * D + srgbToLinear(materialParams.uWaterFogColor) * L) * exposure,") &&
                    fragment.contains("clamp(1.0 - D, 0.0, 1.0)"),
            )
        }

        for (fileName in listOf("prim_lit_blend.mat", "prim_lit_blend_2pass.mat")) {
            val litBlendFragment = stripComments(materials.getValue(fileName).fragmentCode)
            assertTrue(
                "$fileName must attenuate postAdd by underwater fog transmittance D before exposure",
                litBlendFragment.contains("postAdd *= D;"),
            )
            assertTrue(
                "$fileName must scale postAdd + waterFogAdd by getExposure() with alpha 0.0",
                litBlendFragment.contains("material.postLightingColor = vec4((postAdd + waterFogAdd) * getExposure(), 0.0);"),
            )
        }
    }

    @Test
    fun `hud and refraction exposure guardrails remain intact`() {
        val materials = loadAllCanonicalMaterials()

        val prim = stripComments(materials.getValue("prim.mat").fragmentCode)
        assertTrue(
            "prim.mat must apply getExposure() only when uOutputLinear > 0.5 so HUD output stays unexposed",
            prim.contains("materialParams.uOutputLinear > 0.5 ? finalColor * getExposure() : linearToSrgb(finalColor)"),
        )

        val primMask = stripComments(materials.getValue("prim_mask.mat").fragmentCode)
        assertTrue(
            "prim_mask.mat must apply getExposure() only when uOutputLinear > 0.5 so HUD output stays unexposed",
            primMask.contains("materialParams.uOutputLinear > 0.5 ? finalColor * getExposure() : linearToSrgb(finalColor)"),
        )

        val primBlend = stripComments(materials.getValue("prim_blend.mat").fragmentCode)
        assertTrue(
            "prim_blend.mat must apply getExposure() only when uOutputLinear > 0.5 so HUD output stays unexposed",
            primBlend.contains("if (materialParams.uOutputLinear > 0.5) outColor *= getExposure();"),
        )

        val water = stripComments(materials.getValue("water.mat").fragmentCode)
        assertTrue(
            "water.mat must preserve refraction un-exposure and single cameraExposure multiply",
            water.contains("float cameraExposure = getExposure();") &&
                water.contains("sampled /= max(cameraExposure, 1e-4);") &&
                water.contains("color *= cameraExposure;"),
        )
    }

    @Test
    fun `ar camera background decodes sRGB camera samples to linear and scales by getExposure`() {
        val materials = loadAllCanonicalMaterials()
        val arCamBg = stripComments(materials.getValue("ar_camera_bg.mat").fragmentCode)
        assertTrue(
            "ar_camera_bg.mat must decode sRGB camera samples via srgbToLinear",
            arCamBg.contains("srgbToLinear(cam.rgb)"),
        )
        assertTrue(
            "ar_camera_bg.mat must scale decoded linear camera color by getExposure()",
            arCamBg.contains("linearCam * getExposure()"),
        )
    }
}
