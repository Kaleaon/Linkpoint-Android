package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.util.UUID

/**
 * gUnderWaterProgram surface variant (design §6, water bullet; session 249,
 * E-4). The viewer's `underWaterF.glsl` (87 lines) is the stripped variant
 * of the water program — no PBR, no atmospherics, no fresnel, no blur, no
 * reflection probes, no depth/shoreline fade — just bump distortion, the
 * exclusion mask, the framebuffer sample (or fog colour) and water fog
 * (`main()` :60-87). The trunk has no screenTex framebuffer copy and no
 * exclusionTex, so the trunk variant (`underwater.mat`) is the refracted
 * fog colour plus the WaterFog fog term in-shader, with no reflection, no
 * glint, no fresnel and no bump fetch.
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`). Assertions target code
 * identifiers, not words: the header comment names the absent features, so a
 * naive word check would trip on the comment (the s209 lesson).
 */
class WaterUnderwaterMaterialTest {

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

    private val src get() = mat("underwater.mat")

    @Test fun underwaterMaterialIsUnlitTransparent() {
        assertTrue("name underwater", src.contains("name : underwater,"))
        assertTrue("unlit", src.contains("shadingModel : unlit,"))
        assertTrue("transparent", src.contains("blending : transparent,"))
    }

    @Test fun fogUniformsDeclared() {
        assertTrue("uFogColor", src.contains("{ type : float3, name : uFogColor }"))
        assertTrue("uFogDensity", src.contains("{ type : float,  name : uFogDensity }"))
        assertTrue("uFogKS", src.contains("{ type : float,  name : uFogKS }"))
        assertTrue("uWaterHeight", src.contains("{ type : float,  name : uWaterHeight, precision : high }"))
        assertTrue("uSurfaceAmbient", src.contains("{ type : float3, name : uSurfaceAmbient }"))
        assertTrue("uLightColor", src.contains("{ type : float3, name : uLightColor }"))
        assertFalse("underwater.mat must not declare mono uCameraPos uniform", src.contains("uCameraPos"))
        assertTrue(
            "underwater.mat must use Filament per-view getWorldCameraPosition()",
            src.contains("getWorldCameraPosition()"),
        )
    }

    @Test fun fogTermPresent() {
        // getWaterFogViewNoClip (waterFogF.glsl:40-73), ported from
        // WaterFog.kt: F = 0.98, t1/t2/t3, L with the 1/1.7 exponent, D.
        assertTrue("t1", src.contains("float t1 = -kd * pow(0.98, ks * e0);"))
        assertTrue("t2 signed", src.contains("float t2 = kd + ks * es;"))
        assertFalse("t2 not clamped to positive 1e-4", src.contains("max(kd + ks * es, 1e-4)"))
        assertTrue("t3", src.contains("float t3 = pow(0.98, t2 * l) - 1.0;"))
        assertTrue("near-zero guard", src.contains("float inscatter = abs(t2) < 1e-4 ? t1 * l * log(0.98) : t1 / t2 * t3;"))
        assertTrue("L exponent 1/1.7", src.contains("pow(clamp(inscatter, 0.0, 1.0), 1.0 / 1.7)"))
        assertTrue("Beer-Lambert RGB D attenuation", src.contains("vec3 fogD = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"))
        // Volumetric lighting (spec §3 `V`, Phase 5 track): the fog term
        // is scaled by 1 + V * volumetric — V = 0 (or absent) is exactly
        // this line's old form (factor 1.0), so the fog itself is
        // unchanged; WaterVolumetricMaterialTest pins the term.
        assertTrue(
            "colour fogged",
            src.contains("color = color * fogD + fogLinear * fogL * (1.0 + materialParams.uVolumetric * volumetric);"),
        )
        assertTrue(
            "refracted fog colour kept",
            src.contains("(materialParams.uSurfaceAmbient + materialParams.uLightColor * 0.6)"),
        )
    }

