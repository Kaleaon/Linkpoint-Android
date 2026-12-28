        vec3 worldNormal = getWorldNormalVector();
        vec3 postAdd = vec3(0.0);
        // Spot-light projector postLighting term on extended PBR surfaces:
        // prim_lit_ext_proj* samples the 2-slot gobo atlas on uProjMap (9/9 FL1 samplers);
        // prim_lit_ext* and prim_lit_ext_probe* evaluate untextured cones (0 added samplers).
        if (materialParams.uUseProjector > 0.5 || materialParams.uUseProjector1 > 0.5) {
            float projDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
            vec3 projDielectricF0 = min(vec3(projDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
            vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);
            float projSpecAlphaScale = material.baseColor.a;
#else
            vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);
            float projSpecAlphaScale = 1.0;
#endif
//!ifdef PBR_LIT_EXT_PROJECTOR
            vec4 projRect0 = materialParams.uProjUvRect0;
            vec4 projRect1 = materialParams.uProjUvRect1;
//!endif
//!ifndef PBR_LIT_EXT_PROJECTOR
            vec4 projRect0 = vec4(0.0, 0.0, 1.0, 1.0);
            vec4 projRect1 = vec4(0.0, 0.0, 1.0, 1.0);
//!endif
            if (materialParams.uUseProjector > 0.5) {
                postAdd += evalProjectorSlot(
                    materialParams.uUseProjector,
                    materialParams.uProjOrigin,
                    materialParams.uProjAxis,
                    materialParams.uProjRight,
                    materialParams.uProjUp,
                    materialParams.uProjTanHalfFov,
                    materialParams.uProjAspect,
                    materialParams.uProjNear,
                    materialParams.uProjRange,
                    materialParams.uProjFocus,
                    materialParams.uProjAmbiance,
                    materialParams.uProjLod,
                    materialParams.uProjColor,
                    materialParams.uProjFalloff,
                    materialParams.uProjSize,
                    materialParams.uProjCenter,
                    projRect0,
                    false,
                    mat4(1.0),
                    0.0,
                    worldNormal,
                    material.baseColor.rgb,
                    material.metallic,
                    material.roughness,
                    material.ambientOcclusion,
                    projF0,
                    projSpecAlphaScale
                );
            }
            if (materialParams.uUseProjector1 > 0.5) {
                postAdd += evalProjectorSlot(
                    materialParams.uUseProjector1,
                    materialParams.uProjOrigin1,
                    materialParams.uProjAxis1,
                    materialParams.uProjRight1,
                    materialParams.uProjUp1,
                    materialParams.uProjTanHalfFov1,
                    materialParams.uProjAspect1,
                    materialParams.uProjNear1,
                    materialParams.uProjRange1,
                    materialParams.uProjFocus1,
                    materialParams.uProjAmbiance1,
                    materialParams.uProjLod1,
                    materialParams.uProjColor1,
                    materialParams.uProjFalloff1,
                    materialParams.uProjSize1,
                    materialParams.uProjCenter1,
                    projRect1,
                    false,
                    mat4(1.0),
                    0.5,
                    worldNormal,
                    material.baseColor.rgb,
                    material.metallic,
                    material.roughness,
                    material.ambientOcclusion,
                    projF0,
                    projSpecAlphaScale
                );
            }
        }
        // Analytic amblit term
        float amblitDot = min(abs(dot(worldNormal, materialParams.uAmblitLightDir)), 1.0) * 0.5;
        float amblitFactor = 1.0 - amblitDot * amblitDot;
        vec3 amblitTerm = materialParams.uAmblitGrey * amblitFactor * materialParams.uAmblitWeight
            * (material.baseColor.rgb / 3.14159265)
            * (1.0 - material.metallic) * material.ambientOcclusion;
        postAdd += amblitTerm;
