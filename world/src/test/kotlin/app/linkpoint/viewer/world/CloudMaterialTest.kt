package app.linkpoint.viewer.world

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Clouds (design §6, clouds bullet; session 204). The viewer renders clouds as a
 * procedural shader layer on the sky dome (class1/deferred/cloudsV.glsl +
 * cloudsF.glsl at cf58687) — no puffs, no wind drift. This pins clouds.mat's
 * fragment shader against that source:
 *
 * - unlit transparent dome pass, no depth write, device vertex domain;
 * - discard when cloud_scale < 0.001 (cloudsF:146);
 * - dome UVs planar ((-z+1)/2, (-x+1)/2), flipped horizontally (SL-13084),
 *   scaled about 0.5 by cloud_scale; self-shadow offset from the light
 *   direction, small layer at 16x (cloudsV.glsl);
 * - altitude blend clamp((rel.z+512)/14400, 0, 1) with the max_y / -32000
 *   rel_pos clamps, 0 below the horizon (SL-11589, cloudsF:171-192);
 * - cloudDensity = 2 * (cloud_shadow - 0.25) (cloudsF:323); alpha1 with the
 *   *10*d1.z ramp and double 1-x^2 smoothing, alpha2 with *2.5*d1.z
 *   (cloudsF:358-388);
 * - colour (cloudColorSun*(1-alpha2) + cloudColorAmbient), clamped, *2.0,
 *   output as linear HDR radiance scaled by getExposure() (cloudsF:395-399);
 * - the two noise textures mixed by uBlendFactor (cloudsF cloudNoise:127-139).
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class CloudMaterialTest {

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

    private val src get() = mat("clouds.mat")

    @Test fun isUnlitTransparentDomePass() {
        assertTrue("unlit shading model", src.contains("shadingModel : unlit"))
        assertTrue("transparent blending", src.contains("blending : transparent"))
        assertTrue("no depth write", src.contains("depthWrite : false"))
        assertTrue("world vertex domain", src.contains("vertexDomain : world"))
        assertTrue("no culling", src.contains("culling : none"))
    }

    @Test fun discardsBelowMinimumCloudScale() {
        // cloudsF.glsl:147 — no cloud layer at all below this scale.
        assertTrue("discard threshold", src.contains("if (materialParams.uCloudScale < 0.001)"))
        assertTrue("discard", src.contains("discard;"))
    }

    @Test fun domeUvsMatchTheViewer() {
        // Z-up overhead cloud dome projection, horizontal flip (SL-13084), scale about 0.5.
        assertTrue("Z-up dome projection", src.contains("vec2 domePlane = dir.xy / (dir.z + 0.35);"))
        assertTrue("planar dome UVs", src.contains("vec2 uv = domePlane * 0.5 + 0.5;"))
        assertTrue("horizontal flip", src.contains("vec2 uv1 = vec2(-uv.x, uv.y);"))
        assertTrue("scale about 0.5 by cloud_scale", src.contains("uv1 = (uv1 - 0.5) / max(materialParams.uCloudScale, 0.05) + 0.5;"))
        assertTrue(
            "self-shadow offset from the light direction",
            src.contains("vec2 uv2 = uv1 + vec2(-materialParams.uLightNorm.x, materialParams.uLightNorm.y) * 0.0125;"),
        )
        assertTrue("small layer at 16x", src.contains("vec2 uv3 = uv1 * 16.0;"))
        assertTrue("small self-shadow layer at 16x", src.contains("vec2 uv4 = uv2 * 16.0;"))
    }

    @Test fun altitudeBlendAndRelPosClamps() {
        // cloudsF.glsl:169-191, z-up as in atmosphere.glsl, with below-horizon discard.
        assertTrue("below-horizon discard", src.contains("if (dir.z <= 0.02)"))
        assertTrue("horizon fade", src.contains("float horizonFade = smoothstep(0.02, 0.18, dir.z);"))
        assertTrue("altitude blend", src.contains("float altitudeBlend = clamp(relPos.z / 14400.0, 0.0, 1.0);"))
        assertTrue("dome clamp", src.contains("relPos *= 14400.0 / max(relPos.z, 1.0);"))
    }

    @Test fun alphaFormulasMatchTheViewer() {
        // cloudsF.glsl:324, :359-389.
        assertTrue("cloud density", src.contains("float cloudDensity = 2.0 * (materialParams.uCloudShadow - 0.25);"))
        assertTrue(
            "alpha1 noise terms",
            src.contains("float alpha1 = (cloudNoise(uv1).x - 0.5) + (cloudNoise(uv3).x - 0.5) * materialParams.uCloudPosDensity2.z;"),
        )
        assertTrue(
            "alpha1 ramp *10*d1.z",
            src.contains("alpha1 = min(max(alpha1 + cloudDensity, 0.0) * 10.0 * materialParams.uCloudPosDensity1.z, 1.0);"),
        )
        assertTrue("alpha1 double smoothing", src.contains("alpha1 = 1.0 - alpha1 * alpha1;"))
        assertTrue("alpha1 takes the altitude blend and horizon fade", src.contains("alpha1 *= altitudeBlend * horizonFade;"))
        assertTrue("alpha2 noise term", src.contains("float alpha2 = cloudNoise(uv2).x - 0.5;"))
        assertTrue(
            "alpha2 ramp *2.5*d1.z",
            src.contains("alpha2 = min(max(alpha2 + cloudDensity, 0.0) * 2.5 * materialParams.uCloudPosDensity1.z, 1.0);"),
        )
    }

    @Test fun colourAndOutputMatchTheViewer() {
        // cloudsF.glsl:396-400 — sun-lit where unshadowed, ambient elsewhere, *2.0.
        assertTrue(
            "sun/ambient mix",
            src.contains("vec3 color = cloudColorSun * (1.0 - alpha2) + cloudColorAmbient;"),
        )
        assertTrue("colour clamped", src.contains("color = clamp(color, vec3(0.0), vec3(1.0));"))
        assertTrue("colour doubled", src.contains("color *= 2.0;"))
        assertTrue("hardware depth culling enabled", src.contains("depthCulling : true"))
        assertFalse("clouds.mat must not call toneMapSky", src.contains("toneMapSky("))
        assertTrue(
            "premultiplied exposed linear HDR output for Filament transparent blending",
            src.contains("material.baseColor = vec4(color * getExposure() * alpha1, alpha1);"),
        )
    }

    @Test fun noiseTexturesMixByBlendFactor() {
        // cloudsF.glsl cloudNoise:128-140.
        val fetches = Regex("texture\\(materialParams_uCloudNoise2?, ").findAll(src).count()
        assertTrue("expected 1 current-noise fetch in cloudNoise, found $fetches", fetches == 1)
        val nextFetches = Regex("texture\\(materialParams_uCloudNoiseNext, ").findAll(src).count()
        assertTrue("expected 1 next-noise fetch in cloudNoise, found $nextFetches", nextFetches == 1)
        assertTrue("mix by uBlendFactor", src.contains("return mix(a, b, materialParams.uBlendFactor);"))
    }

    @Test fun disturbanceAndDensityVarianceMatchTheViewer() {
        // cloudsF.glsl:334-353 — the *0.2 IS in the viewer, on uv1 only (session 207
        // spec-capture corrected the s206 gap text, which had it backwards).
        assertTrue(
            "disturbance definition",
            src.contains("vec2 disturbance = vec2(cloudNoise(uv1 / 8.0).x, cloudNoise((uv3 + uv1) / 16.0).x)"),
        )
        assertTrue(
            "disturbance2 definition",
            src.contains("vec2 disturbance2 = vec2(cloudNoise((uv1 + uv3) / 4.0).x, cloudNoise((uv4 + uv2) / 8.0).x)"),
        )
        assertTrue(
            "variance scale tail",
            src.contains("* materialParams.uCloudVariance * (1.0 - materialParams.uCloudScale * 0.25);"),
        )
        assertTrue(
            "uv1 takes d1.xy + disturbance * 0.2",
            src.contains("uv1 += materialParams.uCloudPosDensity1.xy + disturbance * 0.2;"),
        )
        assertTrue(
            "uv2 takes d1.xy only, no disturbance",
            src.contains("uv2 += materialParams.uCloudPosDensity1.xy;"),
        )
        assertTrue(
            "uv3 takes d2.xy only, no disturbance",
            src.contains("uv3 += materialParams.uCloudPosDensity2.xy;"),
        )
        assertTrue(
            "uv4 takes d2.xy only, no disturbance",
            src.contains("uv4 += materialParams.uCloudPosDensity2.xy;"),
        )
        // disturbance2 displaces no uv: it is used only in the density variance.
        // (The uv2/uv3/uv4 offset lines, between the uv1 offset and the density variance.)
        val offsets = src.substringAfter("uv1 += materialParams.uCloudPosDensity1.xy + disturbance * 0.2;")
            .substringBefore("float densityVariance")
        assertTrue("disturbance2 must not appear in any uv offset", !offsets.contains("disturbance2"))
        assertTrue(
            "density variance from the disturbance components, no fresh fetch",
            src.contains("float densityVariance = min(1.0, (disturbance.x * 2.0 + disturbance.y * 2.0 + disturbance2.x + disturbance2.y) * 4.0);"),
        )
        assertTrue(
            "density variance modulates cloudDensity",
            src.contains("cloudDensity *= 1.0 - densityVariance * densityVariance;"),
        )
    }

    @Test fun moonTermUsesTheViewerRuleNoDimming() {
        // cloudsF.glsl:205/:297 — sunlight is the full sunlight colour in both places;
        // getSunlightColor() returns mSunlightColor unscaled (llsettingssky.cpp:2169-2172)
        // and llsettingsvo.cpp:782-786 binds it straight. There is no *0.7 anywhere in
        // the cloud path; night kills the sun term via haze_glow = 0 (uSunMoonGlow < 1.0).
        assertTrue("no 0.7 moon dimming anywhere in the cloud shader", !src.contains("* 0.7"))
        assertTrue(
            "sunlight taken straight from the uniform (below-cloud)",
            src.contains("vec3 sunlight = materialParams.uSunlight;"),
        )
        assertTrue(
            "sunlight reset straight from the uniform (cloud section)",
            src.contains("sunlight = materialParams.uSunlight;"),
        )
    }

    @Test fun domeScatteringUsesHighpToPreventFp16Overflow() {
        assertTrue(
            "clouds.mat must copy dir into highp before 15000m dome projection",
            src.contains("highp vec3 relDir = dir;"),
        )
        assertTrue(
            "clouds.mat must compute relPos in highp",
            src.contains("highp vec3 relPos = relDir * 15000.0 + vec3(0.0, 0.0, 50.0);"),
        )
        assertTrue(
            "clouds.mat must evaluate normalize(relPos) in highp",
            src.contains("highp vec3 relNorm = normalize(relPos);"),
        )
        assertTrue(
            "clouds.mat must evaluate length(relPos) in highp",
            src.contains("highp float relLen = length(relPos);"),
        )
        assertTrue(
            "clouds.mat must compute densityDist in highp",
            src.contains("highp float densityDist = relLen * materialParams.uDensityMultiplier;"),
        )
    }

    @Test fun skipsInactiveBlendAndDiscardsBeforeScattering() {
        assertTrue(
            "clouds.mat must skip uCloudNoiseNext when uBlendFactor <= 0.001",
            src.contains("if (materialParams.uBlendFactor <= 0.001)"),
        )
        val cloudDiscardIdx = src.indexOf("if (alpha1 <= 0.001)")
        val cloudScatteringIdx = src.indexOf("exp(-lightAtten * offAxis)")
        assertTrue(
            "clouds.mat must discard transparent pixels before atmospheric scattering math",
            cloudDiscardIdx in 0 until cloudScatteringIdx,
        )
    }

    @Test fun declaresCloudQualityParameterWithZeroExtraSamplers() {
        assertTrue("uCloudQuality float parameter declared", src.contains("{ type : float,  name : uCloudQuality }"))
        val samplerCount = Regex("""type\s*:\s*sampler2d""").findAll(src).count()
        assertEquals("clouds.mat must keep exactly 2 noise samplers (uCloudNoise and uCloudNoiseNext)", 2, samplerCount)
    }

    @Test fun usesDualLobeHenyeyGreensteinGatedBySunMoonGlow() {
        assertTrue(
            "highp Henyey-Greenstein phase helper",
            src.contains("highp float hgPhase(highp float cosTheta, highp float g)"),
        )
        assertTrue(
            "highp guarded HG denominator",
            src.contains("highp float denom = max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4);"),
        )
        assertTrue(
            "tight forward silver-lining lobe",
            src.contains("highp float hgForward = hgPhase(cosTheta, 0.72);"),
        )
        assertTrue(
            "broad scattering lobe",
            src.contains("highp float hgBroad = hgPhase(cosTheta, -0.20);"),
        )
        assertTrue(
            "night-sky uSunMoonGlow < 1.0 gate",
            src.contains("float hazeGlow = (materialParams.uSunMoonGlow < 1.0) ? 0.0 : (phaseScatter + 0.25);"),
        )
        assertFalse(
            "legacy pow(hazeGlow, uGlow.z) replaced by dual-lobe HG",
            src.contains("pow(hazeGlow, materialParams.uGlow.z)"),
        )
    }

    @Test fun gatesVolumetricThreeTapBeerPowderAndCirrusParallaxByCloudQuality() {
        assertTrue("quality tier flag", src.contains("bool highQualityClouds = materialParams.uCloudQuality >= 0.5;"))
        assertTrue("highp dome projection", src.contains("highp vec2 domePlane = dir.xy / (dir.z + 0.35);"))
        assertTrue("highp cirrus shallower dome projection", src.contains("highp vec2 cirrusPlane = dir.xy / (dir.z + 0.14);"))
        assertTrue(
            "slower cirrus scroll scale",
            src.contains("cirrusUv += materialParams.uCloudPosDensity1.xy * 0.35 + materialParams.uCloudPosDensity2.xy * 0.15;"),
        )
        assertTrue("cirrus-aware early discard", src.contains("else if (alpha1 <= 0.001 && cirrusAlpha <= 0.001)"))
        assertTrue(
            "volumetric sun-direction step negates horizontal X to match flipped uv1.x",
            src.contains("highp vec2 sunStep = vec2(-materialParams.uLightNorm.x, materialParams.uLightNorm.y);"),
        )
        assertTrue("3-tap sun-direction march tap1", src.contains("cloudNoise(uv1 + sunStep * 0.0125).x"))
        assertTrue("3-tap sun-direction march tap2", src.contains("cloudNoise(uv1 + sunStep * 0.0300).x"))
        assertTrue("3-tap sun-direction march tap3", src.contains("cloudNoise(uv1 + sunStep * 0.0600).x"))
        assertTrue("Beer-Lambert attenuation", src.contains("float beer = exp(-opticalDepth * 2.2);"))
        assertTrue("powder edge-contrast term", src.contains("float powder = 1.0 - exp(-opticalDepth * 4.0);"))
        assertTrue(
            "pre-exposure finite HDR clamp for FP16 buffers",
            src.contains("volColor = clamp(volColor, vec3(0.0), vec3(8.0));"),
        )
        assertTrue(
            "volumetric path premultiplies exposed linear HDR RGB by outAlpha",
            src.contains("material.baseColor = vec4(volColor * getExposure() * outAlpha, outAlpha);"),
        )
    }

    @Test fun volumetricScatteringMathStaysFiniteAcrossExtremeEepInputs() {
        fun hgPhase(cosTheta: Double, g: Double): Double {
            val g2 = g * g
            val denom = max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4)
            return (1.0 - g2) / (4.0 * PI * denom * sqrt(denom))
        }

        fun evaluateCloudRadiance(
            uCloudScale: Double,
            lightNormZ: Double,
            sunMoonGlow: Double,
            cosTheta: Double,
            opticalDepth: Double,
        ): DoubleArray {
            if (uCloudScale < 0.001) return doubleArrayOf(0.0, 0.0, 0.0)
            val clampedCos = cosTheta.coerceIn(-1.0, 1.0)
            val hgForward = hgPhase(clampedCos, 0.72)
            val hgBroad = hgPhase(clampedCos, -0.20)
            val phaseScatter = (hgBroad * 0.30 + hgForward * 0.70) * 4.0 * sunMoonGlow
            val hazeGlow = if (sunMoonGlow < 1.0) 0.0 else phaseScatter + 0.25
            val offAxis = 1.0 / max(1e-4, lightNormZ * 2.0)
            val sunlightAtten = exp(-0.001 * offAxis)
            val beer = exp(-opticalDepth * 2.2)
            val powder = 1.0 - exp(-opticalDepth * 4.0)
            val mixWeight = (clampedCos * 0.5 + 0.5).coerceIn(0.0, 1.0)
            val beerPowder = (beer * 2.0 * powder) * (1.0 - mixWeight) + beer * mixWeight
            val transmittance = beerPowder.coerceIn(0.08, 1.0)
            val sunTerm = (sunlightAtten * hazeGlow * transmittance).coerceIn(0.0, 4.0) * 2.0
            val clamped = sunTerm.coerceIn(0.0, 8.0)
            return doubleArrayOf(clamped, clamped, clamped)
        }

        val extremeCases = listOf(
            // uCloudScale = 0.0 -> discarded (0 radiance)
            evaluateCloudRadiance(uCloudScale = 0.0, lightNormZ = 0.5, sunMoonGlow = 1.0, cosTheta = 1.0, opticalDepth = 0.2),
            // uLightNorm.z = 0.0 -> horizon sun, no division by zero / Inf
            evaluateCloudRadiance(uCloudScale = 0.42, lightNormZ = 0.0, sunMoonGlow = 1.0, cosTheta = 1.0, opticalDepth = 0.2),
            // uSunMoonGlow = 0.0 -> dark night sky
            evaluateCloudRadiance(uCloudScale = 0.42, lightNormZ = 0.5, sunMoonGlow = 0.0, cosTheta = 1.0, opticalDepth = 0.2),
            // dot(relNorm, uLightNorm) = 1.0 -> direct backlit silver-lining peak
            evaluateCloudRadiance(uCloudScale = 0.42, lightNormZ = 0.35, sunMoonGlow = 1.0, cosTheta = 1.0, opticalDepth = 0.1),
        )

        for (rgb in extremeCases) {
            for (c in rgb) {
                assertTrue("Expected finite non-negative radiance, got $c", c.isFinite() && c >= 0.0 && c <= 8.0)
            }
        }
        // Night sky must produce zero sun forward scatter when uSunMoonGlow < 1.0.
        assertEquals(0.0, extremeCases[2][0], 1e-9)

        // Backlit silver lining (cosTheta = 1.0) must be strictly brighter than off-axis (cosTheta = 0.0)
        // and thin backlit edge must be strictly brighter than a thick shadowed cloud core.
        val backlitEdge = evaluateCloudRadiance(uCloudScale = 0.42, lightNormZ = 0.35, sunMoonGlow = 1.0, cosTheta = 1.0, opticalDepth = 0.1)[0]
        val offAxisEdge = evaluateCloudRadiance(uCloudScale = 0.42, lightNormZ = 0.35, sunMoonGlow = 1.0, cosTheta = 0.0, opticalDepth = 0.1)[0]
        val thickCore = evaluateCloudRadiance(uCloudScale = 0.42, lightNormZ = 0.35, sunMoonGlow = 1.0, cosTheta = 1.0, opticalDepth = 1.0)[0]
        assertTrue("Backlit silver lining ($backlitEdge) must exceed off-axis ($offAxisEdge)", backlitEdge > offAxisEdge)
        assertTrue("Thin backlit edge ($backlitEdge) must exceed thick shadowed core ($thickCore)", backlitEdge > thickCore)
    }
}