    @Test fun strippedVariantHasNoReflectionOrGlint() {
        // The underwater variant still omits reflection probes, specular glint,
        // and fresnel uniforms, while sampling only the 2 wave normal maps and
        // optional screen-space refraction target (3 samplers total <= 9 FL1).
        assertFalse("no env-map uniform read", src.contains("materialParams_uEnvironmentMap"))
        assertFalse("no roughness uniform read", src.contains("materialParams_uRoughness"))
        assertFalse("no specular uniform read", src.contains("materialParams_uSpecular"))
        assertFalse("no fresnel uniform read", src.contains("materialParams_uFresnelScale"))
        assertFalse("no textureLod sample", src.contains("textureLod("))
    }

    @Test fun waveNormalAndRefractionUniformsDeclaredWithinFl1Budget() {
        assertTrue("uNormalMap", src.contains("{ type : sampler2d, name : uNormalMap }"))
        assertTrue("uNormalMap2", src.contains("{ type : sampler2d, name : uNormalMap2 }"))
        assertTrue("uWaterBlend", src.contains("{ type : float,  name : uWaterBlend, default : 0.0 }"))
        assertTrue("uUseNormalMap", src.contains("{ type : float,  name : uUseNormalMap, default : 0.0 }"))
        assertTrue("uWaveDir1", src.contains("{ type : float2, name : uWaveDir1 }"))
        assertTrue("uWaveDir2", src.contains("{ type : float2, name : uWaveDir2 }"))
        assertTrue("uNormalScaleMap", src.contains("{ type : float3, name : uNormalScaleMap }"))
        assertTrue("uRefractionMap", src.contains("{ type : sampler2d, name : uRefractionMap }"))
        assertTrue("uUseRefraction", src.contains("{ type : float,  name : uUseRefraction, default : 0.0 }"))
        assertTrue("uRefractionDistortion", src.contains("{ type : float,  name : uRefractionDistortion, default : 0.0 }"))
        val samplerCount = Regex("\\{\\s*type\\s*:\\s*sampler").findAll(src).count()
        assertEquals("underwater.mat must use exactly 3 samplers (<= 9 FL1 budget)", 3, samplerCount)
        assertFalse("underwater.mat must not add ssr to variantFilter", src.contains("ssr"))
    }

    @Test fun snellWindowUsesPerturbedDownwardNormalAndClampedRefractionUv() {
        assertTrue(
            "dual normal maps gated on uUseNormalMap",
            src.contains("if (materialParams.uUseNormalMap > 0.5)"),
        )
        assertTrue(
            "uNormalMap2 guarded by uWaterBlend",
            src.contains("if (materialParams.uWaterBlend > 0.001)"),
        )
        assertTrue(
            "downward normal derived from surfaceNormal",
            src.contains("vec3 downwardNormal = -surfaceNormal;"),
        )
        assertTrue(
            "Snell critical angle uses dot(-viewDir, -downwardNormal)",
            src.contains("float upCos = clamp(dot(-viewDir, -downwardNormal), 0.0, 1.0);"),
        )
        assertTrue(
            "refraction path samples uRefractionMap with clamped uvToRenderTargetUV and undoes exposure",
            src.contains("vec2 screenUv = getNormalizedViewportCoord().xy;") &&
                src.contains("vec2 rtUv = uvToRenderTargetUV(distortedUv);") &&
                src.contains("texture(materialParams_uRefractionMap, rtUv).rgb / max(getExposure(), 1e-4)"),
        )
        assertTrue(
            "fallback preserves uSkyZenithColor transmission when uUseRefraction == 0",
            src.contains("vec3 skyTransmit = materialParams.uSkyZenithColor * depthTrans;"),
        )
    }