//!ifdef PBR_LIT_EXT_LOCAL_PROBE
        if (materialParams.uLocalProbeWeight > 0.001 && materialParams.uLocalProbeParams.w <= 0.5) {
            vec3 probeFragPos = getWorldPosition();
            vec3 probeRelPos = probeFragPos - materialParams.uLocalProbeCenter;
            vec3 probeLocalPos = vec3(
                dot(probeRelPos, materialParams.uLocalProbeAxisX),
                dot(probeRelPos, materialParams.uLocalProbeAxisY),
                dot(probeRelPos, materialParams.uLocalProbeAxisZ)
            );
            vec3 probeHalfExt = max(materialParams.uLocalProbeHalfExtents, vec3(0.01));
            vec3 probeNormPos = abs(probeLocalPos) / probeHalfExt;
            float probeMaxNorm = max(probeNormPos.x, max(probeNormPos.y, probeNormPos.z));
            float probeBoxFade = 1.0 - smoothstep(0.85, 1.0, probeMaxNorm);
            float probeBlend = clamp(materialParams.uLocalProbeWeight * probeBoxFade, 0.0, 1.0);
            if (probeBlend > 0.001) {
                vec3 probeToCam = getWorldCameraPosition() - probeFragPos;
                vec3 probeV = probeToCam / max(length(probeToCam), 0.001);
                vec3 probeR = reflect(-probeV, worldNormal);
                vec3 probeBoxDir = pbrBoxProjectDir(
                    probeFragPos,
                    probeR,
                    probeLocalPos,
                    probeHalfExt,
                    materialParams.uLocalProbeCenter,
                    materialParams.uLocalProbeAxisX,
                    materialParams.uLocalProbeAxisY,
                    materialParams.uLocalProbeAxisZ
                );
                float probeRoughness = clamp(material.roughness, 0.04, 1.0);
                float probeLod = probeRoughness * max(materialParams.uLocalProbeParams.x, 0.0);
                vec3 probeBoxRadiance = textureLod(materialParams_uLocalProbeMap, probeBoxDir, probeLod).rgb;
                float probeNdotV = max(dot(worldNormal, probeV), 0.001);
                float probeDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
                vec3 probeDielectricF0 = min(vec3(probeDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                vec3 probeF0 = mix(probeDielectricF0, c.rgb, material.metallic);
#else
                vec3 probeF0 = mix(probeDielectricF0, material.baseColor.rgb, material.metallic);
#endif
                vec4 probeDfgR = probeRoughness * vec4(-1.0, -0.0275, -0.572, 0.022) + vec4(1.0, 0.0425, 1.04, -0.04);
                float probeDfgA004 = min(probeDfgR.x * probeDfgR.x, exp2(-9.28 * probeNdotV)) * probeDfgR.x + probeDfgR.y;
                vec2 envBrdf = clamp(vec2(-1.04, 1.04) * probeDfgA004 + probeDfgR.zw, vec2(0.0), vec2(1.0));
                vec3 probeBrdf = probeF0 * envBrdf.x + vec3(envBrdf.y);
                float probeIblIntensity = max(materialParams.uLocalProbeParams.y, 0.0);
                float surfaceAo = clamp(material.ambientOcclusion, 0.0, 1.0);
                float probeSpecAo = pbrSpecularAo(probeNdotV, surfaceAo, probeRoughness * probeRoughness);
                vec3 probeSpecOcclusion = pbrGtaoMultiBounce(probeSpecAo, probeF0);
                vec3 probeContribution = probeBoxRadiance * probeBrdf * probeIblIntensity * probeSpecOcclusion * probeBlend;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                probeContribution *= material.baseColor.a;
#endif
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                vec3 probeDiffuseColor = c.rgb * (1.0 - material.metallic);
#else
                vec3 probeDiffuseColor = material.baseColor.rgb * (1.0 - material.metallic);
#endif
                vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                probeDiffuseSh *= material.baseColor.a;
#endif
                // Analytic sheen and clearcoat IBL lobes for secondary local box probes with
                // energy-conserving base attenuation (`probeSheenScaling * (1.0 - Fc)`).
                float probeSheenScaling = 1.0;
                vec3 probeSheenContribution = vec3(0.0);
                float probeSheenMax = max(material.sheenColor.r, max(material.sheenColor.g, material.sheenColor.b));
                if (probeSheenMax > 0.001) {
                    float probeSheenRoughness = clamp(material.sheenRoughness, 0.04, 1.0);
                    float probeSheenDfg = pbrSheenDfg(probeNdotV, probeSheenRoughness);
                    float probeSheenLod = probeSheenRoughness * max(materialParams.uLocalProbeParams.x, 0.0);
                    vec3 probeSheenRadiance = textureLod(materialParams_uLocalProbeMap, probeBoxDir, probeSheenLod).rgb;
                    float probeSheenSpecAo = pbrSpecularAo(probeNdotV, surfaceAo, probeSheenRoughness * probeSheenRoughness);
                    probeSheenContribution = probeSheenRadiance * material.sheenColor * probeSheenDfg * probeIblIntensity * probeSheenSpecAo * probeBlend;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                    probeSheenContribution *= material.baseColor.a;
#endif
                    probeSheenScaling = clamp(1.0 - probeSheenMax * probeSheenDfg, 0.0, 1.0);
                }
                float probeCcAttenuation = 1.0;
                vec3 probeCcContribution = vec3(0.0);
                float probeCcStrength = clamp(material.clearCoat, 0.0, 1.0);
                if (probeCcStrength > 0.001) {
                    vec3 probeCcNormal = normalize(getWorldTangentFrame() * material.clearCoatNormal);
                    float probeCcNoV = max(dot(probeCcNormal, probeV), 0.001);
                    float probeCcRoughness = clamp(material.clearCoatRoughness, 0.04, 1.0);
                    float probeCcFc = pbrClearCoatFresnel(probeCcNoV, probeCcStrength);
                    probeCcAttenuation = 1.0 - probeCcFc;
                    vec3 probeCcR = reflect(-probeV, probeCcNormal);
                    vec3 probeCcBoxDir = pbrBoxProjectDir(
                        probeFragPos,
                        probeCcR,
                        probeLocalPos,
                        probeHalfExt,
                        materialParams.uLocalProbeCenter,
                        materialParams.uLocalProbeAxisX,
                        materialParams.uLocalProbeAxisY,
                        materialParams.uLocalProbeAxisZ
                    );
                    float probeCcLod = probeCcRoughness * max(materialParams.uLocalProbeParams.x, 0.0);
                    vec3 probeCcRadiance = textureLod(materialParams_uLocalProbeMap, probeCcBoxDir, probeCcLod).rgb;
                    vec4 probeCcDfgR = probeCcRoughness * vec4(-1.0, -0.0275, -0.572, 0.022) + vec4(1.0, 0.0425, 1.04, -0.04);
                    float probeCcDfgA004 = min(probeCcDfgR.x * probeCcDfgR.x, exp2(-9.28 * probeCcNoV)) * probeCcDfgR.x + probeCcDfgR.y;
                    vec2 probeCcEnvBrdf = clamp(vec2(-1.04, 1.04) * probeCcDfgA004 + probeCcDfgR.zw, vec2(0.0), vec2(1.0));
                    float probeCcBrdf = (0.04 * probeCcEnvBrdf.x + probeCcEnvBrdf.y) * probeCcStrength;
                    float probeCcSpecAo = pbrSpecularAo(probeCcNoV, surfaceAo, probeCcRoughness * probeCcRoughness);
                    probeCcContribution = probeCcRadiance * probeCcBrdf * probeIblIntensity * probeCcSpecAo * probeBlend;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                    probeCcContribution *= material.baseColor.a;
#endif
                }
                float probeBaseEnergyScale = probeSheenScaling * probeCcAttenuation;
                probeContribution *= probeBaseEnergyScale;
                probeDiffuseSh *= probeBaseEnergyScale;
                postAdd += probeContribution + probeDiffuseSh;
                postAdd += probeSheenContribution * probeCcAttenuation + probeCcContribution;
                material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);
            }
        }
//!endif
