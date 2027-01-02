package app.linkpoint.viewer.world

import app.linkpoint.core.scene.MatFileParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * Spot-light projector `postLighting` term (design §6, E-3 material pass;
 * session 246). The viewer runs one deferred pass per spot
 * (`spotLightF.glsl` + `deferredUtil.glsl` at cf58687); the trunk is forward,
 * so the single bound projector's contribution is added in the lit materials
 * as Filament's `postLightingColor`. This pins both lit materials
 * (`prim_lit.mat` and the masked sibling `prim_lit_mask.mat`) against that
 * source — the same term in both, since the mask discard only touches the
 * base-colour alpha.
 *
 * The materials dir is passed as `-Dlinkpoint.materials.dir=<repo>/materials`
 * by the sandbox verify script; Gradle runs resolve it relative to the module
 * dir (`../materials`) or the repo root (`materials`).
 */
class SpotProjectorMaterialTest {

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

    private val lit get() = mat("prim_lit.mat")
    private val masked get() = mat("prim_lit_mask.mat")
    private val blend get() = mat("prim_lit_blend.mat")
    private val blend2Pass get() = mat("prim_lit_blend_2pass.mat")
    private val terrain get() = mat("terrain.mat")

    private val allPrimLit get() = listOf(
        "prim_lit.mat" to lit,
        "prim_lit_mask.mat" to masked,
        "prim_lit_blend.mat" to blend,
        "prim_lit_blend_2pass.mat" to blend2Pass,
    )

    private val allStaticLit get() = allPrimLit + ("terrain.mat" to terrain)

    // Extract the shared evalProjectorSlot helper body (stripping comments) so all static
    // lit materials can be compared directly.
    private fun projectorTerm(src: String): String = src
        .substringAfter("vec3 evalProjectorSlot(")
        .substringBefore("return projDiffuse + projSpec + projAmb;")
        .lineSequence()
        .filterNot { it.trimStart().startsWith("//") }
        .joinToString("\n")

    // The whole projector helper body, from signature to the returned sum.
    private val term get() = projectorTerm(lit)

    @Test fun projectorParametersDeclaredInAllStaticLitMaterials() {
        for ((name, src) in allStaticLit) {
            assertTrue("$name: use flag", src.contains("{ type : float,  name : uUseProjector }"))
            assertTrue("$name: origin", src.contains("{ type : float3, name : uProjOrigin, precision : high }"))
            assertTrue("$name: axis", src.contains("{ type : float3, name : uProjAxis }"))
            assertTrue("$name: right", src.contains("{ type : float3, name : uProjRight }"))
            assertTrue("$name: up", src.contains("{ type : float3, name : uProjUp }"))
            assertTrue("$name: tanHalfFov", src.contains("{ type : float,  name : uProjTanHalfFov }"))
            assertTrue("$name: aspect", src.contains("{ type : float,  name : uProjAspect }"))
            assertTrue("$name: near", src.contains("{ type : float,  name : uProjNear }"))
            assertTrue("$name: range", src.contains("{ type : float,  name : uProjRange }"))
            assertTrue("$name: focus", src.contains("{ type : float,  name : uProjFocus }"))
            assertTrue("$name: ambiance", src.contains("{ type : float,  name : uProjAmbiance }"))
            assertTrue("$name: lod", src.contains("{ type : float,  name : uProjLod }"))
            assertTrue("$name: colour", src.contains("{ type : float3, name : uProjColor }"))
            assertTrue("$name: falloff", src.contains("{ type : float,  name : uProjFalloff }"))
            assertTrue("$name: size", src.contains("{ type : float,  name : uProjSize }"))
            assertTrue("$name: center", src.contains("{ type : float3, name : uProjCenter, precision : high }"))
            assertTrue("$name: shadow", src.contains("{ type : float,  name : uProjShadow }"))
            assertTrue("$name: use shadow map", src.contains("{ type : float,  name : uUseProjShadowMap }"))
            assertTrue("$name: light-space matrix", src.contains("{ type : mat4,   name : uProjLightSpaceMatrix, precision : high }"))
            assertTrue("$name: slot 1 light-space matrix", src.contains("{ type : mat4,   name : uProjLightSpaceMatrix1, precision : high }"))
            assertTrue("$name: shadow texel size", src.contains("{ type : float4, name : uProjShadowTexelSize, precision : high }"))
            assertTrue("$name: shadow map sampler", src.contains("{ type : sampler2d, name : uProjShadowMap, precision : high }"))
            assertTrue("$name: map sampler", src.contains("{ type : sampler2d, name : uProjMap }"))
            assertTrue("$name: slot 1 use flag", src.contains("{ type : float,  name : uUseProjector1 }"))
            assertTrue("$name: slot 1 origin", src.contains("{ type : float3, name : uProjOrigin1, precision : high }"))
            assertTrue("$name: slot 1 center", src.contains("{ type : float3, name : uProjCenter1, precision : high }"))
        }
    }

