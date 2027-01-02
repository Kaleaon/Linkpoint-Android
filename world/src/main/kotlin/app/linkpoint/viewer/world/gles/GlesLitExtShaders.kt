package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.gles.GlesShaderCatalog.GlslDialect
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_POINT_LIGHTS_ES3
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.acesFilmSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.applyWaterFogSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.blinnPhongPointLightsSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.frameUniformsBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.linearToSrgbSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.litFogAndToneMapTailSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.pointLightAttenuationSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.sampleShadowPcfSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.shadowUniformDeclsSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.srgbToLinearSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.tangentFrameSnippet
import app.linkpoint.viewer.world.gles.GlesTerrainAndWaterShaders.evalPbrLightF0Snippet

/**
 * OpenGL ES 3.0 `STANDARD`-profile extended PBR shader generators for [GlesShaderProgramId.PRIM_LIT_EXT]
 * (standard + instanced) and [GlesShaderProgramId.RIGGED_MESH_EXT].
 *
 * Keeps the fragment sampler count strictly within the OpenGL ES 3.0 minimum of 16 texture units
 * (units 0..15) by preserving the 12 core units (0..8, 10, 11, 13) and reallocating units 9, 12,
 * 14, and 15 to `uClearcoatMap`, `uClearcoatNormalMap`, `uSheenMap`, and `uAnisotropyMap`.
 * Unit 12 (`uClearcoatNormalMap`) is multiplexed between `KHR_materials_clearcoat` normal maps
 * (`uExtMapFlags.y > 0.5`) and `KHR_materials_specular` maps (`uExtMapFlags.y <= 0.5 &&
 * uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5`) so extended PBR faces preserve
 * specular textures without exceeding the 16-sampler budget.
 *
 * Base [GlesLitShaders.primLitShader] and [GlesLitShaders.riggedMeshShader] remain completely
 * untouched. On ES 2.0 or [GlesShaderProfile.CONSTRAINED], these entry points delegate cleanly
 * to the base lit shaders.
 */