    @Test fun underwaterRefractionBindResolvesLiveTargetAndConstrainedFallback() {
        val whitePlaceholder = "white-fallback"
        val liveTarget = "refraction-target-1"

        // Binding a live refraction texture enables uUseRefraction = 1f.
        val bound = resolveUnderwaterRefractionBind(
            requestedColor = liveTarget,
            appliedColor = null,
            fallbackTexture = whitePlaceholder,
        )
        assertTrue("binding a new refraction target reports changed", bound.changed)
        assertSame(liveTarget, bound.boundTexture)
        assertEquals(1f, bound.useRefraction, 0f)

        // Re-binding the exact same texture instance is an identity-gated no-op.
        val redundant = resolveUnderwaterRefractionBind(
            requestedColor = liveTarget,
            appliedColor = liveTarget,
            fallbackTexture = whitePlaceholder,
        )
        assertFalse("re-binding the same refraction target is a no-op", redundant.changed)
        assertSame(liveTarget, redundant.boundTexture)
        assertEquals(1f, redundant.useRefraction, 0f)

        // Passing null (e.g., constrained tier, battery saver, or pass disabled) restores fallback and disables sampling.
        val unbound = resolveUnderwaterRefractionBind(
            requestedColor = null,
            appliedColor = liveTarget,
            fallbackTexture = whitePlaceholder,
        )
        assertTrue("unbinding refraction target reports changed", unbound.changed)
        assertSame(whitePlaceholder, unbound.boundTexture)
        assertEquals(0f, unbound.useRefraction, 0f)
    }

    @Test fun underwaterRefractionDistortionClampsSafely() {
        assertEquals(0.2f, resolveUnderwaterRefractionDistortion(0.2f), 1e-6f)
        assertEquals(0f, resolveUnderwaterRefractionDistortion(-0.5f), 1e-6f)
        assertEquals(0.35f, resolveUnderwaterRefractionDistortion(2.5f), 1e-6f)
        assertEquals(0f, resolveUnderwaterRefractionDistortion(Float.NaN), 1e-6f)
        assertEquals(0f, resolveUnderwaterRefractionDistortion(Float.POSITIVE_INFINITY), 1e-6f)
    }

    @Test fun underwaterNormalMapRebindFallsBackCleanlyWhenTexturesAreEvicted() {
        val whitePlaceholder = "white-fallback"
        val curTex = "normal-cur"
        val nxtTex = "normal-nxt"
        val boundSlots = mutableListOf<Pair<String, String>>()

        // Alive textures rebind both slots.
        rebindWaterNormalMapSlots(
            normalMapTex = curTex,
            normalMap2Tex = nxtTex,
            fallbackTexture = whitePlaceholder,
            isTextureAlive = { true },
            bindNormalMap = { boundSlots += "uNormalMap" to it },
            bindNormalMap2 = { boundSlots += "uNormalMap2" to it },
        )
        assertEquals(listOf("uNormalMap" to curTex, "uNormalMap2" to nxtTex), boundSlots)

        // Evicted/destroyed textures fall back to white placeholder cleanly.
        boundSlots.clear()
        rebindWaterNormalMapSlots(
            normalMapTex = curTex,
            normalMap2Tex = nxtTex,
            fallbackTexture = whitePlaceholder,
            isTextureAlive = { false },
            bindNormalMap = { boundSlots += "uNormalMap" to it },
            bindNormalMap2 = { boundSlots += "uNormalMap2" to it },
        )
        assertEquals(listOf("uNormalMap" to whitePlaceholder, "uNormalMap2" to whitePlaceholder), boundSlots)

        // Normal texture resolution for underwaterMi shares non-RGB565 resolution with waterMi.
        val id1 = UUID.randomUUID()
        val id2 = UUID.randomUUID()
        val resolved = resolveWaterNormalTextures(
            currentId = id1,
            nextId = id2,
            getTexture = { id, allowCompact ->
                assertFalse("water normal maps must not compact to RGB565", allowCompact)
                "tex-$id"
            },
            peekResidentTexture = { id, allowCompact ->
                assertFalse("water normal maps must not compact to RGB565", allowCompact)
                "resident-$id"
            },
        )
        assertTrue(resolved.bind.useNormalMap)
        assertEquals("resident-$id1", resolved.currentTexture)
        assertEquals("tex-$id2", resolved.nextTexture)
    }

    @Test fun upwardFacingNegatesViewDirZForClearZenith() {
        assertTrue(
            "underwater.mat computes facing from -viewDir.z so overhead zenith is translucent and grazing angles opaque",
            src.contains("float facing = max(-viewDir.z, 0.12);"),
        )
    }
}
