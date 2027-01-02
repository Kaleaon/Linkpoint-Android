package app.linkpoint.viewer.world

import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.scene.FilamentAerialFogPlan
import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.pow

/**
 * Water fog — the underwater look for objects seen through water (design
 * §6, underwater bullet; session 247, all-effects audit E-4). Because
 * Filament disables view fog underwater and has no fullscreen underwater
 * fog pass, the trunk applies per-material world-space water fog across
 * `prim_blend.mat`, `prim_lit.mat`, `prim_lit_mask.mat`, `prim_lit_blend.mat`,
 * `terrain.mat`, and opaque/masked unlit prims. Both lit and unlit use spectral
 * absorption on their respective output paths; HUD fog stays neutral through runtime binding.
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
        val dir = materialsDir()
        val f = File(dir, name)
        assertTrue("$name missing under $dir", f.isFile)
        return MatFileParser.expandIncludes(f.readText()) { includePath ->
            File(File(dir, "include"), includePath).takeIf { it.isFile }?.readText()
                ?: File(dir, includePath).takeIf { it.isFile }?.readText()
        }
    }

    private val blend get() = mat("prim_blend.mat")
    private val blend2Pass get() = mat("prim_blend_2pass.mat")
    private val masked get() = mat("prim_lit_mask.mat")
    private val litBlend get() = mat("prim_lit_blend.mat")
    private val litBlend2Pass get() = mat("prim_lit_blend_2pass.mat")
    private val terrain get() = mat("terrain.mat")
    private val opaqueLit get() = mat("prim_lit.mat")
    private val opaqueUnlit get() = mat("prim.mat")

    private val maskedUnlit get() = mat("prim_mask.mat")

    private val unlitFoggedMaterials get() = listOf(
        "prim.mat" to opaqueUnlit,
        "prim_mask.mat" to maskedUnlit,
        "prim_blend.mat" to blend,
        "prim_blend_2pass.mat" to blend2Pass,
    )

    private val spectralFoggedMaterials get() = listOf(
        "prim_lit.mat" to opaqueLit,
        "prim_lit_mask.mat" to masked,
        "prim_lit_blend.mat" to litBlend,
        "prim_lit_blend_2pass.mat" to litBlend2Pass,
        "terrain.mat" to terrain,
    )

    private val foggedMaterials get() = unlitFoggedMaterials + spectralFoggedMaterials

    // The NoClip inscatter core (waterFogF.glsl:40-73) is shared across
    // both unlit and lit materials; spectral application is asserted separately.
    private val noClipLines = listOf(
        "float t1 = -kd * pow(0.98, ks * e0);",
        "float t2 = kd + ks * es;",
        "float t3 = pow(0.98, t2 * l) - 1.0;",
        "float inscatter = abs(t2) < 1e-4 ? t1 * l * log(0.98) : t1 / t2 * t3;",
        "float L = pow(clamp(inscatter, 0.0, 1.0), 1.0 / 1.7);",
    )

    @Test fun fogParametersDeclaredInAllFoggedMaterials() {
        for ((name, src) in foggedMaterials) {
            assertTrue("$name: fog colour", src.contains("{ type : float3, name : uWaterFogColor }"))
            assertTrue("$name: density", src.contains("{ type : float,  name : uWaterFogDensity }"))
            assertTrue("$name: KS", src.contains("{ type : float,  name : uWaterFogKS }"))
            assertTrue("$name: height", src.contains("{ type : float,  name : uWaterHeight, precision : high }"))
            assertFalse("$name: must not declare uEyePos", src.contains("uEyePos"))
            assertTrue("$name: reads built-in world camera position in highp", src.contains("highp vec3 eyePos = getWorldCameraPosition();"))
        }
    }

    @Test fun noClipCoreIdenticalInAllFoggedMaterials() {
        for ((name, src) in foggedMaterials) {
            for (line in noClipLines) {
                assertTrue("$name: $line", src.contains(line))
            }
        }
        for ((name, src) in unlitFoggedMaterials) {
            assertTrue("$name: Beer-Lambert transmittance", src.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"))
            assertFalse("$name: must not write an intermediate baseColor tint", src.contains("material.baseColor.rgb *= spectralTint;"))
        }
        val spectralTerms = listOf(
            "Beer-Lambert transmittance" to "vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));",
            "spectral transmittance maximum" to "float D = max(beerTrans.r, max(beerTrans.g, beerTrans.b));",
            "spectral normalization" to "vec3 spectralTint = beerTrans / max(D, 1e-4);",
            "filtered diffuse" to "material.baseColor.rgb *= spectralTint;",
            "filtered emissive" to "material.emissive.rgb *= spectralTint;",
            "filtered post-light contribution" to "postAdd *= spectralTint;",
        )
        for ((name, src) in spectralFoggedMaterials) {
            for ((label, snippet) in spectralTerms) {
                assertTrue("$name: $label", src.contains(snippet))
            }
        }
    }

    @Test fun signedExtinctionMatchesCpuReferenceForUpwardAndNearZeroRays() {
        // Mirror the shader's exact float formula for upward underwater rays (t2 < 0)
        // and the near-zero boundary (abs(t2) < 1e-4) against WaterFog.waterFogViewNoClip.
        val fogColor = doubleArrayOf(0.0156, 0.149, 0.2509)
        val waterHeight = 20.0
        val eyePos = doubleArrayOf(0.0, 0.0, 5.0)
        val kd = 1.0
        val ks = 2.0

        fun shaderInscatterL(fragPos: DoubleArray): Double {
            val dx = fragPos[0] - eyePos[0]
            val dy = fragPos[1] - eyePos[1]
            val dz = fragPos[2] - eyePos[2]
            val rayLen = kotlin.math.sqrt(dx * dx + dy * dy + dz * dz)
            val es = -(dz / rayLen)
            val e0 = (waterHeight - eyePos[2]).coerceAtLeast(0.0)
            val l = rayLen.coerceAtLeast(0.1)
            val t1 = -kd * 0.98.pow(ks * e0)
            val t2 = kd + ks * es
            val t3 = 0.98.pow(t2 * l) - 1.0
            val inscatter = if (abs(t2) < 1e-4) t1 * l * ln(0.98) else t1 / t2 * t3
            return inscatter.coerceIn(0.0, 1.0).pow(1.0 / 1.7)
        }

        // Case 1: Steep upward underwater ray -> view.z = +1, es = -1, t2 = 1.0 - 2.0 = -1.0 < 0.
        val upwardFrag = doubleArrayOf(0.0, 0.0, 19.0)
        val upwardRef = WaterFog.waterFogViewNoClip(upwardFrag, eyePos, waterHeight, kd, ks, fogColor)
        val upwardL = shaderInscatterL(upwardFrag)
        val linearB = upwardRef.rgb[2] / upwardL
        assertTrue("Upward ray inscatter L must be finite and positive", upwardL.isFinite() && upwardL > 0.0)
        assertEquals(upwardRef.rgb[2], linearB * upwardL, 1e-9)

        // Verify the old positive clamp max(t2, 1e-4) would have under-estimated upward inscatter.
        val e0 = waterHeight - eyePos[2]
        val lUp = 14.0
        val t1 = -kd * 0.98.pow(ks * e0)
        val clampedL = ((t1 / 1e-4) * (0.98.pow(1e-4 * lUp) - 1.0)).coerceIn(0.0, 1.0).pow(1.0 / 1.7)
        assertTrue(
            "Signed negative t2 ($upwardL) must exceed positive-clamped t2 ($clampedL)",
            upwardL > clampedL,
        )

        // Case 2: Exact zero boundary -> view.z = +0.5, es = -0.5, t2 = 1.0 + 2.0 * (-0.5) = 0.0.
        val horizonDist = 10.0
        val zeroFrag = doubleArrayOf(horizonDist * kotlin.math.sqrt(3.0) / 2.0, 0.0, eyePos[2] + horizonDist * 0.5)
        val zeroRef = WaterFog.waterFogViewNoClip(zeroFrag, eyePos, waterHeight, kd, ks, fogColor)
        val zeroL = shaderInscatterL(zeroFrag)
        assertTrue("Exact t2 == 0 inscatter must be finite and positive", zeroL.isFinite() && zeroL > 0.0)
        assertEquals(zeroRef.rgb[2], linearB * zeroL, 1e-9)

        // Case 3: Continuity and monotonicity across t2 = +2e-4 -> +5e-5 -> 0 -> -5e-5 -> -2e-4.
        val samples = listOf(2e-4, 5e-5, 0.0, -5e-5, -2e-4).map { targetT2 ->
            val targetViewZ = (kd - targetT2) / ks
            val xy = horizonDist * kotlin.math.sqrt(1.0 - targetViewZ * targetViewZ)
            val frag = doubleArrayOf(xy, 0.0, eyePos[2] + horizonDist * targetViewZ)
            val ref = WaterFog.waterFogViewNoClip(frag, eyePos, waterHeight, kd, ks, fogColor)
            val lVal = shaderInscatterL(frag)
            assertTrue("t2=$targetT2 must produce finite L", lVal.isFinite() && lVal > 0.0)
            assertEquals("t2=$targetT2 must match CPU reference", ref.rgb[2], linearB * lVal, 1e-9)
            lVal
        }
        // As t2 decreases from +2e-4 to -2e-4, upward scattering stays smooth and non-decreasing.
        for (i in 0 until samples.lastIndex) {
            assertTrue(
                "Expected monotonic non-decreasing inscatter across t2=0: ${samples[i]} <= ${samples[i + 1]}",
                samples[i] <= samples[i + 1] + 1e-6,
            )
        }
    }

    @Test fun planeGateAndEyeTermsInAllFoggedMaterials() {
        val requiredTerms = listOf(
            "plane gate" to "fragPos.z > materialParams.uWaterHeight",
            "es" to "float es = -view.z;",
            "e0" to "float e0 = max(materialParams.uWaterHeight - eyePos.z, 0.0);",
            "entry mix" to "mix(eyePos + view * t, eyePos, step(eyePos.z, materialParams.uWaterHeight))",
            "path clamp" to "float l = max(depth, 0.1);",
            "fog colour linearised" to "srgbToLinear(materialParams.uWaterFogColor)",
        )
        for ((name, src) in foggedMaterials) {
            for ((label, snippet) in requiredTerms) {
                assertTrue("$name: $label", src.contains(snippet))
            }
        }
    }

    @Test fun unlitFogRunsInLinearSpaceWithoutGammaRoundTrip() {
        // The unlit blend path computes albedo, lighting, and underwater fog in
        // linear scene-referred space, applying linearToSrgb only when
        // uOutputLinear <= 0.5 (post-off HUD view), then premultiplying by c.a.
        assertTrue(blend.contains("depthWrite : false"))
        assertFalse(blend.contains("vec3(1.0 / 2.2)"))
        assertTrue(blend.contains("highp vec3 fragPos = getWorldPosition();"))
        assertFalse(blend.contains("vec3 waterFog("))
        val fogIndex = blend.indexOf("finalColor = finalColor * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;")
        val outputIndex = blend.indexOf("vec3 outColor = materialParams.uOutputLinear > 0.5 ? finalColor : linearToSrgb(finalColor);")
        val premultiplyIndex = blend.indexOf("material.baseColor = vec4(outColor * c.a, c.a);")
        assertTrue("Unlit underwater fog precedes output conversion and premultiplication", fogIndex >= 0 && outputIndex > fogIndex && premultiplyIndex > outputIndex)
    }

    @Test fun transparentAndParticleMaterialsPremultiplyAlphaAndStaySyncedWithAssets() {
        val particle = mat("particle.mat")
        val particleAdd = mat("particle_add.mat")
        assertTrue("prim_blend.mat must disable depthWrite", blend.contains("depthWrite : false"))
        assertTrue("particle.mat must premultiply exposed RGB by alpha", particle.contains("material.baseColor = vec4(c.rgb * getExposure() * c.a, c.a);"))
        assertTrue("particle_add.mat must weight exposed additive RGB by alpha", particleAdd.contains("material.baseColor = vec4(c.rgb * getExposure() * c.a, c.a);"))

        val prop = System.getProperty("linkpoint.generated.materials.dir")
        val assetsMaterialsDir = listOfNotNull(
            prop?.let { File(it) },
            File("build/generated/assets/materials"),
            File("app/build/generated/assets/materials"),
            File("../app/build/generated/assets/materials"),
            File("src/main/assets/materials"),
            File("app/src/main/assets/materials"),
            File("../app/src/main/assets/materials"),
        ).firstOrNull { it.isDirectory }
            ?: throw AssertionError("generated assets/materials dir not found")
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

    @Test fun maskedAndLitBlendFogLiveInsideMaterialWithCorrectPostLightingBlending() {
        // Filament strips any custom `void postLighting(...)` fragment function;
        // underwater fog must execute inside `material(inout MaterialInputs)`.
        for ((name, src) in spectralFoggedMaterials) {
            assertFalse("$name must not define uninvoked postLighting()", src.contains("void postLighting("))
        }

        // Opaque lit, masked lit, and terrain: postLightingBlending : transparent
        // blends `post.rgb + lit.rgb * (1 - post.a)` = `(lit + postAdd) * D + fogAdd`.
        for ((name, src) in listOf("prim_lit.mat" to opaqueLit, "prim_lit_mask.mat" to masked, "terrain.mat" to terrain)) {
            assertTrue("$name: postLightingBlending : transparent", src.contains("postLightingBlending : transparent,"))
            assertTrue(
                "$name: above-water postLightingColor",
                src.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"),
            )
            assertTrue(
                "$name: underwater postLightingColor blends (lit + postAdd) * D + fogAdd",
                src.contains("(postAdd * D + srgbToLinear(materialParams.uWaterFogColor) * L) * exposure,") &&
                    src.contains("clamp(1.0 - D, 0.0, 1.0)"),
            )
        }

        // Blended lit (core and extended, single-pass and two-pass): postLightingBlending : add
        // preserves translucent alpha; compute postAdd (projector + amblit + optional box-probe)
        // BEFORE the fog branches, then attenuate baseColor/emissive/reflectance/clearCoat/
        // sheenColor/diffuseTransmissionColor/postAdd inside both above-water and underwater
        // branches and add premultiplied fog in-scatter.
        val litBlendShaders = listOf(
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_ext_blend.mat",
            "prim_lit_ext_blend_2pass.mat",
            "prim_lit_ext_fl2_blend.mat",
            "prim_lit_ext_fl2_blend_2pass.mat",
            "prim_lit_ext_fl3_blend.mat",
            "prim_lit_ext_fl3_blend_2pass.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
            "prim_lit_ext_proj_blend.mat",
            "prim_lit_ext_proj_blend_2pass.mat",
        )
        val discoveredAddBlendShaders = materialsDir()
            .listFiles { f -> f.isFile && f.extension == "mat" }
            .orEmpty()
            .filter { it.readText().contains("postLightingBlending : add,") }
            .map { it.name }
            .sorted()
        assertEquals(
            "All postLightingBlending : add shaders must be covered by translucent lit fog checks",
            litBlendShaders.sorted(),
            discoveredAddBlendShaders,
        )

        val probeEnabledBlendShaders = setOf(
            "prim_lit_blend.mat",
            "prim_lit_blend_2pass.mat",
            "prim_lit_ext_fl2_blend.mat",
            "prim_lit_ext_fl2_blend_2pass.mat",
            "prim_lit_ext_fl3_blend.mat",
            "prim_lit_ext_fl3_blend_2pass.mat",
            "prim_lit_ext_probe_blend.mat",
            "prim_lit_ext_probe_blend_2pass.mat",
        )
        val blendRequiredStatements = listOf(
            "postLightingBlending : add," to "postLightingBlending : add",
            "material.baseColor.rgb *= aerialTrans;" to "scales baseColor.rgb by aerialTrans",
            "material.emissive.rgb *= aerialTrans;" to "scales emissive.rgb by aerialTrans",
            "material.reflectance *= sqrt(aerialTrans);" to "scales reflectance by sqrt(aerialTrans)",
            "material.clearCoat *= aerialTrans;" to "scales clearCoat by aerialTrans",
            "material.sheenColor *= aerialTrans;" to "scales sheenColor by aerialTrans",
            "material.diffuseTransmissionColor *= aerialTrans;" to "scales diffuseTransmissionColor by aerialTrans",
            "postAdd *= aerialTrans;" to "scales postAdd by aerialTrans above water",
            "material.baseColor.rgb *= D;" to "scales baseColor.rgb by D",
            "material.emissive.rgb *= D;" to "scales emissive.rgb by D",
            "material.reflectance *= sqrt(D);" to "scales reflectance by sqrt(D)",
            "material.clearCoat *= D;" to "scales clearCoat by D",
            "material.sheenColor *= beerTrans;" to "scales sheenColor by beerTrans",
            "material.diffuseTransmissionColor *= beerTrans;" to "scales diffuseTransmissionColor by beerTrans",
            "postAdd *= D;" to "scales postAdd by D once underwater",
            "waterFogAdd = srgbToLinear(materialParams.uWaterFogColor) * L * c.a;" to "premultiplied underwater fog in-scatter",
            "material.postLightingColor = vec4((postAdd + waterFogAdd) * getExposure(), 0.0);" to "adds exposed postAdd + waterFogAdd with alpha 0.0",
        )
        for (name in litBlendShaders) {
            val src = mat(name)
            for ((snippet, desc) in blendRequiredStatements) {
                assertTrue("$name: $desc", snippet in src)
            }
            assertEquals("$name: postAdd *= D must appear exactly once", 1, src.split("postAdd *= D;").size - 1)
            assertFalse("$name: must not double-attenuate postAdd by D", "postAdd * D" in src)
            assertFalse(
                "$name: must scale diffuseTransmissionColor rather than diffuseTransmission",
                "material.diffuseTransmission *=" in src,
            )

            val blendOrderedMilestones = buildList {
                add("postAdd += amblitTerm;")
                if (name in probeEnabledBlendShaders) {
                    add("material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);")
                }
                add("if (fragPos.z > materialParams.uWaterHeight)")
                add("material.clearCoat *= aerialTrans;")
                add("material.sheenColor *= aerialTrans;")
                add("material.diffuseTransmissionColor *= aerialTrans;")
                add("} else {")
                add("material.baseColor.rgb *= D;")
                add("material.reflectance *= sqrt(D);")
                add("material.clearCoat *= D;")
                add("material.sheenColor *= beerTrans;")
                add("material.diffuseTransmissionColor *= beerTrans;")
                add("postAdd *= D;")
                add("material.postLightingColor = vec4((postAdd + waterFogAdd) * getExposure(), 0.0);")
            }

            var prevIdx = -1
            for (milestone in blendOrderedMilestones) {
                val idx = src.indexOf(milestone, startIndex = (prevIdx + 1).coerceAtLeast(0))
                assertTrue("$name: expected '$milestone' after index $prevIdx (found $idx)", idx > prevIdx)
                prevIdx = idx
            }
        }
    }

    @Test fun opaqueUnlitMaterialsUseSharedSpectralFogWithoutLitOnlyFields() {
        // World opaque and masked unlit prims receive shared fog; HUDs using those shaders
        // receive neutral uniforms at runtime (covered by ParticleAndUnlitPrimFogTest).
        for ((name, src) in listOf("prim.mat" to opaqueUnlit, "prim_mask.mat" to maskedUnlit)) {
            assertTrue("$name: fog colour param", src.contains("{ type : float3, name : uWaterFogColor }"))
            assertTrue("$name: spectral fog transmittance", src.contains("vec3 beerTrans = exp(-l * kd * vec3(0.045, 0.0202, 0.014));"))
            assertTrue("$name: underwater fog applied before output", src.contains("finalColor = finalColor * beerTrans + srgbToLinear(materialParams.uWaterFogColor) * L;"))
            assertFalse("$name: no duplicated inline waterFog", src.contains("waterFog("))
            assertFalse("$name: no lit-only amblit field", src.contains("materialParams.uAmblitLightDir"))
            assertFalse("$name: no lit-only emissive field", src.contains("material.emissive"))
            assertFalse("$name: no lit-only post-add term", src.contains("postAdd"))
        }
    }

    private fun worldSource(name: String): String {
        val candidates = listOf(
            File("../world/src/main/kotlin/app/linkpoint/viewer/world/$name"),
            File("world/src/main/kotlin/app/linkpoint/viewer/world/$name"),
        )
        val f = candidates.firstOrNull { it.isFile }
            ?: throw AssertionError("$name not found; tried: ${candidates.joinToString()}")
        val files = when (f.name) {
            "WorldRenderer.kt" -> f.parentFile?.listFiles { it.name.startsWith("WorldRenderer") && it.name.endsWith(".kt") }?.sortedBy { it.name } ?: listOf(f)

            "Materials.kt" -> f.parentFile?.listFiles {
                (it.name.startsWith("Materials") || it.name.startsWith("Material")) && it.name.endsWith(".kt")
            }?.sortedBy { it.name } ?: listOf(f)

            else -> listOf(f)
        }
        return files.joinToString("\n") { it.readText() }
    }

    @Test fun fogDirtyCheckSkipsBroadcastsAcrossCameraMovement() {
        val cache = WaterFogStateCache()
        val lighting = Lighting(
            fogColor = floatArrayOf(0.02f, 0.15f, 0.25f),
            fogDensity = 2.0f,
            fogKS = 1.2f,
            waterHeight = 20.0f,
        )
        val instanceCount = 128
        var setParameterCalls = 0
        fun simulateRefog(l: Lighting) {
            if (!cache.updateIfChanged(l)) return
            // Four uniforms per instance: uWaterFogColor, uWaterFogDensity, uWaterFogKS, uWaterHeight.
            setParameterCalls += instanceCount * 4
        }

        // First frame initializes all instances (4 uniforms per instance).
        simulateRefog(lighting)
        assertTrue("Cache should be ready after first refog", cache.ready)
        assertEquals(instanceCount * 4, setParameterCalls)

        // Simulate 60 frames of continuous camera movement while environment fog stays constant.
        val callsBeforeMovement = setParameterCalls
        repeat(60) {
            simulateRefog(lighting)
        }
        assertEquals(
            "Camera movement with constant environment fog must push 0 fog uniforms",
            0,
            setParameterCalls - callsBeforeMovement,
        )

        // Crossing the water plane changes modified fogDensity and must trigger a broadcast.
        lighting.fogDensity = 0.5f
        simulateRefog(lighting)
        assertEquals(instanceCount * 4, setParameterCalls - callsBeforeMovement)

        // Subsequent frames at the new underwater fog state skip broadcasts again.
        val callsAfterUnderwater = setParameterCalls
        repeat(10) { simulateRefog(lighting) }
        assertEquals(0, setParameterCalls - callsAfterUnderwater)

        // Changing fogColor, fogKS, or waterHeight each invalidate the cache.
        lighting.fogColor = floatArrayOf(0.05f, 0.20f, 0.30f)
        assertTrue("fogColor change invalidates cache", cache.updateIfChanged(lighting))
        assertFalse("unchanged fogColor skips broadcast", cache.updateIfChanged(lighting))

        lighting.fogKS = 2.5f
        assertTrue("fogKS change invalidates cache", cache.updateIfChanged(lighting))
        assertFalse("unchanged fogKS skips broadcast", cache.updateIfChanged(lighting))

        lighting.waterHeight = 25.0f
        assertTrue("waterHeight change invalidates cache", cache.updateIfChanged(lighting))
        assertFalse("unchanged waterHeight skips broadcast", cache.updateIfChanged(lighting))
    }

    @Test fun materialsAndWorldRendererAvoidPerFrameEyeFogBroadcasts() {
        val materialsSrc = worldSource("Materials.kt")
        assertFalse("Materials.kt must not track lastFogEye", materialsSrc.contains("lastFogEye"))
        assertFalse("Materials.kt must not set uEyePos", materialsSrc.contains("\"uEyePos\""))
        assertTrue("Materials.kt refog takes only Lighting", materialsSrc.contains("fun refog(l: Lighting)"))

        val applyStart = materialsSrc.indexOf("fun applyPrimWaterFog(")
        val applyEnd = materialsSrc.indexOf("}", applyStart)
        assertTrue("applyPrimWaterFog located", applyStart in 0 until applyEnd)
        val applyBody = materialsSrc.substring(applyStart, applyEnd)
        val setParamCount = Regex("""mi\.setParameter\(""").findAll(applyBody).count()
        assertEquals("applyPrimWaterFog must push exactly 4 uniforms", 4, setParamCount)

        val worldRendererSrc = worldSource("WorldRenderer.kt")
        assertFalse("WorldRenderer.kt must not pass camPos to materials.refog", worldRendererSrc.contains("materials.refog(lighting, camPos)"))
        // syncLights/syncEnvironment bodies live in extracted delegates
        // (WorldRendererAvatarEffectsDelegate / WorldRendererEnvironmentDelegate),
        // concatenated into worldRendererSrc by worldSource(); the WorldRenderer
        // one-line internal delegates are not the bodies under test.
        val syncLightsStart = worldRendererSrc.indexOf("\n    fun syncLights(")
        val syncLightsEnd = worldRendererSrc.indexOf("private fun createLightEntity(", syncLightsStart)
        assertTrue("syncLights located", syncLightsStart in 0 until syncLightsEnd)
        assertFalse(
            "WorldRenderer.syncLights must not call materials.refog",
            worldRendererSrc.substring(syncLightsStart, syncLightsEnd).contains("materials.refog("),
        )
        val syncEnvStart = worldRendererSrc.indexOf("\n    fun syncEnvironment(")
        val syncEnvEnd = worldRendererSrc.indexOf("\n    fun syncSunShadows(", syncEnvStart)
        assertTrue("syncEnvironment located", syncEnvStart in 0 until syncEnvEnd)
        assertTrue(
            "WorldRenderer.syncEnvironment must call materials.refog(lighting)",
            worldRendererSrc.substring(syncEnvStart, syncEnvEnd).contains("materials.refog(lighting)"),
        )
    }

    @Test fun aerialFogStateCacheDirtyGatesBroadcastsAndHighAltitudeFalloffClearsSkyboxes() {
        val cache = AerialFogStateCache()
        val plan = FilamentAerialFogPlan(
            enabled = true,
            density = 0.010f,
            heightFalloff = 0.018f,
            startDistance = 36f,
            maxOpacity = 0.88f,
            colorR = 0.55f,
            colorG = 0.68f,
            colorB = 0.85f,
            inscatterR = 1.0f,
            inscatterG = 0.90f,
            inscatterB = 0.72f,
            inscatterPower = 6.5f,
        )
        val sunDir = floatArrayOf(0.5f, 0.5f, 0.7071f)

        assertTrue("First aerial fog update must push uniforms", cache.updateIfChanged(plan, sunDir))
        assertFalse("Unchanged aerial fog frame must skip uniform broadcast", cache.updateIfChanged(plan, sunDir))
        assertTrue(
            "Changed heightFalloff must invalidate aerial fog cache",
            cache.updateIfChanged(plan.copy(heightFalloff = 0.025f), sunDir),
        )
        assertFalse("Unchanged updated falloff skips broadcast", cache.updateIfChanged(plan.copy(heightFalloff = 0.025f), sunDir))
        assertTrue(
            "Disabling aerial fog must invalidate cache and zero density",
            cache.updateIfChanged(plan.copy(enabled = false), sunDir),
        )
        assertEquals(0f, cache.density, 0f)
        assertEquals(0f, cache.maxOpacity, 0f)

        // Verify Z-up exponential height falloff math matching pbr_aerial_fog.glsl.
        val waterHeight = 20.0
        fun evalAerialFogFactor(eyeZ: Double, fragZ: Double, dist: Double): Double {
            val airStartZ = maxOf(eyeZ, waterHeight)
            val tWater = if (eyeZ < waterHeight) {
                ((waterHeight - eyeZ) / maxOf(fragZ - eyeZ, 1e-5)).coerceIn(0.0, 1.0)
            } else {
                0.0
            }
            val airDist = dist * (1.0 - tWater)
            val avgAlt = maxOf(0.5 * (airStartZ + fragZ) - waterHeight, 0.0)
            val heightAtten = exp(-avgAlt * plan.heightFalloff.toDouble())
            val effDist = maxOf(airDist - plan.startDistance.toDouble(), 0.0)
            return (1.0 - exp(-effDist * plan.density.toDouble() * heightAtten)).coerceIn(0.0, plan.maxOpacity.toDouble())
        }

        val groundHorizonFog = evalAerialFogFactor(eyeZ = 22.0, fragZ = 22.0, dist = 250.0)
        assertTrue("Ground-level distant horizon should blend strongly (> 0.75, no 0.45 wall), got $groundHorizonFog", groundHorizonFog > 0.75)

        val skybox500mFog = evalAerialFogFactor(eyeZ = 500.0, fragZ = 500.0, dist = 250.0)
        val skybox2000mFog = evalAerialFogFactor(eyeZ = 2000.0, fragZ = 2000.0, dist = 250.0)
        val skybox4000mFog = evalAerialFogFactor(eyeZ = 4000.0, fragZ = 4000.0, dist = 250.0)
        assertTrue("500m Z skybox must have near-zero ground haze (< 0.01), got $skybox500mFog", skybox500mFog < 0.01)
        assertTrue("2000m Z skybox must have near-zero ground haze (< 1e-6), got $skybox2000mFog", skybox2000mFog < 1e-6)
        assertEquals("4000m Z skybox must have zero ground haze", 0.0, skybox4000mFog, 1e-9)
    }

    @Test fun waterSurfacesIncludeAerialFogAndRegisterWithMaterials() {
        val requiredWaterSnippets = listOf(
            "declares uAerialFogParams" to "{ type : float4, name : uAerialFogParams }",
            "declares uAerialFogColor" to "{ type : float3, name : uAerialFogColor }",
            "declares uAerialFogInscatterColor" to "{ type : float3, name : uAerialFogInscatterColor }",
            "declares uAerialFogLightDirPower" to "{ type : float4, name : uAerialFogLightDirPower }",
            "evaluates pbr_aerial_fog.glsl from highp vWorld.xyz" to "highp vec3 fragPos = vWorld.xyz;",
            "evaluates shared aerial fog density gate" to "if (aerialDensity > 1e-5)",
        )
        for (name in listOf("water.mat", "water_lit.mat")) {
            val expanded = mat(name)
            val parsed = MatFileParser.parse(expanded)
            for ((label, snippet) in requiredWaterSnippets) {
                assertTrue("$name $label", expanded.contains(snippet))
            }
            assertTrue("$name filters unused Filament view fog variant", parsed.variantFilter.any { it == "fog" })
            assertFalse("$name keeps ssr unfiltered", parsed.variantFilter.any { it == "ssr" })
        }

        val driverSrc = worldSource("WaterMaterialDriver.kt")
        val requiredDriverCalls = listOf(
            "WaterMaterialDriver must register waterMi in aerialFogOnlyInstances" to
                "materials.registerAerialFogOnlyInstance(waterMi)",
            "WaterMaterialDriver must register waterLitMi in aerialFogOnlyInstances" to
                "materials.registerAerialFogOnlyInstance(litMi)",
            "WaterMaterialDriver must unregister waterMi before destruction" to
                "materials.unregisterAerialFogOnlyInstance(waterMi)",
            "WaterMaterialDriver must unregister waterLitMi before destruction" to
                "materials.unregisterAerialFogOnlyInstance(litMi)",
            "WaterMaterialDriver must unregister nullable waterLitMi before destruction" to
                "waterLitMi?.let { materials.unregisterAerialFogOnlyInstance(it) }",
        )
        for ((message, call) in requiredDriverCalls) {
            assertTrue(message, driverSrc.contains(call))
        }
    }

    @Test fun worldDistanceCoordinatesAndTimeUseHighpAcrossAllMaterialsAndIncludes() {
        val highpUniformNames = setOf(
            "uTime",
            "uWaterHeight",
            "uUnderwaterCausticsTime",
            "uProjOrigin",
            "uProjOrigin1",
            "uProjCenter",
            "uProjCenter1",
            "uLocalProbeCenter",
        )
        val canonicalMats = materialsDir().listFiles { f -> f.isFile && f.extension == "mat" }.orEmpty().sortedBy { it.name }
        assertTrue("Expected canonical .mat files under ${materialsDir()}", canonicalMats.isNotEmpty())

        val mediumpFragPosRegex = Regex("""(?<!highp\s)\bvec3\s+fragPos\s*=\s*getWorldPosition\(\)\s*;""")
        var checkedHighpUniformCount = 0
        var checkedFragPosMaterials = 0

        for (matFile in canonicalMats) {
            val expanded = mat(matFile.name)
            val parsed = MatFileParser.parse(expanded)
            for (param in parsed.parameters) {
                if (param.name in highpUniformNames) {
                    assertEquals(
                        "${matFile.name}: parameter '${param.name}' must declare precision : high",
                        "high",
                        param.precision,
                    )
                    checkedHighpUniformCount++
                }
            }
            if (expanded.contains("fragPos = getWorldPosition()")) {
                assertTrue(
                    "${matFile.name}: must declare highp vec3 fragPos = getWorldPosition();",
                    expanded.contains("highp vec3 fragPos = getWorldPosition();"),
                )
                assertFalse(
                    "${matFile.name}: must not declare mediump vec3 fragPos = getWorldPosition();",
                    mediumpFragPosRegex.containsMatchIn(expanded),
                )
                checkedFragPosMaterials++
            }
        }
        assertTrue("Expected at least 50 highp uniform declarations verified, got $checkedHighpUniformCount", checkedHighpUniformCount >= 50)
        assertTrue("Expected at least 55 materials with highp fragPos, got $checkedFragPosMaterials", checkedFragPosMaterials >= 55)

        // Water and underwater materials compute world positions, camera deltas, distances, and time in highp.
        for (name in listOf("water.mat", "water_lit.mat")) {
            val src = mat(name)
            for (snippet in listOf(
                "highp vec3 vWorld = variable_world.xyz;",
                "highp vec3 toCamera = getWorldCameraPosition() - vWorld;",
                "highp float distanceToCamera = length(toCamera);",
                "highp float t = materialParams.uTime * 0.5 * materialParams.uDynamicWaves;",
                "highp float footprint = distanceToCamera * materialParams.uPixelAngle / max(viewDir.z, 0.1);",
                "highp float arg = dot(direction[i], vWorld.xy) * frequency[i] + materialParams.uTime * materialParams.uDynamicWaves * phase[i];",
                "highp float foamTime = materialParams.uTime * 0.5;",
                "highp vec3 fragPos = vWorld.xyz;",
            )) {
                assertTrue("$name must contain highp snippet: $snippet", src.contains(snippet))
            }
        }
        val underwaterSrc = mat("underwater.mat")
        for (snippet in listOf(
            "highp vec3 vWorld = variable_world.xyz;",
            "highp vec3 eyePos = getWorldCameraPosition();",
            "highp vec3 toCamera = eyePos - vWorld;",
            "highp float distanceToCamera = length(toCamera);",
            "highp float t = materialParams.uTime * 0.5 * materialParams.uDynamicWaves;",
            "highp float e0 = max(materialParams.uWaterHeight - eyePos.z, 0.0);",
            "highp float l = max(distanceToCamera, 0.1);",
        )) {
            assertTrue("underwater.mat must contain highp snippet: $snippet", underwaterSrc.contains(snippet))
        }

        // Terrain materials compute worldPos, camPos, camDist, and underwater fog/caustics in highp.
        for (name in listOf("terrain.mat", "terrain_low.mat")) {
            val src = mat(name)
            for (snippet in listOf(
                "highp vec3 worldPos = getWorldPosition();",
                "highp vec3 camPos = getWorldCameraPosition();",
                "highp float camDist = length(worldPos - camPos);",
                "highp vec3 fragPos = getWorldPosition();",
                "highp vec3 eyePos = getWorldCameraPosition();",
                "highp float depth = length(fragPos - int_v);",
                "highp float causticTime = materialParams.uUnderwaterCausticsTime >= 0.0",
            )) {
                assertTrue("$name must contain highp snippet: $snippet", src.contains(snippet))
            }
        }

        // Shared includes: aerial fog, water fog, projector helper, and local probe post.
        val includeDir = File(materialsDir(), "include")
        val aerialFog = File(includeDir, "pbr_aerial_fog.glsl").readText()
        for (snippet in listOf(
            "highp vec3 aerialEyePos = getWorldCameraPosition();",
            "highp vec3 aerialDelta = fragPos - aerialEyePos;",
            "highp float aerialDist = length(aerialDelta);",
            "highp float aerialHeightAtten = exp(-aerialAvgAlt * aerialFalloff);",
            "highp float aerialEffDist = max(airDist - materialParams.uAerialFogParams.z, 0.0);",
            "highp float aerialOpticalDepth = (aerialHeightAtten > 1e-6 && aerialEffDist > 0.0)",
            "min(aerialEffDist, 65536.0) * aerialDensity * aerialHeightAtten",
        )) {
            assertTrue("pbr_aerial_fog.glsl must contain: $snippet", aerialFog.contains(snippet))
        }

        val waterFog = File(includeDir, "pbr_water_fog.glsl").readText()
        for (snippet in listOf(
            "highp vec3 eyePos = getWorldCameraPosition();",
            "highp vec3 view = normalize(fragPos - eyePos);",
            "highp float t = (materialParams.uWaterHeight - eyePos.z) / min(view.z, -1e-6);",
            "highp vec3 int_v = mix(eyePos + view * t, eyePos, step(eyePos.z, materialParams.uWaterHeight));",
            "highp float depth = length(fragPos - int_v);",
            "highp float causticTime = materialParams.uUnderwaterCausticsTime >= 0.0",
            "highp float ct = causticTime * 1.15;",
        )) {
            assertTrue("pbr_water_fog.glsl must contain: $snippet", waterFog.contains(snippet))
        }

        val projectorHelper = File(includeDir, "pbr_projector_helper.glsl").readText()
        for (snippet in listOf(
            "highp vec3 projOrigin,",
            "highp vec3 projCenter,",
            "highp vec3 projToCenter = projPos - projCenter;",
            "highp float projCenterDist = length(projToCenter);",
            "highp vec3 projRel = projPos - projOrigin;",
            "highp vec3 projToCam = getWorldCameraPosition() - projPos;",
        )) {
            assertTrue("pbr_projector_helper.glsl must contain: $snippet", projectorHelper.contains(snippet))
        }

        val localProbePost = File(includeDir, "pbr_local_probe_post.glsl").readText()
        for (snippet in listOf(
            "highp vec3 probeFragPos = getWorldPosition();",
            "highp vec3 probeRelPos = probeFragPos - materialParams.uLocalProbeCenter;",
            "highp vec3 probeLocalPos = vec3(",
            "highp vec3 probeToCam = getWorldCameraPosition() - probeFragPos;",
        )) {
            assertTrue("pbr_local_probe_post.glsl must contain: $snippet", localProbePost.contains(snippet))
        }
    }
}