internal object GlesLitExtShaders {
    fun primLitExtShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        if (!isEs3 || profile == GlesShaderProfile.CONSTRAINED) {
            return GlesLitShaders.primLitShader(isEs3 = isEs3, profile = profile)
        }
        val base = GlesLitShaders.primLitShader(isEs3 = true, profile = GlesShaderProfile.STANDARD)
        return base.copy(fragmentSource = litExtFragmentShader())
    }

    fun primLitExtInstancedShader(
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        if (profile == GlesShaderProfile.CONSTRAINED) {
            return GlesLitShaders.primLitInstancedShader(profile = profile)
        }
        val base = GlesLitShaders.primLitInstancedShader(profile = GlesShaderProfile.STANDARD)
        return base.copy(fragmentSource = litExtFragmentShader(instanced = true))
    }

    fun riggedMeshExtShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        if (!isEs3 || profile == GlesShaderProfile.CONSTRAINED) {
            return GlesLitShaders.riggedMeshShader(isEs3 = isEs3, profile = profile)
        }
        val base = GlesLitShaders.riggedMeshShader(isEs3 = true, profile = GlesShaderProfile.STANDARD)
        return base.copy(fragmentSource = litExtFragmentShader())
    }

    internal fun litExtFragmentShader(instanced: Boolean = false): String {
        val d = GlslDialect(isEs3 = true, profile = GlesShaderProfile.STANDARD)
        val colorVar = if (instanced) "vInstanceColor" else "uColor"
        val instanceColorInDecl = if (instanced) "\n            flat ${d.vIn} vec4 vInstanceColor;" else ""
        val colorUniformDecl = if (instanced) "" else "\n            uniform vec4 uColor;"
        return """
            ${d.header}
            precision mediump float;
            precision mediump samplerCube;
            ${d.vIn} highp vec3 vWorldPos;
            ${d.vIn} vec3 vNormal;
            ${d.vIn} vec2 vUv;
            ${d.vIn} vec2 vRawUv;
            ${d.vIn} vec4 vTangent;$instanceColorInDecl
            ${frameUniformsBlock("            ")}
            uniform sampler2D uTex;
            uniform float uTexFlipY;
            uniform vec2 uColorTexLinear;
            uniform sampler2D uNormalMap;
            uniform sampler2D uMetallicRoughnessMap;
            uniform sampler2D uEmissiveMap;
            uniform sampler2D uOcclusionMap;
            uniform sampler2D uClearcoatMap;
            uniform sampler2D uClearcoatNormalMap;
            uniform sampler2D uSheenMap;
            uniform sampler2D uAnisotropyMap;
            ${shadowUniformDeclsSnippet("            ")}$colorUniformDecl
            uniform float uAlphaCutoff;
            uniform float uGlow;
            uniform float uFullbright;
            uniform float uPremulAlpha;
            uniform vec4 uPbrParams;
            uniform vec4 uPbrMapFlags;
            uniform vec4 uPbrMapFlipY;
            uniform vec4 uSpecularMapParams;
            uniform float uNormalScale;
            uniform float uOcclusionStrength;
            uniform float uIor;
            uniform vec4 uGltfSpecular;
            uniform vec2 uClearCoatParams;
            uniform vec4 uSheenParams;
            uniform vec4 uExtMapFlags;
            uniform vec4 uExtMapFlipY;
            uniform vec4 uExtChannelParams;
            uniform vec4 uAnisotropyParams;
            uniform vec4 uIridescenceParams;
            uniform vec2 uSubsurfaceParams;
            uniform vec3 uSubsurfaceColor;
            uniform vec3 uEmissiveFactor;
            uniform float uEmissiveMask;
            uniform float uLegacyNormalUv;
            uniform float uLegacySpecularMode;
            uniform vec3 uSpecColor;
            uniform float uSpecExp;
            uniform float uEnvIntensity;
            uniform highp vec4 uUvTransform;
            uniform highp vec2 uUvRot;
            uniform vec4 uKhrBaseXform;
            uniform vec2 uKhrBaseRot;
            uniform vec4 uKhrNormalXform;
            uniform vec2 uKhrNormalRot;
            uniform vec4 uKhrMrXform;
            uniform vec2 uKhrMrRot;
            uniform vec4 uKhrEmissiveXform;
            uniform vec2 uKhrEmissiveRot;
            uniform vec4 uKhrOcclusionXform;
            uniform vec2 uKhrOcclusionRot;
            uniform vec4 uKhrSpecularXform;
            uniform vec2 uKhrSpecularRot;
            uniform vec4 uKhrClearcoatXform;
            uniform vec2 uKhrClearcoatRot;
            uniform vec4 uKhrClearcoatNormalXform;
            uniform vec2 uKhrClearcoatNormalRot;
            uniform vec4 uKhrSheenXform;
            uniform vec2 uKhrSheenRot;
            uniform vec4 uKhrAnisotropyXform;
            uniform vec2 uKhrAnisotropyRot;
            ${spotProjectorDeclsSnippet("            ")}
            ${GlesSkyIblShaderSnippets.iblUniformsDeclsSnippet("            ")}
            ${GlesSkyIblShaderSnippets.localProbeUniformsDeclsSnippet("            ")}
            layout(location = 0) out vec4 fragColor;
            layout(location = 1) out vec2 fragMaterial;

            ${acesFilmSnippet("            ")}

            vec2 teUv(vec2 uv, vec2 repeat, vec2 offset, vec2 rot) {
                vec2 centered = uv - vec2(0.5);
                return vec2(centered.x * rot.x - centered.y * rot.y, centered.x * rot.y + centered.y * rot.x) * repeat + vec2(0.5) + offset;
            }

            vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
                vec2 kuv = uv * xform.zw;
                return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
            }

            ${srgbToLinearSnippet("            ")}

            ${linearToSrgbSnippet("            ")}

            float gFogInscatterAlpha;

            ${applyWaterFogSnippet(d.highp, "            ", linearSpace = true, useFogInscatterAlpha = true)}

            ${tangentFrameSnippet("            ")}

            ${sampleShadowPcfSnippet("            ")}

            ${evalPbrLightF0Snippet("            ")}

            ${pointLightAttenuationSnippet("            ")}

            ${GlesSkyIblShaderSnippets.evalShIrradianceSnippet("            ")}

            vec3 evalIridescenceSensitivity(float opdUm, vec3 shift) {
                vec3 amp = vec3(0.84658, 1.00022, 1.00112);
                vec3 freq = vec3(10.562034, 11.280202, 13.875786);
                vec3 decay = vec3(0.170855, 0.367331, 0.261035);
                float opdSq = opdUm * opdUm;
                vec3 xyz = amp * cos(freq * opdUm + shift) * exp(-decay * opdSq);
                xyz.x += 0.15387 * cos(14.073707 * opdUm + shift.x) * exp(-0.178766 * opdSq);
                mat3 xyzToRec709 = mat3(
                     3.2404542, -0.9692660,  0.0556434,
                    -1.5371385,  1.8760108, -0.2040259,
                    -0.4985314,  0.0415560,  1.0572252
                );
                return xyzToRec709 * xyz;
            }

            vec3 evalThinFilmIridescenceFresnel(float iridescenceIor, float thicknessNm, float baseIor, float cosTheta1) {
                float filmIor = max(iridescenceIor, 1.0);
                float sinTheta2Sq = (1.0 - cosTheta1 * cosTheta1) / (filmIor * filmIor);
                float cosTheta2Sq = 1.0 - sinTheta2Sq;
                if (cosTheta2Sq <= 0.0) {
                    return vec3(1.0);
                }
                float cosTheta2 = sqrt(cosTheta2Sq);
                float opdUm = 2.0 * filmIor * thicknessNm * cosTheta2 * 0.001;

                float r12Base = (filmIor - 1.0) / (filmIor + 1.0);
                float f0_12 = r12Base * r12Base;
                float t1 = 1.0 - cosTheta1;
                float t1_2 = t1 * t1;
                float R12 = f0_12 + (1.0 - f0_12) * (t1_2 * t1_2 * t1);

                float r23Base = (baseIor - filmIor) / (baseIor + filmIor);
                float f0_23 = r23Base * r23Base;
                float t2 = 1.0 - cosTheta2;
                float t2_2 = t2 * t2;
                float R23 = f0_23 + (1.0 - f0_23) * (t2_2 * t2_2 * t2);

                float R123 = clamp(R12 * R23, 1e-5, 0.9999);
                float r123 = sqrt(R123);
                float Rs = (1.0 - R12) * (1.0 - R12) * R23 / (1.0 - R123);
                vec3 I = vec3(R12 + Rs);

                float phi2 = 3.14159265 + ((baseIor > filmIor) ? 3.14159265 : 0.0);
                float Cm = Rs - (1.0 - R12);
                Cm *= r123;
                I += Cm * (2.0 * evalIridescenceSensitivity(opdUm, vec3(phi2)));
                Cm *= r123;
                I += Cm * (2.0 * evalIridescenceSensitivity(2.0 * opdUm, vec3(2.0 * phi2)));
                return clamp(I, vec3(0.0), vec3(1.0));
            }

            float distributionGgxAnisotropic(float at, float ab, float TdotH, float BdotH, float NdotH) {
                float a2 = at * ab;
                vec3 v = vec3(ab * TdotH, at * BdotH, a2 * NdotH);
                float v2 = max(dot(v, v), 1e-6);
                float w2 = a2 / v2;
                return a2 * w2 * w2 / 3.14159265;
            }

            float visibilitySmithGgxAnisotropic(float at, float ab, float TdotV, float BdotV, float TdotL, float BdotL, float NdotV, float NdotL) {
                float lambdaV = NdotL * length(vec3(at * TdotV, ab * BdotV, NdotV));
                float lambdaL = NdotV * length(vec3(at * TdotL, ab * BdotL, NdotL));
                return 0.5 / max(lambdaV + lambdaL, 1e-4);
            }

            vec3 evalPbrLightAnisoF0(
                vec3 N,
                vec3 T,
                vec3 B,
                vec3 V,
                vec3 L,
                vec3 radiance,
                vec3 albedo,
                float metallic,
                float roughness,
                float anisoStrength,
                vec3 F0
            ) {
                if (abs(anisoStrength) <= 0.001) {
                    return evalPbrLightF0(N, V, L, radiance, albedo, metallic, roughness, F0);
                }
                float NdotL = max(dot(N, L), 0.0);
                if (NdotL <= 0.0) return vec3(0.0);
                vec3 H = normalize(V + L);
                float NdotV = max(dot(N, V), 0.001);
                float NdotH = max(dot(N, H), 0.0);
                float HdotV = max(dot(H, V), 0.0);
                float a = roughness * roughness;
                float at = clamp(mix(a, 1.0, anisoStrength * anisoStrength), 0.001, 1.0);
                float ab = max(a, 0.001);
                float TdotH = dot(T, H);
                float BdotH = dot(B, H);
                float TdotV = dot(T, V);
                float BdotV = dot(B, V);
                float TdotL = dot(T, L);
                float BdotL = dot(B, L);
                float D = distributionGgxAnisotropic(at, ab, TdotH, BdotH, NdotH);
                float Vis = visibilitySmithGgxAnisotropic(at, ab, TdotV, BdotV, TdotL, BdotL, NdotV, NdotL);
                vec3 F = F0 + (vec3(1.0) - F0) * pow(1.0 - HdotV, 5.0);
                vec3 spec = D * Vis * F;
                vec3 kD = (vec3(1.0) - F) * (1.0 - metallic);
                return (kD * albedo / 3.14159265 + spec) * radiance * NdotL;
            }

            float sheenDirectionalAlbedo(float x, float r) {
                float r2 = r * r;
                return clamp(0.157 + (1.0 - x) * (0.45 + 0.35 * (1.0 - r2)), 0.0, 1.0);
            }

            vec3 evalClearcoatLight(vec3 N, vec3 V, vec3 L, vec3 radiance, float clearcoat, float ccRoughness, out float ccF) {
                ccF = 0.0;
                float NdotL = max(dot(N, L), 0.0);
                if (NdotL <= 0.0) return vec3(0.0);
                vec3 H = normalize(V + L);
                float NdotV = max(dot(N, V), 0.001);
                float NdotH = max(dot(N, H), 0.0);
                float HdotV = max(dot(H, V), 0.0);
                float F = 0.04 + 0.96 * pow(1.0 - HdotV, 5.0);
                ccF = F * clearcoat;
                float a = ccRoughness * ccRoughness;
                float a2 = max(a * a, 0.0001);
                float denomD = NdotH * NdotH * (a2 - 1.0) + 1.0;
                float D = a2 / max(3.14159265 * denomD * denomD, 0.0001);
                float k = (ccRoughness + 1.0) * (ccRoughness + 1.0) * 0.125;
                float gV = NdotV / (NdotV * (1.0 - k) + k);
                float gL = NdotL / (NdotL * (1.0 - k) + k);
                float G = gV * gL;
                float spec = (D * G * ccF) / max(4.0 * NdotV * NdotL, 0.001);
                return vec3(spec) * radiance * NdotL;
            }

            vec3 evalSheenLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 sheenColor, float sheenRoughness, float sheenMax, out float sheenScale) {
                sheenScale = 1.0;
                float NdotL = max(dot(N, L), 0.0);
                if (NdotL <= 0.0) return vec3(0.0);
                vec3 H = normalize(V + L);
                float NdotV = max(dot(N, V), 0.001);
                float NdotH = max(dot(N, H), 0.0);
                float alpha = sheenRoughness * sheenRoughness;
                float invAlpha = 1.0 / max(alpha, 0.0049);
                float cos2h = NdotH * NdotH;
                float sin2h = max(1.0 - cos2h, 0.0078125);
                float D = (2.0 + invAlpha) * pow(sin2h, invAlpha * 0.5) / (2.0 * 3.14159265);
                float Vneubelt = 1.0 / max(4.0 * (NdotL + NdotV - NdotL * NdotV), 0.001);
                float maxE = max(sheenDirectionalAlbedo(NdotV, sheenRoughness), sheenDirectionalAlbedo(NdotL, sheenRoughness));
                sheenScale = clamp(1.0 - sheenMax * maxE, 0.0, 1.0);
                return sheenColor * (D * Vneubelt) * radiance * NdotL;
            }

            vec3 applyClearcoatSheen(
                vec3 baseLight,
                vec3 N,
                vec3 ccN,
                vec3 V,
                vec3 L,
                vec3 radiance,
                float clearcoat,
                float ccRoughness,
                vec3 sheenColor,
                float sheenRoughness,
                float sheenMax
            ) {
                vec3 layer = baseLight;
                if (sheenMax > 0.001) {
                    float sheenScale;
                    vec3 sheenLight = evalSheenLight(N, V, L, radiance, sheenColor, sheenRoughness, sheenMax, sheenScale);
                    layer = layer * sheenScale + sheenLight;
                }
                if (clearcoat > 0.001) {
                    float ccF;
                    vec3 ccLight = evalClearcoatLight(ccN, V, L, radiance, clearcoat, ccRoughness, ccF);
                    layer = layer * (1.0 - ccF) + ccLight;
                }
                return layer;
            }

            vec3 evalPbrLightLayeredAniso(
                vec3 N,
                vec3 ccN,
                vec3 T,
                vec3 B,
                vec3 V,
                vec3 L,
                vec3 radiance,
                vec3 albedo,
                float metallic,
                float roughness,
                float anisoStrength,
                vec3 F0,
                float clearcoat,
                float ccRoughness,
                vec3 sheenColor,
                float sheenRoughness,
                float sheenMax
            ) {
                vec3 layer = evalPbrLightAnisoF0(N, T, B, V, L, radiance, albedo, metallic, roughness, anisoStrength, F0);
                if (sheenMax > 0.001 || clearcoat > 0.001) {
                    layer = applyClearcoatSheen(layer, N, ccN, V, L, radiance, clearcoat, ccRoughness, sheenColor, sheenRoughness, sheenMax);
                }
                return layer;
            }

            vec3 evalSkinSubsurface(
                vec3 N,
                vec3 V,
                vec3 L,
                vec3 lightColor,
                vec3 albedo,
                vec3 sssColor,
                float thickness,
                float power
            ) {
                float rawNdotL = dot(N, L);
                float wrap = 0.5 * thickness;
                float wrappedNdotL = clamp((rawNdotL + wrap) / (1.0 + wrap), 0.0, 1.0);
                float standardNdotL = max(rawNdotL, 0.0);
                float wrapDelta = max(wrappedNdotL - standardNdotL, 0.0);
                vec3 wrapTerm = sssColor * albedo * (wrapDelta * thickness);
                float backScatter = pow(clamp(dot(V, -L), 0.0, 1.0), max(power, 1.0)) * (1.0 - thickness);
                float rimScatter = pow(1.0 - max(dot(N, V), 0.0), 2.0) * wrappedNdotL * thickness * 0.25;
                float backlitScale = max(thickness, 0.25);
                vec3 backlitTerm = sssColor * ((backScatter + rimScatter) * backlitScale * 0.65);
                return lightColor * (wrapTerm + backlitTerm);
            }

            ${GlesSkyIblShaderSnippets.localProbeBoxProjectionSnippet("            ")}

            ${spotProjectorCommonHelpersSnippet("            ")}

            ${spotProjectorDiffuseHelperSnippet("            ", includeSubsurface = true)}

            vec3 evalSpotProjectorsPbrExt(
                highp vec3 worldPos,
                vec3 n,
                vec3 ccN,
                vec3 T,
                vec3 B,
                vec3 viewDir,
                vec3 albedoLin,
                float metallic,
                float roughness,
                float anisoStrength,
                vec3 F0,
                float ao,
                float clearcoat,
                float clearcoatRoughness,
                vec3 sheenColor,
                float sheenRoughness,
                float sheenMax,
                bool hasSss,
                float sssThickness,
                float sssPower,
                vec3 sssColor
            ) {
                if (uProjCount <= 0) return vec3(0.0);
                vec3 total = vec3(0.0);
                for (int i = 0; i < ${GlesShaderCatalog.MAX_SPOT_PROJECTORS}; i++) {
                    if (i >= uProjCount) break;
                    highp vec3 origin = uProjOriginNear[i].xyz;
                    highp float nearPlane = uProjOriginNear[i].w;
                    highp vec3 axis = uProjAxisTanHalf[i].xyz;
                    highp float tanHalf = uProjAxisTanHalf[i].w;
                    highp vec3 rightAxis = uProjRightAspect[i].xyz;
                    highp float aspect = uProjRightAspect[i].w;
                    highp vec3 upAxis = uProjUpRange[i].xyz;
                    highp float projRange = max(uProjUpRange[i].w, 1e-3);
                    highp vec3 center = uProjCenterSize[i].xyz;
                    highp float size = max(uProjCenterSize[i].w, 1e-3);
                    highp float centerDist = length(worldPos - center);
                    highp vec3 rel = worldPos - origin;
                    highp float projZ = dot(rel, axis);
                    if (centerDist >= size || projZ < nearPlane) continue;
                    highp float projU = 0.5 + 0.5 * (dot(rel, rightAxis) / max(projZ * tanHalf * aspect, 1e-5));
                    highp float projV = 0.5 + 0.5 * (dot(rel, upAxis) / max(projZ * tanHalf, 1e-5));
                    if (projU <= 0.0 || projU >= 1.0 || projV <= 0.0 || projV >= 1.0) continue;
                    float focus = uProjFocusAmbLodFlip[i].x;
                    float ambiance = uProjFocusAmbLodFlip[i].y;
                    float maxLod = uProjFocusAmbLodFlip[i].z;
                    float flipY = uProjFocusAmbLodFlip[i].w;
                    vec2 projTc = vec2(projU, mix(projV, 1.0 - projV, flipY));
                    highp float lDist = dot(worldPos - center, axis);
                    float diff = clamp((lDist - focus) / projRange, 0.0, 1.0);
                    float lod = diff * maxLod;
                    vec4 plcol = sampleProjectorMap(i, projTc, lod);
                    plcol.rgb = srgbToLinear(plcol.rgb);
                    float det = maxLod > 0.0 ? min(lod / (maxLod * 0.5), 1.0) : 1.0;
                    float edge = 0.25 * det;
                    float dmin = min(0.5 - abs(projU - 0.5), 0.5 - abs(projV - 0.5));
                    float edgeFade = edge > 0.0 ? clamp(dmin / edge, 0.0, 1.0) : 1.0;
                    float falloff = uProjColorFalloff[i].w;
                    float distN = centerDist / size;
                    float atten = 1.0 - clamp((distN + falloff) / (1.0 + falloff), 0.0, 1.0);
                    float distAtten = atten * atten * 2.0;
                    vec3 projL = normalize(origin - worldPos);
                    float projNl = max(dot(n, projL), 0.0);
                    float projVis = sampleProjectorShadowPcf(i, worldPos, projNl);
                    vec3 projColor = uProjColorFalloff[i].xyz;
                    vec3 dlit = projColor * plcol.rgb * plcol.a * edgeFade;
                    vec3 projRadiance = dlit * (3.25 * distAtten);
                    vec3 projDirect = evalPbrLightLayeredAniso(
                        n,
                        ccN,
                        T,
                        B,
                        viewDir,
                        projL,
                        projRadiance,
                        albedoLin,
                        metallic,
                        roughness,
                        anisoStrength,
                        F0,
                        clearcoat,
                        clearcoatRoughness,
                        sheenColor,
                        sheenRoughness,
                        sheenMax
                    );
                    vec4 ambTex = sampleProjectorMap(i, projTc, maxLod);
                    ambTex.rgb = srgbToLinear(ambTex.rgb);
                    vec2 ambOff = vec2(projU, projV) - vec2(0.5);
                    float radial = clamp((0.25 - dot(ambOff, ambOff)) / 0.25, 0.0, 1.0);
                    float ambDa = min(ambiance * (1.0 + (projNl * projNl * 0.5 + 0.5)) * distAtten, max(1.0 - projNl, 0.0));
                    vec3 projAmb = ambDa * projColor * (ambTex.rgb * ambTex.a * radial) * 3.25 * (albedoLin / 3.14159265) * (1.0 - metallic) * ao;
                    total += (projDirect + projAmb) * projVis;
                    if (hasSss) {
                        total += evalSkinSubsurface(n, viewDir, projL, projRadiance, albedoLin, sssColor, sssThickness, sssPower) * ((1.0 - metallic) * projVis);
                    }
                }
                return total;
            }

            void main() {
                vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);
                vec2 baseSampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
                vec4 tex = ${d.texFn}(uTex, baseSampleUv);
                vec4 base = tex * $colorVar;
                vec3 geomN = normalize(vNormal);
                if (!gl_FrontFacing) geomN = -geomN;
                vec4 geomT = vec4(vTangent.xyz, gl_FrontFacing ? vTangent.w : -vTangent.w);
                vec3 n = geomN;
                vec3 ccN = geomN;
                float normalAlpha = 1.0;
                highp mat2 faceUvJ = teUvJacobian(uUvTransform.xy, uUvRot);
                if (uPbrMapFlags.x > 0.5) {
                    vec2 normUv = (uLegacyNormalUv > 0.5)
                        ? teUv(vRawUv, uKhrNormalXform.zw, uKhrNormalXform.xy, uKhrNormalRot)
                        : khrUv(vUv, uKhrNormalXform, uKhrNormalRot);
                    vec2 normSampleUv = vec2(normUv.x, mix(normUv.y, 1.0 - normUv.y, uPbrMapFlipY.x));
                    vec4 normalSample = ${d.texFn}(uNormalMap, normSampleUv);
                    normalAlpha = normalSample.a;
                    vec2 mapXY = normalSample.xy * 2.0 - 1.0;
                    vec3 mapN = vec3(mapXY, sqrt(max(0.0, 1.0 - dot(mapXY, mapXY))));
                    mapN.xy *= uNormalScale;
                    highp mat2 normUvJ = (uLegacyNormalUv > 0.5)
                        ? teUvJacobian(uKhrNormalXform.zw, uKhrNormalRot)
                        : (khrUvJacobian(uKhrNormalXform.zw, uKhrNormalRot) * faceUvJ);
                    mat3 tbn = tangentFrame(geomN, geomT, normUvJ);
                    n = normalize(tbn * mapN);
                }
                if (uPbrParams.z > 0.5 && uLegacySpecularMode <= 0.5 && uExtMapFlags.y > 0.5) {
                    vec2 ccNormUv = khrUv(vUv, uKhrClearcoatNormalXform, uKhrClearcoatNormalRot);
                    vec2 ccNormSampleUv = vec2(ccNormUv.x, mix(ccNormUv.y, 1.0 - ccNormUv.y, uExtMapFlipY.y));
                    vec2 ccMapXY = ${d.texFn}(uClearcoatNormalMap, ccNormSampleUv).xy * 2.0 - 1.0;
                    vec3 ccMapN = vec3(ccMapXY * uExtChannelParams.z, sqrt(max(0.0, 1.0 - dot(ccMapXY, ccMapXY))));
                    highp mat2 ccNormUvJ = khrUvJacobian(uKhrClearcoatNormalXform.zw, uKhrClearcoatNormalRot) * faceUvJ;
                    mat3 ccTbn = tangentFrame(geomN, geomT, ccNormUvJ);
                    ccN = normalize(ccTbn * ccMapN);
                }

                vec3 emissive = uEmissiveFactor;
                if (uPbrMapFlags.z > 0.5) {
                    vec2 emUv = khrUv(vUv, uKhrEmissiveXform, uKhrEmissiveRot);
                    vec2 emSampleUv = vec2(emUv.x, mix(emUv.y, 1.0 - emUv.y, uPbrMapFlipY.z));
                    vec3 emTex = ${d.texFn}(uEmissiveMap, emSampleUv).rgb;
                    emissive *= (uColorTexLinear.y > 0.5) ? srgbToLinear(emTex) : emTex;
                }
                vec4 mr = vec4(1.0);
                if (uPbrParams.z > 0.5 && uPbrMapFlags.y > 0.5) {
                    vec2 mrUv = (uLegacySpecularMode > 0.5)
                        ? teUv(vRawUv, uKhrMrXform.zw, uKhrMrXform.xy, uKhrMrRot)
                        : khrUv(vUv, uKhrMrXform, uKhrMrRot);
                    vec2 mrSampleUv = vec2(mrUv.x, mix(mrUv.y, 1.0 - mrUv.y, uPbrMapFlipY.y));
                    mr = ${d.texFn}(uMetallicRoughnessMap, mrSampleUv);
                }
                float occSample = 1.0;
                if (uPbrParams.z > 0.5 && uLegacySpecularMode <= 0.5 && uPbrMapFlags.w > 1.5) {
                    vec2 occUv = khrUv(vUv, uKhrOcclusionXform, uKhrOcclusionRot);
                    vec2 occSampleUv = vec2(occUv.x, mix(occUv.y, 1.0 - occUv.y, uPbrMapFlipY.w));
                    occSample = ${d.texFn}(uOcclusionMap, occSampleUv).r;
                }
                vec4 specTex = vec4(1.0);
                if (uPbrParams.z > 0.5 && uLegacySpecularMode <= 0.5 && uExtMapFlags.y <= 0.5 && uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5) {
                    vec2 specUv = khrUv(vUv, uKhrSpecularXform, uKhrSpecularRot);
                    vec2 specSampleUv = vec2(specUv.x, mix(specUv.y, 1.0 - specUv.y, uSpecularMapParams.y));
                    specTex = ${d.texFn}(uClearcoatNormalMap, specSampleUv);
                    if (uSpecularMapParams.z > 0.5 && floor(uSpecularMapParams.w + 0.5) >= 1.5) {
                        specTex.rgb = srgbToLinear(clamp(specTex.rgb, 0.0, 1.0));
                    }
                }
                if (vWorldPos.z < uWaterClipZ) discard;
                if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                vec3 lDir = normalize(uLightDir);
                highp vec3 toCam = uCameraPos - vWorldPos;
                highp float dist = length(toCam);
                vec3 viewDir = toCam / max(dist, 0.001);
                float ndl = max(dot(n, lDir), 0.0);
                float shadow = sampleShadowPcf(vWorldPos, geomN, ndl);
                float hemi = 0.5 + 0.5 * n.z;

                vec3 fogLin = srgbToLinear(uFogColor);
                vec3 fogInscatterLin = srgbToLinear(uFogInscatterColor);

                vec3 lit;
                float outRoughness = 1.0;
                float outMetallic = 0.0;
                if (uPbrParams.z > 0.5) {
                    float ao = 1.0;
                    float packedOcc = 1.0;
                    float roughness = clamp(uPbrParams.y, 0.04, 1.0);
                    float metallic = clamp(uPbrParams.x, 0.0, 1.0);
                    vec3 texLin = (uColorTexLinear.x > 0.5) ? srgbToLinear(clamp(tex.rgb, 0.0, 1.0)) : clamp(tex.rgb, 0.0, 1.0);
                    vec3 albedoLin = texLin * $colorVar.rgb;
                    float clampedIor = max(uIor, 1.0);
                    float iorRatio = (clampedIor - 1.0) / (clampedIor + 1.0);
                    vec3 specularColorFactor = max(uGltfSpecular.rgb, vec3(0.0));
                    float specularFactor = clamp(uGltfSpecular.a, 0.0, 1.0);
                    if (uLegacySpecularMode <= 0.5 && uExtMapFlags.y <= 0.5 && uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5) {
                        float specMask = floor(uSpecularMapParams.w + 0.5);
                        if (specMask >= 1.5) {
                            specularColorFactor *= specTex.rgb;
                        }
                        if (mod(specMask, 2.0) > 0.5) {
                            specularFactor *= specTex.a;
                        }
                    }
                    float ndv = max(dot(n, viewDir), 0.0);
                    float iridFactor = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uIridescenceParams.x, 0.0, 1.0);
                    float iridThickness = max(uIridescenceParams.z, 0.0);
                    if (iridFactor > 0.001 && iridThickness > 0.0) {
                        vec3 iridFresnel = evalThinFilmIridescenceFresnel(
                            uIridescenceParams.y,
                            iridThickness,
                            clampedIor,
                            clamp(ndv, 0.0, 1.0)
                        );
                        float iridBaseF0 = max(iorRatio * iorRatio, 0.04);
                        vec3 iridF0Scale = clamp(iridFresnel / iridBaseF0, vec3(0.0), vec3(1.0 / iridBaseF0));
                        specularColorFactor = mix(specularColorFactor, iridF0Scale, iridFactor);
                    }
                    vec3 dielectricF0 = min(vec3(iorRatio * iorRatio) * specularColorFactor, vec3(1.0)) * specularFactor;
                    vec3 F0 = mix(dielectricF0, albedoLin, metallic);
                    if (uLegacySpecularMode > 0.5) {
                        vec3 specTint = mr.rgb * uSpecColor;
                        float specPeak = clamp(max(specTint.r, max(specTint.g, specTint.b)), 0.0, 1.0);
                        float gloss = clamp(uSpecExp * normalAlpha, 0.0, 1.0);
                        float env = clamp(uEnvIntensity * mr.a, 0.0, 1.0);
                        roughness = clamp((1.0 - gloss) * (1.0 - 0.5 * env), 0.08, 1.0);
                        metallic = 0.0;
                        float reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);
                        float f0Scalar = 0.16 * reflectance * reflectance;
                        vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);
                        F0 = vec3(f0Scalar) * srgbToLinear(clamp(specChroma, 0.0, 1.0));
                    } else {
                        if (uPbrMapFlags.y > 0.5) {
                            packedOcc = mr.r;
                            roughness = clamp(mr.g * uPbrParams.y, 0.04, 1.0);
                            metallic = clamp(mr.b * uPbrParams.x, 0.0, 1.0);
                            F0 = mix(dielectricF0, albedoLin, metallic);
                        }
                        if (uPbrMapFlags.w > 1.5) {
                            ao = mix(1.0, occSample, uOcclusionStrength);
                        } else if (uPbrMapFlags.w > 0.5 && uPbrMapFlags.y > 0.5) {
                            ao = mix(1.0, packedOcc, uOcclusionStrength);
                        }
                    }

                    // Extended KHR_materials_clearcoat (unit 9: packed RG8 or single-channel with bitmask).
                    float clearcoat = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uClearCoatParams.x, 0.0, 1.0);
                    float clearcoatRoughness = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uClearCoatParams.y, 0.0, 1.0);
                    if (uLegacySpecularMode <= 0.5 && uExtMapFlags.x > 0.5 && uExtChannelParams.x > 0.5) {
                        vec2 ccUv = khrUv(vUv, uKhrClearcoatXform, uKhrClearcoatRot);
                        vec2 ccSampleUv = vec2(ccUv.x, mix(ccUv.y, 1.0 - ccUv.y, uExtMapFlipY.x));
                        vec4 ccTex = ${d.texFn}(uClearcoatMap, ccSampleUv);
                        float ccMask = floor(uExtChannelParams.x + 0.5);
                        if (mod(ccMask, 2.0) > 0.5) {
                            clearcoat *= ccTex.r;
                        }
                        if (ccMask >= 1.5) {
                            clearcoatRoughness *= ccTex.g;
                        }
                    }
                    clearcoat = clamp(clearcoat, 0.0, 1.0);
                    clearcoatRoughness = clamp(clearcoatRoughness, 0.04, 1.0);

                    // Extended KHR_materials_sheen / KHR_materials_diffuse_transmission (unit 14: shared uSheenMap).
                    vec3 sheenColor = (uLegacySpecularMode > 0.5) ? vec3(0.0) : clamp(uSheenParams.rgb, vec3(0.0), vec3(1.0));
                    float sheenRoughness = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uSheenParams.a, 0.0, 1.0);
                    float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);
                    float sssPower = max(uSubsurfaceParams.y, 1.0);
                    vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));
                    bool hasSss = sssThickness > 0.001 || uSubsurfaceParams.y > 0.001;
                    if (uLegacySpecularMode <= 0.5 && uExtMapFlags.z > 0.5 && uExtChannelParams.y > 0.5) {
                        vec2 shUv = khrUv(vUv, uKhrSheenXform, uKhrSheenRot);
                        vec2 shSampleUv = vec2(shUv.x, mix(shUv.y, 1.0 - shUv.y, uExtMapFlipY.z));
                        vec4 shTex = ${d.texFn}(uSheenMap, shSampleUv);
                        float shMask = floor(uExtChannelParams.y + 0.5);
                        if (mod(shMask, 2.0) > 0.5) {
                            vec3 shRgb = (uExtMapFlags.z > 1.5) ? srgbToLinear(clamp(shTex.rgb, 0.0, 1.0)) : clamp(shTex.rgb, 0.0, 1.0);
                            sheenColor *= shRgb;
                        }
                        if (shMask >= 1.5) {
                            sheenRoughness *= shTex.a;
                        }
                    } else if (uLegacySpecularMode <= 0.5 && uExtMapFlags.z > 0.5 && uExtChannelParams.y <= 0.5 && uExtChannelParams.w > 0.5) {
                        vec2 dtUv = khrUv(vUv, uKhrSheenXform, uKhrSheenRot);
                        vec2 dtSampleUv = vec2(dtUv.x, mix(dtUv.y, 1.0 - dtUv.y, uExtMapFlipY.z));
                        vec4 dtTex = ${d.texFn}(uSheenMap, dtSampleUv);
                        float dtMask = floor(uExtChannelParams.w + 0.5);
                        if (mod(dtMask, 2.0) > 0.5) {
                            float effectiveTransmission = (1.0 - sssThickness) * clamp(dtTex.a, 0.0, 1.0);
                            sssThickness = clamp(1.0 - effectiveTransmission, 0.0, 1.0);
                            hasSss = hasSss && effectiveTransmission > 0.001;
                        }
                        if (dtMask >= 1.5) {
                            vec3 dtRgb = (uExtMapFlags.z > 1.5) ? srgbToLinear(clamp(dtTex.rgb, 0.0, 1.0)) : clamp(dtTex.rgb, 0.0, 1.0);
                            sssColor *= dtRgb;
                        }
                    }
                    sheenColor = clamp(sheenColor, vec3(0.0), vec3(1.0));
                    sheenRoughness = clamp(sheenRoughness, 0.07, 1.0);
                    float sheenMax = max(sheenColor.r, max(sheenColor.g, sheenColor.b));

                    // Extended KHR_materials_anisotropy (unit 15: RG tangent direction [-1, 1], B strength).
                    float anisoStrength = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uAnisotropyParams.x, 0.0, 1.0);
                    vec2 anisoDir = uAnisotropyParams.yz;
                    if (uLegacySpecularMode <= 0.5 && uExtMapFlags.w > 0.5) {
                        vec2 anisoUv = khrUv(vUv, uKhrAnisotropyXform, uKhrAnisotropyRot);
                        vec2 anisoSampleUv = vec2(anisoUv.x, mix(anisoUv.y, 1.0 - anisoUv.y, uExtMapFlipY.w));
                        vec3 anisoTex = ${d.texFn}(uAnisotropyMap, anisoSampleUv).rgb;
                        vec2 texDir = anisoTex.rg * 2.0 - 1.0;
                        vec2 rotatedDir = vec2(
                            anisoDir.x * texDir.x - anisoDir.y * texDir.y,
                            anisoDir.y * texDir.x + anisoDir.x * texDir.y
                        );
                        float dirLen = length(rotatedDir);
                        anisoDir = dirLen > 1e-4 ? (rotatedDir / dirLen) : vec2(1.0, 0.0);
                        anisoStrength *= anisoTex.b;
                    }
                    anisoStrength = clamp(anisoStrength, 0.0, 1.0);
                    vec3 anisoT = vec3(1.0, 0.0, 0.0);
                    vec3 anisoB = vec3(0.0, 1.0, 0.0);
                    if (anisoStrength > 0.001) {
                        highp mat2 baseUvJ = khrUvJacobian(uKhrBaseXform.zw, uKhrBaseRot) * faceUvJ;
                        mat3 baseTbn = tangentFrame(n, geomT, baseUvJ);
                        anisoT = normalize(baseTbn[0] * anisoDir.x + baseTbn[1] * anisoDir.y);
                        anisoB = normalize(cross(n, anisoT));
                    }

                    float pbrPremulScale = (uPremulAlpha > 0.5 && uToneMapEnabled <= 0.5) ? base.a : 1.0;
                    outRoughness = roughness;
                    outMetallic = metallic;
                    if (clearcoat > 0.001) {
                        outRoughness = mix(roughness, min(roughness, clearcoatRoughness), clearcoat);
                        if (clearcoatRoughness < roughness) {
                            outMetallic *= (1.0 - clearcoat);
                        }
                    }
                    albedoLin *= pbrPremulScale;
                    emissive *= pbrPremulScale;
                    gFogInscatterAlpha = pbrPremulScale;
                    if (uEmissiveMask > 0.5) {
                        emissive += albedoLin * tex.a;
                    }
                    vec3 sunRadiance = uLightColor * (2.2 * shadow);
                    vec3 direct = evalPbrLightLayeredAniso(
                        n,
                        ccN,
                        anisoT,
                        anisoB,
                        viewDir,
                        lDir,
                        sunRadiance,
                        albedoLin,
                        metallic,
                        roughness,
                        anisoStrength,
                        F0,
                        clearcoat,
                        clearcoatRoughness,
                        sheenColor,
                        sheenRoughness,
                        sheenMax
                    );
                    if (hasSss) {
                        direct += evalSkinSubsurface(
                            n,
                            viewDir,
                            lDir,
                            sunRadiance,
                            albedoLin,
                            sssColor,
                            sssThickness,
                            sssPower
                        ) * (1.0 - metallic);
                    }
                    for (int i = 0; i < $MAX_POINT_LIGHTS_ES3; i++) {
                        if (i >= uLightCount) break;
                        highp vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                        highp float radius = max(uLightPosRange[i].w, 0.1);
                        highp float d = length(toLight);
                        if (d < radius) {
                            float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);
                            vec3 pDir = toLight / max(d, 0.001);
                            direct += evalPbrLightLayeredAniso(
                                n,
                                ccN,
                                anisoT,
                                anisoB,
                                viewDir,
                                pDir,
                                uLightColorInt[i].rgb * (att * 2.2),
                                albedoLin,
                                metallic,
                                roughness,
                                anisoStrength,
                                F0,
                                clearcoat,
                                clearcoatRoughness,
                                sheenColor,
                                sheenRoughness,
                                sheenMax
                            );
                            if (hasSss) {
                                direct += evalSkinSubsurface(
                                    n,
                                    viewDir,
                                    pDir,
                                    uLightColorInt[i].rgb * (att * 2.2),
                                    albedoLin,
                                    sssColor,
                                    sssThickness,
                                    sssPower
                                ) * (1.0 - metallic);
                            }
                        }
                    }
                    direct += evalSpotProjectorsPbrExt(
                        vWorldPos,
                        n,
                        ccN,
                        anisoT,
                        anisoB,
                        viewDir,
                        albedoLin,
                        metallic,
                        roughness,
                        anisoStrength,
                        F0,
                        ao,
                        clearcoat,
                        clearcoatRoughness,
                        sheenColor,
                        sheenRoughness,
                        sheenMax,
                        hasSss,
                        sssThickness,
                        sssPower,
                        sssColor
                    );
                    vec3 ambEnv = uAmbientColor * mix(0.68, 1.18, hemi) * ao;
                    vec3 Fenv = F0 + (max(vec3(1.0 - roughness), F0) - F0) * pow(1.0 - ndv, 5.0);
                    // Anisotropic bent reflection normal for IBL specular.
                    vec3 iblNormal = n;
                    if (anisoStrength > 0.001) {
                        vec3 anisoBentTangent = cross(anisoB, viewDir);
                        vec3 anisoBentNormal = cross(anisoBentTangent, anisoB);
                        float bentLen = length(anisoBentNormal);
                        if (bentLen > 1e-4) {
                            float bentFactor = anisoStrength * clamp(5.0 * roughness, 0.0, 1.0);
                            iblNormal = normalize(mix(n, anisoBentNormal / bentLen, bentFactor));
                        }
                    }
                    float iblScale = uIblParams.z * uIblAmbiance;
                    vec3 R = reflect(-viewDir, iblNormal);
                    vec2 brdf = texture(uBrdfLut, vec2(clamp(ndv, 0.0, 1.0), roughness)).rg;
                    vec3 envDiff;
                    vec3 envSpec;
                    if (uIblParams.x > 0.5) {
                        vec3 shIrr = evalShIrradiance(n);
                        vec3 kDEnv = (vec3(1.0) - Fenv) * (1.0 - metallic);
                        envDiff = kDEnv * albedoLin * shIrr * (ao * iblScale);
                        float lod = roughness * uIblParams.y;
                        vec3 prefiltered = textureLod(uIblEnvMap, R, lod).rgb;
                        envSpec = prefiltered * (F0 * brdf.x + brdf.y) * (ao * iblScale);
                    } else {
                        envDiff = albedoLin * (1.0 - metallic) * ambEnv * 0.72;
                        envSpec = Fenv * ambEnv * (0.28 + 0.55 * (1.0 - roughness));
                    }
                    float baseProbeBlend;
                    vec3 baseProbeRad = sampleLocalProbeRadiance(R, roughness, baseProbeBlend);
                    if (baseProbeBlend > 0.001) {
                        envSpec = mix(envSpec, baseProbeRad * (F0 * brdf.x + brdf.y) * ao, baseProbeBlend);
                    }
                    vec3 envCombined = envDiff + envSpec;
                    if (sheenMax > 0.001) {
                        float sheenE = sheenDirectionalAlbedo(ndv, sheenRoughness);
                        float sheenScale = clamp(1.0 - sheenMax * sheenE, 0.0, 1.0);
                        vec3 sheenEnvRad = (uIblParams.x > 0.5)
                            ? (evalShIrradiance(n) * (ao * iblScale))
                            : ambEnv;
                        envCombined = envCombined * sheenScale + sheenColor * sheenEnvRad * (sheenE * 0.85);
                    }
                    if (clearcoat > 0.001) {
                        float ccNdotV = max(dot(ccN, viewDir), 0.0);
                        float ccFenv = (0.04 + 0.96 * pow(1.0 - ccNdotV, 5.0)) * clearcoat;
                        vec3 ccR = reflect(-viewDir, ccN);
                        vec2 ccBrdf = texture(uBrdfLut, vec2(clamp(ccNdotV, 0.0, 1.0), clearcoatRoughness)).rg;
                        vec3 ccSpecEnv;
                        if (uIblParams.x > 0.5) {
                            vec3 ccPref = textureLod(uIblEnvMap, ccR, clearcoatRoughness * uIblParams.y).rgb;
                            ccSpecEnv = ccPref * (0.04 * ccBrdf.x + ccBrdf.y) * (clearcoat * ao * iblScale);
                        } else {
                            ccSpecEnv = vec3(ccFenv) * ambEnv * (0.28 + 0.55 * (1.0 - clearcoatRoughness));
                        }
                        float ccProbeBlend;
                        vec3 ccProbeRad = sampleLocalProbeRadiance(ccR, clearcoatRoughness, ccProbeBlend);
                        if (ccProbeBlend > 0.001) {
                            ccSpecEnv = mix(ccSpecEnv, ccProbeRad * (0.04 * ccBrdf.x + ccBrdf.y) * (clearcoat * ao), ccProbeBlend);
                        }
                        envCombined = envCombined * (1.0 - ccFenv) + ccSpecEnv;
                    }
                    vec3 pbrLin = envCombined + direct;
                    lit = mix(pbrLin, albedoLin, clamp(uFullbright, 0.0, 1.0)) + emissive + albedoLin * (uGlow * (0.85 + uBloomStrength * 0.55));
                } else {
                    gFogInscatterAlpha = 1.0;
                    if (uColorTexLinear.x > 0.5) {
                        base.rgb = srgbToLinear(tex.rgb) * srgbToLinear($colorVar.rgb);
                    } else {
                        base.rgb = tex.rgb * srgbToLinear($colorVar.rgb);
                    }
                    if (uEmissiveMask > 0.5) {
                        emissive += base.rgb * tex.a;
                    }
                    ${GlesSkyIblShaderSnippets.iblDiffuseAmbientSnippet("                    ")}
                    vec3 accum = legacyAmb + uLightColor * (ndl * shadow);
                    ${blinnPhongPointLightsSnippet(d.highp, MAX_POINT_LIGHTS_ES3, "                    ", includeSubsurface = true)}
                    vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb, viewDir);
                    if (uSubsurfaceParams.x > 0.001) {
                        shaded += evalSkinSubsurface(n, viewDir, lDir, uLightColor * shadow, base.rgb, max(uSubsurfaceColor, vec3(0.0)), clamp(uSubsurfaceParams.x, 0.0, 1.0), max(uSubsurfaceParams.y, 1.0)) + pointLightSss;
                    }
                    lit = mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0)) + emissive + base.rgb * (uGlow * (0.85 + uBloomStrength * 0.55));
                }
                ${litFogAndToneMapTailSnippet(d.highp, d.outAssign, "                ", linearSpace = true)}
                fragMaterial = vec2(outRoughness, outMetallic);
            }
        """.trimIndent()
    }
}
