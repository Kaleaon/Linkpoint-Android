package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Contract tests for the Filament `.mat` shader additions supporting:
 * 1. Tier-gated interactive 2D ripple/wake normal perturbation (`water.mat`)
 * 2. Smooth waterline meniscus & analytic Snell's window (`water.mat`, `underwater.mat`)
 * 3. Tier-gated depth-attenuated procedural underwater caustics and Beer-Lambert RGB spectral
 *    absorption (`pbr_water_fog_params.glsl`, `pbr_water_fog.glsl`, `terrain.mat`, `terrain_low.mat`,
 *    `underwater.mat`)
 */
class WaterInteractiveMaterialsTest {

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

    private fun include(name: String): String {
        val f = File(File(materialsDir(), "include"), name)
        assertTrue("include/$name missing under ${materialsDir()}", f.isFile)
        return f.readText()
    }

    private fun expandedMat(name: String): String {
        val dir = materialsDir()
        val includeDir = File(dir, "include")
        return MatFileParser.expandIncludes(mat(name)) { includePath ->
            File(includeDir, includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    @Test
    fun waterMatDeclaresGatedRippleFieldAndMeniscus() {
        val src = mat("water.mat")
        assertTrue("uRippleMap declared", src.contains("{ type : sampler2d, name : uRippleMap }"))
        assertTrue("uRippleBounds declared", src.contains("{ type : float4, name : uRippleBounds }"))
        assertTrue("uUseRippleMap declared with default 0.0", src.contains("{ type : float,  name : uUseRippleMap, default : 0.0 }"))
        assertTrue("uMeniscusFactor declared with default 0.0", src.contains("{ type : float,  name : uMeniscusFactor, default : 0.0 }"))
        assertTrue("ripple fetch gated on uUseRippleMap", src.contains("if (materialParams.uUseRippleMap > 0.5)"))
        assertTrue("ripple slope subtracts into wakeSlope", src.contains("wakeSlope -= localSlope * materialParams.uRippleBounds.w * edgeFade;"))
    }

    @Test
    fun underwaterMatAddsWavePerturbedSnellWindowRefractionAndMeniscusWithinFl1Budget() {
        val src = mat("underwater.mat")
        assertTrue("uSnellStrength declared", src.contains("{ type : float,  name : uSnellStrength, default : 0.0 }"))
        assertTrue("uMeniscusFactor declared", src.contains("{ type : float,  name : uMeniscusFactor, default : 0.0 }"))
        assertTrue("uSkyZenithColor declared", src.contains("{ type : float3, name : uSkyZenithColor }"))
        assertTrue("uUseNormalMap declared", src.contains("{ type : float,  name : uUseNormalMap, default : 0.0 }"))
        assertTrue("uUseRefraction declared", src.contains("{ type : float,  name : uUseRefraction, default : 0.0 }"))
        assertTrue("Snell window smoothstep present", src.contains("float snellWindow = smoothstep(0.58, 0.74, upCos);"))
        assertTrue("Snell window uses perturbed downward normal", src.contains("float upCos = clamp(dot(-viewDir, -downwardNormal), 0.0, 1.0);"))
        assertTrue("Beer-Lambert RGB absorption present", src.contains("vec3 fogD = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"))
        assertTrue("Snell depthTrans uses RGB fogD", src.contains("vec3 depthTrans = exp(-e0 * kd * 0.12) * fogD;"))
        val samplerCount = Regex("\\{\\s*type\\s*:\\s*sampler").findAll(src).count()
        assertEquals("underwater.mat uses exactly 3 samplers (<= 9 FL1 limit)", 3, samplerCount)
    }

    @Test
    fun terrainMatAddsZeroSamplerTierGatedUnderwaterCaustics() {
        for (name in listOf("terrain.mat", "terrain_low.mat")) {
            val src = mat(name)
            assertTrue(
                "$name: uUnderwaterCausticsStrength declared with default 0.0",
                src.contains("{ type : float,  name : uUnderwaterCausticsStrength, default : 0.0 }"),
            )
            assertTrue(
                "$name: uUnderwaterCausticsTime declared with default 0.0",
                src.contains("{ type : float,  name : uUnderwaterCausticsTime, default : 0.0 }"),
            )
            assertTrue(
                "$name: uUnderwaterCausticsColor declared",
                src.contains("{ type : float3, name : uUnderwaterCausticsColor }"),
            )
            assertTrue(
                "$name: caustics gated on uUnderwaterCausticsStrength > 0.001",
                src.contains("if (materialParams.uUnderwaterCausticsStrength > 0.001)"),
            )
            assertTrue(
                "$name: Beer-Lambert RGB absorption replaces scalar pow(0.98, l * kd)",
                src.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));") &&
                    !src.contains("float D = pow(0.98, l * kd);"),
            )
            val samplerCount = Regex("\\{\\s*type\\s*:\\s*sampler").findAll(src).count()
            assertTrue("$name stays within <= 9 user samplers, found $samplerCount", samplerCount <= 9)
        }
    }

    @Test
    fun sharedPbrWaterFogIncludesAddZeroSamplerCausticsAndBeerLambertAbsorption() {
        val paramsSrc = include("pbr_water_fog_params.glsl")
        assertTrue(
            "pbr_water_fog_params declares uUnderwaterCausticsStrength with default 0.0",
            paramsSrc.contains("{ type : float,  name : uUnderwaterCausticsStrength, default : 0.0 }"),
        )
        assertTrue(
            "pbr_water_fog_params declares uUnderwaterCausticsTime with default 0.0",
            paramsSrc.contains("{ type : float,  name : uUnderwaterCausticsTime, default : 0.0 }"),
        )
        assertTrue(
            "pbr_water_fog_params declares uUnderwaterCausticsColor",
            paramsSrc.contains("{ type : float3, name : uUnderwaterCausticsColor }"),
        )
        assertEquals(
            "pbr_water_fog_params adds zero texture samplers",
            0,
            Regex("\\{\\s*type\\s*:\\s*sampler").findAll(paramsSrc).count(),
        )

        val fogSrc = include("pbr_water_fog.glsl")
        assertTrue(
            "pbr_water_fog computes Beer-Lambert RGB transmittance with R > G > B absorption",
            fogSrc.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"),
        )
        assertFalse(
            "pbr_water_fog no longer uses scalar pow(0.98, l * kd)",
            fogSrc.contains("float D = pow(0.98, l * kd);"),
        )
        assertTrue(
            "pbr_water_fog gates caustics on uUnderwaterCausticsStrength > 0.001",
            fogSrc.contains("if (materialParams.uUnderwaterCausticsStrength > 0.001)"),
        )
        assertTrue(
            "pbr_water_fog applies spectralTint to baseColor, emissive, and postAdd",
            fogSrc.contains("material.baseColor.rgb *= spectralTint;") &&
                fogSrc.contains("material.emissive.rgb *= spectralTint;") &&
                fogSrc.contains("postAdd *= spectralTint;"),
        )
    }

    @Test
    fun allWaterFogMaterialsSatisfyLitCausticsAndUnlitGuardContracts() {
        val dir = materialsDir()
        val waterFogMaterials = dir.listFiles { f -> f.isFile && f.extension == "mat" }
            .orEmpty()
            .filter { it.readText().contains("//!include pbr_water_fog.glsl") }
            .sortedBy { it.name }

        val unlitShadingModelRegex = Regex("""shadingModel\s*:\s*unlit\b""")
        val (unlitMaterials, litOrSubsurfaceMaterials) = waterFogMaterials.partition {
            unlitShadingModelRegex.containsMatchIn(it.readText())
        }

        assertEquals(
            "Expected all 31 non-terrain lit/subsurface materials to include pbr_water_fog.glsl",
            31,
            litOrSubsurfaceMaterials.size,
        )
        assertEquals(
            "Expected all 12 unlit particle/prim materials to include pbr_water_fog.glsl",
            12,
            unlitMaterials.size,
        )

        val variantFilterRegex = Regex("""variantFilter\s*:\s*\[([^\]]*)\]""")
        for (file in litOrSubsurfaceMaterials) {
            val expanded = expandedMat(file.name)
            val samplerCount = Regex("\\{\\s*type\\s*:\\s*sampler").findAll(expanded).count()
            assertTrue(
                "${file.name} must stay within <= 9 user samplers, found $samplerCount",
                samplerCount <= 9,
            )
            assertTrue(
                "${file.name} must inherit uUnderwaterCausticsStrength",
                expanded.contains("uUnderwaterCausticsStrength"),
            )
            assertTrue(
                "${file.name} must inherit Beer-Lambert RGB transmittance",
                expanded.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"),
            )
            val vfMatch = variantFilterRegex.find(expanded)
            val filteredTokens = vfMatch?.groupValues?.get(1)
                ?.split(",")
                ?.map { it.trim() }
                ?.filter { it.isNotEmpty() }
                .orEmpty()
            assertFalse("${file.name} must keep ssr out of variantFilter", "ssr" in filteredTokens)
            assertFalse("${file.name} must keep vsm out of variantFilter", "vsm" in filteredTokens)
        }

        for (file in unlitMaterials) {
            val raw = file.readText()
            assertTrue(
                "${file.name} must define PBR_WATER_FOG_UNLIT before including pbr_water_fog.glsl",
                raw.contains("//!define PBR_WATER_FOG_UNLIT"),
            )
            val expanded = expandedMat(file.name)
            val samplerCount = Regex("\\{\\s*type\\s*:\\s*sampler").findAll(expanded).count()
            assertTrue(
                "${file.name} must stay within <= 9 user samplers, found $samplerCount",
                samplerCount <= 9,
            )
            assertTrue(
                "${file.name} must inherit Beer-Lambert RGB transmittance",
                expanded.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"),
            )
            val rgbFog = when (file.name) {
                "particle.mat" -> "c.rgb = c.rgb * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;"
                "particle_add.mat", "particle_screen.mat" -> "c.rgb *= beerTrans;"
                "particle_multiply.mat" -> "transmittance = mix(vec3(1.0), transmittance, beerTrans);"
                else -> "finalColor = finalColor * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;"
            }
            assertTrue("${file.name} must tint the actual output color path", expanded.contains(rgbFog))
            assertFalse("${file.name} must not write an intermediate baseColor tint", expanded.contains("material.baseColor.rgb *= spectralTint;"))
            assertFalse("${file.name} must omit uAmblitLightDir after include expansion", expanded.contains("uAmblitLightDir"))
            assertFalse("${file.name} must omit getWorldNormalVector() after include expansion", expanded.contains("getWorldNormalVector()"))
            assertFalse("${file.name} must omit postAdd after include expansion", expanded.contains("postAdd"))
            assertFalse("${file.name} must omit material.emissive after include expansion", expanded.contains("material.emissive"))
        }

        // Verify prim_lit_blend.mat preserves premultiplied alpha attenuation.
        val blendSrc = mat("prim_lit_blend.mat")
        assertTrue(
            "prim_lit_blend.mat preserves premultiplied baseColor alpha",
            blendSrc.contains("material.baseColor = vec4(c.rgb * c.a, c.a);") &&
                blendSrc.contains("waterFogAdd = srgbToLinear(materialParams.uWaterFogColor) * L * c.a;"),
        )
    }

    @Test
    fun underwaterCausticsStateCacheSkipsJniWhenDisabledAndCachesActiveState() {
        val cache = UnderwaterCausticsStateCache()

        // Disabled on first and repeated frames: must return false (zero JNI overhead).
        assertFalse(cache.updateIfChanged(0f, 0f, 0f, 0f, 0f))
        assertFalse(cache.updateIfChanged(0.0005f, 1.0f, 0.5f, 0.6f, 0.7f))
        assertEquals(0f, cache.strength, 1e-6f)

        // Enabling updates cached values and triggers broadcast.
        assertTrue(cache.updateIfChanged(0.65f, 2.5f, 0.2f, 0.7f, 0.9f))
        assertTrue(cache.ready)
        assertEquals(0.65f, cache.strength, 1e-6f)
        assertEquals(2.5f, cache.timeSeconds, 1e-6f)
        assertEquals(0.2f, cache.color[0], 1e-6f)
        assertEquals(0.7f, cache.color[1], 1e-6f)
        assertEquals(0.9f, cache.color[2], 1e-6f)

        // Identical frame within epsilon skips broadcast.
        assertFalse(cache.updateIfChanged(0.65f, 2.5f, 0.2f, 0.7f, 0.9f))

        // Advancing time triggers broadcast.
        assertTrue(cache.updateIfChanged(0.65f, 2.55f, 0.2f, 0.7f, 0.9f))
        assertEquals(2.55f, cache.timeSeconds, 1e-6f)

        // Transitioning back to disabled triggers exactly one zeroing broadcast, then stays silent.
        assertTrue(cache.updateIfChanged(0f, 3.0f, 0f, 0f, 0f))
        assertEquals(0f, cache.strength, 1e-6f)
        assertFalse(cache.updateIfChanged(0f, 3.1f, 0f, 0f, 0f))
        assertFalse(cache.updateIfChanged(0f, 3.2f, 0f, 0f, 0f))
    }
}