    @Test fun allStaticLitMaterialsCarryTheIdenticalTerm() {
        assertEquals("masked sibling must carry the identical projector term", term, projectorTerm(masked))
        assertEquals("blend sibling must carry the identical projector term", term, projectorTerm(blend))
        assertEquals("two-pass blend sibling must carry the identical projector term", term, projectorTerm(blend2Pass))
        assertEquals("terrain material must carry the identical projector term", term, projectorTerm(terrain))
    }

    @Test fun postLightingBlendingAndNonDestructiveAlphaConfiguredInAllStaticLitMaterials() {
        assertTrue("prim_lit.mat: postLightingBlending : transparent", lit.contains("postLightingBlending : transparent,"))
        assertTrue("prim_lit_mask.mat: postLightingBlending : transparent", masked.contains("postLightingBlending : transparent,"))
        assertTrue("prim_lit_blend.mat: postLightingBlending : add", blend.contains("postLightingBlending : add,"))
        assertTrue("prim_lit_blend_2pass.mat: postLightingBlending : add", blend2Pass.contains("postLightingBlending : add,"))
        assertTrue("terrain.mat: postLightingBlending : transparent", terrain.contains("postLightingBlending : transparent,"))
        for ((name, src) in allStaticLit) {
            assertTrue("$name: slot 0 gate", src.contains("if (materialParams.uUseProjector > 0.5) {"))
            assertTrue("$name: slot 1 gate", src.contains("if (materialParams.uUseProjector1 > 0.5) {"))
            assertTrue("$name: accumulates evalProjectorSlot into postAdd", src.contains("postAdd += evalProjectorSlot("))
            assertTrue("$name: helper returns projDiffuse + projSpec + projAmb", src.contains("return projDiffuse + projSpec + projAmb;"))
            assertTrue(
                "$name: must never overwrite postLightingColor with alpha 1.0",
                !src.contains("material.postLightingColor = vec4(projDiffuse + projAmb, 1.0);") &&
                    !src.contains("material.postLightingColor = vec4(projDiffuse + projSpec + projAmb, 1.0);"),
            )
        }
        assertTrue("prim_lit.mat: writes exposed postAdd with aerial fogFactor above water", lit.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"))
        assertTrue("prim_lit_mask.mat: writes exposed postAdd with aerial fogFactor above water", masked.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"))
        assertTrue("prim_lit_blend.mat: writes exposed postAdd + waterFogAdd with alpha 0.0", blend.contains("material.postLightingColor = vec4((postAdd + waterFogAdd) * getExposure(), 0.0);"))
        assertTrue("prim_lit_blend_2pass.mat: writes exposed postAdd + waterFogAdd with alpha 0.0", blend2Pass.contains("material.postLightingColor = vec4((postAdd + waterFogAdd) * getExposure(), 0.0);"))
        assertTrue("terrain.mat: writes exposed postAdd with aerial fogFactor above water", terrain.contains("material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);"))

        // Translucent blend materials must opt into alpha-scaling for dielectric projSpec
        // and local box-probe radiance so alpha==0 cutout texels emit zero additive reflection,
        // while opaque, masked, and terrain materials leave them untouched.
        for ((name, src) in listOf("prim_lit_blend.mat" to blend, "prim_lit_blend_2pass.mat" to blend2Pass)) {
            assertTrue("$name: defines PBR_LIT_ALPHA_SCALE_POST_ADD", src.contains("#define PBR_LIT_ALPHA_SCALE_POST_ADD 1"))
            assertTrue(
                "$name: derives projF0 from unpremultiplied c.rgb and scales projSpec under PBR_LIT_ALPHA_SCALE_POST_ADD",
                src.contains(
                    "#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD\n" +
                        "            vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);\n" +
                        "            float projSpecAlphaScale = material.baseColor.a;\n" +
                        "#else\n" +
                        "            vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);\n" +
                        "            float projSpecAlphaScale = 1.0;\n" +
                        "#endif",
                ),
            )
            assertTrue(
                "$name: alpha-scales projSpec in evalProjectorSlot",
                src.contains("vec3 projSpec = projRadiance * projSpecBrdf * specAlphaScale;"),
            )
            assertTrue(
                "$name: derives probeF0 from unpremultiplied c.rgb under PBR_LIT_ALPHA_SCALE_POST_ADD",
                src.contains(
                    "#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD\n" +
                        "                vec3 probeF0 = mix(probeDielectricF0, c.rgb, material.metallic);\n" +
                        "#else\n" +
                        "                vec3 probeF0 = mix(probeDielectricF0, material.baseColor.rgb, material.metallic);\n" +
                        "#endif",
                ),
            )
            assertTrue(
                "$name: alpha-scales local box-probe contribution under PBR_LIT_ALPHA_SCALE_POST_ADD",
                src.contains("#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD\n                probeContribution *= material.baseColor.a;\n#endif"),
            )
            assertTrue("$name: does not double-scale postAdd by c.a", !src.contains("postAdd *= c.a") && !src.contains("postAdd * c.a"))
        }
        for ((name, src) in listOf("prim_lit.mat" to lit, "prim_lit_mask.mat" to masked, "terrain.mat" to terrain)) {
            assertTrue("$name: must not define PBR_LIT_ALPHA_SCALE_POST_ADD", !src.contains("#define PBR_LIT_ALPHA_SCALE_POST_ADD"))
        }
    }

    @Test fun prepareMaterialRunsAfterNormalMapAndProjectorUsesWorldNormal() {
        for ((name, src) in allPrimLit) {
            val normalMapIdx = src.indexOf("if (materialParams.uUseNormalMap > 0.5) {")
            val prepareIdx = src.indexOf("prepareMaterial(material);")
            val worldNormalIdx = src.indexOf("vec3 worldNormal = getWorldNormalVector();")
            val evalCallIdx = src.indexOf("postAdd += evalProjectorSlot(")
            assertTrue("$name: uUseNormalMap block must exist", normalMapIdx >= 0)
            assertTrue("$name: prepareMaterial must come after uUseNormalMap", prepareIdx > normalMapIdx)
            assertTrue("$name: getWorldNormalVector must come after prepareMaterial", worldNormalIdx > prepareIdx)
            assertTrue("$name: evalProjectorSlot call must come after getWorldNormalVector", evalCallIdx > worldNormalIdx)
            assertTrue("$name: evalProjectorSlot must dot worldNormal with projL", src.contains("float projNl = max(dot(worldNormal, projL), 0.0);"))
            assertTrue("$name: projNl must not dot tangent-space material.normal", !src.contains("dot(material.normal, projL)"))
        }
    }

    @Test fun clipAndConeTestMatchTheViewer() {
        // clipProjectedLightVars (deferredUtil:254-285): discard beyond the
        // influence size or before the projector near plane; no far clip.
        assertTrue("size clip", term.contains("if (projCenterDist >= projSize || projZ < projNear) {"))
        assertTrue("no far clip", !term.contains("uProjFar"))
        // Cone test (spotLightF:295-297): proj_tc.x/y ∈ (0,1), strict.
        assertTrue(
            "cone test",
            term.contains("if (!all(greaterThan(projTc, vec2(0.0))) || !all(lessThan(projTc, vec2(1.0)))) {"),
        )
        // Projected coords from the origin + basis (the viewer's proj_mat).
        assertTrue("tc u", term.contains("projX / (projZ * projTanHalfFov * projAspect),"))
        assertTrue("tc v", term.contains("projY / (projZ * projTanHalfFov));"))
    }

    @Test fun focusRampMatchesTheViewer() {
        // getProjectedLightDiffuseColor (deferredUtil:454-467): lod 0 while
        // l_dist ≤ focus, ramping to projLod at focus + range. l_dist uses
        // the light CENTER (clipProjectedLightVars), not the origin.
        assertTrue(
            "l_dist from the center",
            term.contains("float projLdist = dot(projPos - projCenter, projAxis);"),
        )
        assertTrue(
            "focus ramp",
            term.contains("float projDiff = clamp((projLdist - projFocus) / projRange, 0.0, 1.0);"),
        )
        assertTrue("lod from the ramp", term.contains("float projLod = projDiff * projMaxLod;"))
    }

    @Test fun diffuseSampleDecodedAndEdgeFaded() {
        // getTexture2DLodDiffuse (:384-413): fetch at the ramped lod; uProjMap
        // is uploaded as hardware sRGB so the sampler decodes sRGB→linear without
        // a second software srgbToLinear call.
        assertTrue(
            "diffuse fetch at the ramped lod using clamped atlas UV sub-rect",
            term.contains("projPlcol = textureLod(materialParams_uProjMap, projSampleTc, projLod);"),
        )
        assertTrue(
            "UV sub-rect remap and clamp",
            term.contains("clamp(mix(projUvRect.xy, projUvRect.zw, projTc), projUvRect.xy, projUvRect.zw)"),
        )
        assertTrue(
            "diffuse software sRGB decode is strictly guarded by useProjector > 1.5",
            term.contains(
                "if (useProjector > 1.5) {\n                projPlcol.rgb = srgbToLinear(projPlcol.rgb);\n            }",
            ),
        )
        assertEquals(
            "no unguarded double software decode on diffuse",
            1,
            term.split("srgbToLinear(projPlcol.rgb)").size - 1,
        )
        assertTrue(
            "edge det",
            term.contains("float projDet = projMaxLod > 0.0 ? min(projLod / (projMaxLod * 0.5), 1.0) : 1.0;"),
        )
        assertTrue("edge quarter-det", term.contains("float projEdge = 0.25 * projDet;"))
        assertTrue(
            "edge fade",
            term.contains("float projEdgeFade = projEdge > 0.0 ? clamp(projDmin / projEdge, 0.0, 1.0) : 1.0;"),
        )
        assertTrue(
            "dlit composition",
            term.contains("vec3 projDlit = projColor * projPlcol.rgb * projPlcol.a * projEdgeFade;"),
        )
    }

    @Test fun distanceAttenuationMatchesTheViewer() {
        // calcLegacyDistanceAttenuation (deferredUtil:173-189):
        // (1 − clamp((d+falloff)/(1+falloff)))² × 2.0, with d normalized by size.
        assertTrue(
            "normalized distance",
            term.contains("float projDistN = projCenterDist / projSize;"),
        )
        assertTrue(
            "legacy ramp",
            term.contains("float projAtten = 1.0 - clamp((projDistN + projFalloff) / (1.0 + projFalloff), 0.0, 1.0);"),
        )
        assertTrue("squared times two", term.contains("float projDistAtten = projAtten * projAtten * 2.0;"))
    }

    @Test fun diffuseTermUsesOriginDirectionAndThreePointTwoFive() {
        // Half-vector light direction uses the ORIGIN (spotLightF:245).
        assertTrue(
            "light direction from the origin",
            term.contains("vec3 projL = normalize(projOrigin - projPos);"),
        )
        assertTrue("NdotL", term.contains("float projNl = max(dot(worldNormal, projL), 0.0);"))
        // PBR diffuse (spotLightF:319): intensity = dist_atten × dlit × 3.25
        // × shadow; the forward BRDF is albedo/π × NdotL.
        assertTrue("shadow fallback to uProjShadow", term.contains("float projShadow = materialParams.uProjShadow;"))
        assertTrue("shadow map gate", term.contains("if (useShadowMap) {"))
        assertTrue("light-space transform", term.contains("vec4 projClip = projLightSpaceMatrix * vec4(projPos, 1.0);"))
        assertTrue(
            "manual bilinear PCF shadow map interpolation",
            term.contains("projShadow = mix(mix(projS00, projS10, projFrac.x), mix(projS01, projS11, projFrac.x), projFrac.y);"),
        )
        assertTrue(
            "dynamic atlas texel size uniform without hardcoded 1/512 offset",
            term.contains("materialParams.uProjShadowTexelSize") && !term.contains("1.0 / 512.0"),
        )
        assertTrue(
            "strict per-tile atlas UV clamping for both slots via atlasOffsetX",
            term.contains("vec2 projTileMin = vec2(atlasOffsetX + 0.5 * projTexel.x, 0.5 * projTexel.y);") &&
                term.contains("vec2 projTileMax = vec2(atlasOffsetX + 0.5 - 0.5 * projTexel.x, 1.0 - 0.5 * projTexel.y);"),
        )
        assertTrue(
            "radiance 3.25 × shadow × NdotL",
            term.contains("vec3 projRadiance = projDlit * 3.25 * projDistAtten * projShadow * projNl;"),
        )
        assertTrue(
            "energy-conserving diffuse kD",
            term.contains("vec3 projKd = (vec3(1.0) - projF) * (1.0 - metallic);"),
        )
        assertTrue(
            "diffuse radiance × kD × albedo/pi",
            term.contains("vec3 projDiffuse = projRadiance * projKd * (baseColorRgb / 3.14159265);"),
        )
    }

    @Test fun ggxSpecularLobeConservesEnergyAndGuardsDenominators() {
        val occlusionAssignPattern = Regex("""\bmaterial\.ambientOcclusion\s*[-+*/]?=""")
        assertTrue("camera view vector", term.contains("vec3 projToCam = getWorldCameraPosition() - projPos;"))
        assertTrue("clamped roughness floor", term.contains("float projRoughness = clamp(roughness, 0.04, 1.0);"))
        assertTrue("metallic F0", lit.contains("vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);"))
        assertTrue("Schlick Fresnel", term.contains("vec3 projF = projF0 + (vec3(1.0) - projF0) * pow(1.0 - projHdotV, 5.0);"))
        assertTrue("NdotV safe floor", term.contains("float projNdotV = max(dot(worldNormal, projV), 0.001);"))
        assertTrue("a2 safe floor", term.contains("float projA2 = max(projA * projA, 0.0001);"))
        assertTrue("GGX NDF denominator floor", term.contains("float projD = projA2 / max(3.14159265 * projDenomD * projDenomD, 0.0001);"))
        assertTrue("Smith-Schlick G", term.contains("float projG = projGv * projGl;"))
        assertTrue(
            "Cook-Torrance specular denominator floor",
            term.contains("vec3 projSpecBrdf = (projD * projG * projF) / max(4.0 * projNdotV * projNl, 0.001);"),
        )
        assertTrue("specular scaled by radiance", term.contains("vec3 projSpec = projRadiance * projSpecBrdf * specAlphaScale;"))
        assertTrue("projector block must not touch material.emissive", !term.contains("material.emissive"))
        assertTrue("projector block must not assign material.ambientOcclusion", !occlusionAssignPattern.containsMatchIn(term))
    }

    @Test fun ambianceMatchesTheViewer() {
        // getProjectedLightAmbiance (:423-442): sampled at FULL projLod, NO
        // focus ramp; radial falloff (getTexture2DLodAmbient, :355-380);
        // amb_da = ambiance × (1 + nl²·0.5+0.5), attenuated, capped at 1 − lit.
        assertTrue(
            "ambiance sampled at full lod using clamped atlas UV sub-rect",
            term.contains("projAmbTex = textureLod(materialParams_uProjMap, projSampleTc, projMaxLod);"),
        )
        assertTrue(
            "ambiance software sRGB decode is strictly guarded by useProjector > 1.5",
            term.contains(
                "if (useProjector > 1.5) {\n                projAmbTex.rgb = srgbToLinear(projAmbTex.rgb);\n            }",
            ),
        )
        assertEquals(
            "no unguarded double software decode on ambiance",
            1,
            term.split("srgbToLinear(projAmbTex.rgb)").size - 1,
        )
        assertTrue(
            "radial falloff",
            term.contains("float projRadial = clamp((0.25 - dot(projAmbOff, projAmbOff)) / 0.25, 0.0, 1.0);"),
        )
        assertTrue(
            "amb_da composition",
            term.contains("float projAmbDa = projAmbiance * (1.0 + (projNl * projNl * 0.5 + 0.5));"),
        )
        assertTrue("amb_da attenuated", term.contains("projAmbDa *= projDistAtten;"))
        assertTrue("amb_da capped", term.contains("projAmbDa = min(projAmbDa, 1.0 - projNl);"))
        // Ambiance (spotLightF:330): amb_rgb × 3.25, UNSHADOWED — the shadow
        // factor must not appear in the ambiance line.
        val ambLine = term.substringAfter("vec3 projAmb = ").substringBefore(";")
        assertTrue("ambiance 3.25", ambLine.contains("projAmbDa * projColor * projAmbRgb * 3.25"))
        assertTrue("ambiance unshadowed", !ambLine.contains("projShadow"))
        assertTrue("ambiance unshadowed uniform", !ambLine.contains("uProjShadow"))
        assertTrue("ambiance albedo over pi", ambLine.contains("(baseColorRgb / 3.14159265)"))
        assertTrue("ambiance metallic attenuation", ambLine.contains("(1.0 - metallic)"))
        assertTrue("ambiance occlusion attenuation", ambLine.contains("ambientOcclusion"))
    }

    @Test fun projectorShadowPcfBlocksUseHighpForDepth24Precision() {
        for ((name, src) in allStaticLit) {
            // Shared evalProjectorSlot shadow projection, bias, texel coords, and DEPTH24 fetches.
            assertTrue("$name: evalProjectorSlot matrix param highp", src.contains("highp mat4 projLightSpaceMatrix,"))
            assertTrue("$name: evalProjectorSlot atlasOffsetX param highp", src.contains("highp float atlasOffsetX,"))
            assertTrue("$name: evalProjectorSlot projPos highp", src.contains("highp vec3 projPos = getWorldPosition();"))
            assertTrue("$name: evalProjectorSlot projClip highp", src.contains("highp vec4 projClip = projLightSpaceMatrix * vec4(projPos, 1.0);"))
            assertTrue("$name: evalProjectorSlot projNdc highp", src.contains("highp vec3 projNdc = projClip.xyz / projClip.w;"))
            assertTrue("$name: evalProjectorSlot projTileUv highp", src.contains("highp vec2 projTileUv = uvToRenderTargetUV(projNdc.xy * 0.5 + vec2(0.5));"))
            assertTrue("$name: evalProjectorSlot projBias highp", src.contains("highp float projBias = max(0.005 * (1.0 - projNl), 0.001) * projNdc.z;"))
            assertTrue("$name: evalProjectorSlot projRefDepth highp", src.contains("highp float projRefDepth = projNdc.z + projBias;"))
            assertTrue("$name: evalProjectorSlot projTexel highp", src.contains("highp vec2 projTexel = materialParams.uProjShadowTexelSize.xy;"))
            assertTrue("$name: evalProjectorSlot projAtlasDims highp", src.contains("highp vec2 projAtlasDims = materialParams.uProjShadowTexelSize.zw;"))
            assertTrue("$name: evalProjectorSlot projTexelPos highp", src.contains("highp vec2 projTexelPos = projAtlasUv * projAtlasDims - vec2(0.5);"))
            assertTrue("$name: evalProjectorSlot projBaseUv highp", src.contains("highp vec2 projBaseUv = (floor(projTexelPos) + vec2(0.5)) * projTexel;"))
            assertTrue("$name: evalProjectorSlot DEPTH24 fetches highp", src.contains("highp float projD00 = texture(materialParams_uProjShadowMap,"))

            // Both slot 0 and slot 1 pass their highp light-space matrices into evalProjectorSlot.
            assertTrue("$name: slot 0 passes uProjLightSpaceMatrix", src.contains("materialParams.uProjLightSpaceMatrix,"))
            assertTrue("$name: slot 1 passes uProjLightSpaceMatrix1", src.contains("materialParams.uProjLightSpaceMatrix1,"))
        }
    }
}
