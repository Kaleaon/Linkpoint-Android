        vec3 worldNormal = getWorldNormalVector();
        vec3 postAdd = vec3(0.0);
        // Spot-light projector postLighting term (design §6, E-3 material
        // pass, session 246; pinned spotLightF.glsl + deferredUtil.glsl at
        // cf58687). Accumulated into postAdd and written to postLightingColor
        // after the lit BRDF and before tone mapping.
        if (materialParams.uUseProjector > 0.5 || materialParams.uUseProjector1 > 0.5) {
#ifdef PBR_LIT_REFRACTIVE
            float projIor = max(materialParams.uIor, 1.0);
            float projIorRatio = (projIor - 1.0) / (projIor + 1.0);
            float projDielectricBaseF0 = projIorRatio * projIorRatio;
#else
            float projDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
#endif
#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SUBSURFACE)
            vec3 projDielectricF0 = min(vec3(projDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#else
            vec3 projDielectricF0 = vec3(projDielectricBaseF0);
#endif
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
            vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);
            float projSpecAlphaScale = material.baseColor.a;
#else
            vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);
            float projSpecAlphaScale = 1.0;
#endif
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
                    materialParams.uProjUvRect0,
                    materialParams.uUseProjShadowMap > 0.5,
                    materialParams.uProjLightSpaceMatrix,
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
            // Second bound spot-light projector (slot 1 in uProjShadowMap and uProjMap
            // 2-slot gobo atlas via uProjUvRect1, or untextured cone when > 2.5).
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
                    materialParams.uProjUvRect1,
                    materialParams.uUseProjShadowMap > 1.5,
                    materialParams.uProjLightSpaceMatrix1,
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
        // Analytic amblit term (design §6, E-6 remainder, session 262; pinned
        // softenLightF.glsl:174 + atmosphericsFuncs.glsl:137-144, :154-159, :164
        // at cf58687): accumulates into postAdd alongside the projector term
        // using worldNormal before writing postLightingColor.
        float amblitDot = min(abs(dot(worldNormal, materialParams.uAmblitLightDir)), 1.0) * 0.5;
        float amblitFactor = 1.0 - amblitDot * amblitDot;
        vec3 amblitTerm = materialParams.uAmblitGrey * amblitFactor * materialParams.uAmblitWeight
            * (material.baseColor.rgb / 3.14159265)
            * (1.0 - material.metallic) * material.ambientOcclusion;
        postAdd += amblitTerm;
#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SKIP_LOCAL_BOX_PROBE)
        // Oriented box-projected local reflection probe parallax:
        // When an enclosing box probe (probe.isBox) is active and NOT already routed through
        // Filament's native Scene.indirectLight (`uLocalProbeParams.w <= 0.5`), intersect the
        // reflection ray with the oriented probe box in local coordinates, sample the prefiltered
        // local probe cubemap at roughness-mapped mip LOD, evaluate base + clearcoat + sheen IBL
        // lobes with energy conservation, and attenuate Filament's infinite-distance IBL.
        // Camera-enclosing probes set `uLocalProbeParams.w = 1.0` so this block is skipped and
        // `material.ambientOcclusion` stays intact for Filament SSAO, bent normals, SSCT, and
        // native clearcoat/sheen IBL.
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
#ifdef PBR_LIT_REFRACTIVE
                float probeIor = max(materialParams.uIor, 1.0);
                float probeIorRatio = (probeIor - 1.0) / (probeIor + 1.0);
                float probeDielectricBaseF0 = probeIorRatio * probeIorRatio;
#else
                float probeDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
#endif
#ifdef PBR_LIT_SUBSURFACE
                vec3 probeDielectricF0 = vec3(probeDielectricBaseF0);
#else
                vec3 probeDielectricF0 = min(vec3(probeDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#endif
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                vec3 probeF0 = mix(probeDielectricF0, c.rgb, material.metallic);
#else
                vec3 probeF0 = mix(probeDielectricF0, material.baseColor.rgb, material.metallic);
#endif
                // Analytic split-sum DFG BRDF approximation (Lazarov / Karis) keyed by
                // perceptual roughness and NdotV — preserves energy conservation on rough
                // and metallic surfaces without adding a LUT sampler.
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
#ifndef PBR_LIT_SUBSURFACE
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
                    vec3 probeCcNormal = getWorldGeometricNormalVector();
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
#else
                postAdd += probeContribution + probeDiffuseSh;
#endif
                // Suppress Filament's infinite-distance IBL via ambientOcclusion while
                // keeping material.reflectance intact for direct sun, moon, and local lights.
                material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);
            }
        }
#endif
