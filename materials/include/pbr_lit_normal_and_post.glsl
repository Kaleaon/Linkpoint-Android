        vec3 worldNormal = getWorldNormalVector();
        vec3 postAdd = vec3(0.0);
        // Spot-light projector postLighting term (design §6, E-3 material
        // pass, session 246; pinned spotLightF.glsl + deferredUtil.glsl at
        // cf58687). Accumulated into postAdd and written to postLightingColor
        // after the lit BRDF and before tone mapping.
        if (materialParams.uUseProjector > 0.5) {
            highp vec3 projPos = getWorldPosition();
            vec3 projToCenter = projPos - materialParams.uProjCenter;
            float projCenterDist = length(projToCenter);
            vec3 projRel = projPos - materialParams.uProjOrigin;
            float projZ = dot(projRel, materialParams.uProjAxis);
            if (projCenterDist < materialParams.uProjSize && projZ >= materialParams.uProjNear) {
                float projX = dot(projRel, materialParams.uProjRight);
                float projY = dot(projRel, materialParams.uProjUp);
                vec2 projTc = vec2(0.5) + 0.5 * vec2(
                    projX / (projZ * materialParams.uProjTanHalfFov * materialParams.uProjAspect),
                    projY / (projZ * materialParams.uProjTanHalfFov));
                if (all(greaterThan(projTc, vec2(0.0))) && all(lessThan(projTc, vec2(1.0)))) {
                    float projLdist = dot(projPos - materialParams.uProjCenter, materialParams.uProjAxis);
                    float projDiff = clamp((projLdist - materialParams.uProjFocus) / materialParams.uProjRange, 0.0, 1.0);
                    float projLod = projDiff * materialParams.uProjLod;
                    vec4 projPlcol = textureLod(materialParams_uProjMap, projTc, projLod);
                    if (materialParams.uUseProjector > 1.5) {
                        projPlcol.rgb = srgbToLinear(projPlcol.rgb);
                    }
                    float projDet = materialParams.uProjLod > 0.0 ? min(projLod / (materialParams.uProjLod * 0.5), 1.0) : 1.0;
                    float projEdge = 0.25 * projDet;
                    float projDmin = min(0.5 - abs(projTc.x - 0.5), 0.5 - abs(projTc.y - 0.5));
                    float projEdgeFade = projEdge > 0.0 ? clamp(projDmin / projEdge, 0.0, 1.0) : 1.0;
                    vec3 projDlit = materialParams.uProjColor * projPlcol.rgb * projPlcol.a * projEdgeFade;
                    float projDistN = projCenterDist / materialParams.uProjSize;
                    float projAtten = 1.0 - clamp((projDistN + materialParams.uProjFalloff) / (1.0 + materialParams.uProjFalloff), 0.0, 1.0);
                    float projDistAtten = projAtten * projAtten * 2.0;
                    vec3 projL = normalize(materialParams.uProjOrigin - projPos);
                    float projNl = max(dot(worldNormal, projL), 0.0);
                    // Dynamic 2-slot reversed-Z depth shadow atlas with manual
                    // bilinear PCF clamped strictly inside slot 0 [0.0, 0.5];
                    // falls back to uProjShadow (1.0) when shadows are disabled
                    // or Battery Saver is active.
                    float projShadow = materialParams.uProjShadow;
                    if (materialParams.uUseProjShadowMap > 0.5) {
                        highp vec4 projClip = materialParams.uProjLightSpaceMatrix * vec4(projPos, 1.0);
                        if (projClip.w > 0.0) {
                            highp vec3 projNdc = projClip.xyz / projClip.w;
                            highp vec2 projTileUv = uvToRenderTargetUV(projNdc.xy * 0.5 + vec2(0.5));
                            if (all(greaterThanEqual(projTileUv, vec2(0.0))) && all(lessThanEqual(projTileUv, vec2(1.0)))) {
                                highp float projBias = max(0.005 * (1.0 - projNl), 0.001) * projNdc.z;
                                highp float projRefDepth = projNdc.z + projBias;
                                highp vec2 projTexel = materialParams.uProjShadowTexelSize.xy;
                                highp vec2 projAtlasDims = materialParams.uProjShadowTexelSize.zw;
                                highp vec2 projAtlasUv = vec2(projTileUv.x * 0.5, projTileUv.y);
                                highp vec2 projTexelPos = projAtlasUv * projAtlasDims - vec2(0.5);
                                highp vec2 projFrac = fract(projTexelPos);
                                highp vec2 projBaseUv = (floor(projTexelPos) + vec2(0.5)) * projTexel;
                                highp vec2 projTileMin = vec2(0.5 * projTexel.x, 0.5 * projTexel.y);
                                highp vec2 projTileMax = vec2(0.5 - 0.5 * projTexel.x, 1.0 - 0.5 * projTexel.y);
                                highp float projD00 = texture(materialParams_uProjShadowMap, clamp(projBaseUv, projTileMin, projTileMax)).r;
                                highp float projD10 = texture(materialParams_uProjShadowMap, clamp(projBaseUv + vec2(projTexel.x, 0.0), projTileMin, projTileMax)).r;
                                highp float projD01 = texture(materialParams_uProjShadowMap, clamp(projBaseUv + vec2(0.0, projTexel.y), projTileMin, projTileMax)).r;
                                highp float projD11 = texture(materialParams_uProjShadowMap, clamp(projBaseUv + projTexel, projTileMin, projTileMax)).r;
                                float projS00 = step(projD00, projRefDepth);
                                float projS10 = step(projD10, projRefDepth);
                                float projS01 = step(projD01, projRefDepth);
                                float projS11 = step(projD11, projRefDepth);
                                projShadow = mix(mix(projS00, projS10, projFrac.x), mix(projS01, projS11, projFrac.x), projFrac.y);
                            }
                        }
                    }
                    vec3 projToCam = getWorldCameraPosition() - projPos;
                    vec3 projV = projToCam / max(length(projToCam), 0.001);
                    vec3 projHalfSum = projV + projL;
                    float projHalfLen = length(projHalfSum);
                    vec3 projH = projHalfLen > 1e-4 ? (projHalfSum / projHalfLen) : worldNormal;
                    float projNdotV = max(dot(worldNormal, projV), 0.001);
                    float projNdotH = max(dot(worldNormal, projH), 0.0);
                    float projHdotV = clamp(dot(projH, projV), 0.0, 1.0);
                    float projRoughness = clamp(material.roughness, 0.04, 1.0);
                    float projDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
#ifndef TERRAIN_SKIP_LOCAL_BOX_PROBE
                    vec3 projDielectricF0 = min(vec3(projDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#else
                    vec3 projDielectricF0 = vec3(projDielectricBaseF0);
#endif
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                    vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);
#else
                    vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);
#endif
                    vec3 projF = projF0 + (vec3(1.0) - projF0) * pow(1.0 - projHdotV, 5.0);
                    float projA = projRoughness * projRoughness;
                    float projA2 = max(projA * projA, 0.0001);
                    float projDenomD = projNdotH * projNdotH * (projA2 - 1.0) + 1.0;
                    float projD = projA2 / max(3.14159265 * projDenomD * projDenomD, 0.0001);
                    float projK = (projRoughness + 1.0) * (projRoughness + 1.0) * 0.125;
                    float projGv = projNdotV / (projNdotV * (1.0 - projK) + projK);
                    float projGl = projNl / (projNl * (1.0 - projK) + projK);
                    float projG = projGv * projGl;
                    vec3 projSpecBrdf = (projD * projG * projF) / max(4.0 * projNdotV * projNl, 0.001);
                    vec3 projKd = (vec3(1.0) - projF) * (1.0 - material.metallic);
                    vec3 projRadiance = projDlit * 3.25 * projDistAtten * projShadow * projNl;
                    vec3 projDiffuse = projRadiance * projKd * (material.baseColor.rgb / 3.14159265);
                    vec3 projSpec = projRadiance * projSpecBrdf;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                    projSpec *= material.baseColor.a;
#endif
                    vec4 projAmbTex = textureLod(materialParams_uProjMap, projTc, materialParams.uProjLod);
                    if (materialParams.uUseProjector > 1.5) {
                        projAmbTex.rgb = srgbToLinear(projAmbTex.rgb);
                    }
                    vec2 projAmbOff = projTc - vec2(0.5);
                    float projRadial = clamp((0.25 - dot(projAmbOff, projAmbOff)) / 0.25, 0.0, 1.0);
                    vec3 projAmbRgb = projAmbTex.rgb * projAmbTex.a * projRadial;
                    float projAmbDa = materialParams.uProjAmbiance * (1.0 + (projNl * projNl * 0.5 + 0.5));
                    projAmbDa *= projDistAtten;
                    projAmbDa = min(projAmbDa, 1.0 - projNl);
                    vec3 projAmb = projAmbDa * materialParams.uProjColor * projAmbRgb * 3.25
                        * (material.baseColor.rgb / 3.14159265)
                        * (1.0 - material.metallic) * material.ambientOcclusion;
                    postAdd += projDiffuse + projSpec + projAmb;
                }
            }
        }
        // Second bound spot-light projector (slot 1 in uProjShadowMap; shares
        // uProjMap when uUseProjector1 < 2.5, or uses untextured cone when > 2.5).
        if (materialParams.uUseProjector1 > 0.5) {
            highp vec3 projPos1 = getWorldPosition();
            vec3 projToCenter1 = projPos1 - materialParams.uProjCenter1;
            float projCenterDist1 = length(projToCenter1);
            vec3 projRel1 = projPos1 - materialParams.uProjOrigin1;
            float projZ1 = dot(projRel1, materialParams.uProjAxis1);
            if (projCenterDist1 < materialParams.uProjSize1 && projZ1 >= materialParams.uProjNear1) {
                float projX1 = dot(projRel1, materialParams.uProjRight1);
                float projY1 = dot(projRel1, materialParams.uProjUp1);
                vec2 projTc1 = vec2(0.5) + 0.5 * vec2(
                    projX1 / (projZ1 * materialParams.uProjTanHalfFov1 * materialParams.uProjAspect1),
                    projY1 / (projZ1 * materialParams.uProjTanHalfFov1));
                if (all(greaterThan(projTc1, vec2(0.0))) && all(lessThan(projTc1, vec2(1.0)))) {
                    float projLdist1 = dot(projPos1 - materialParams.uProjCenter1, materialParams.uProjAxis1);
                    float projDiff1 = clamp((projLdist1 - materialParams.uProjFocus1) / materialParams.uProjRange1, 0.0, 1.0);
                    float projLod1 = projDiff1 * materialParams.uProjLod1;
                    vec4 projPlcol1 = vec4(1.0);
                    if (materialParams.uUseProjector1 < 2.5) {
                        projPlcol1 = textureLod(materialParams_uProjMap, projTc1, projLod1);
                        if (materialParams.uUseProjector1 > 1.5) {
                            projPlcol1.rgb = srgbToLinear(projPlcol1.rgb);
                        }
                    }
                    float projDet1 = materialParams.uProjLod1 > 0.0 ? min(projLod1 / (materialParams.uProjLod1 * 0.5), 1.0) : 1.0;
                    float projEdge1 = 0.25 * projDet1;
                    float projDmin1 = min(0.5 - abs(projTc1.x - 0.5), 0.5 - abs(projTc1.y - 0.5));
                    float projEdgeFade1 = projEdge1 > 0.0 ? clamp(projDmin1 / projEdge1, 0.0, 1.0) : 1.0;
                    vec3 projDlit1 = materialParams.uProjColor1 * projPlcol1.rgb * projPlcol1.a * projEdgeFade1;
                    float projDistN1 = projCenterDist1 / materialParams.uProjSize1;
                    float projAtten1 = 1.0 - clamp((projDistN1 + materialParams.uProjFalloff1) / (1.0 + materialParams.uProjFalloff1), 0.0, 1.0);
                    float projDistAtten1 = projAtten1 * projAtten1 * 2.0;
                    vec3 projL1 = normalize(materialParams.uProjOrigin1 - projPos1);
                    float projNl1 = max(dot(worldNormal, projL1), 0.0);
                    float projShadow1 = materialParams.uProjShadow;
                    if (materialParams.uUseProjShadowMap > 1.5) {
                        highp vec4 projClip1 = materialParams.uProjLightSpaceMatrix1 * vec4(projPos1, 1.0);
                        if (projClip1.w > 0.0) {
                            highp vec3 projNdc1 = projClip1.xyz / projClip1.w;
                            highp vec2 projTileUv1 = uvToRenderTargetUV(projNdc1.xy * 0.5 + vec2(0.5));
                            if (all(greaterThanEqual(projTileUv1, vec2(0.0))) && all(lessThanEqual(projTileUv1, vec2(1.0)))) {
                                highp float projBias1 = max(0.005 * (1.0 - projNl1), 0.001) * projNdc1.z;
                                highp float projRefDepth1 = projNdc1.z + projBias1;
                                highp vec2 projTexel1 = materialParams.uProjShadowTexelSize.xy;
                                highp vec2 projAtlasDims1 = materialParams.uProjShadowTexelSize.zw;
                                highp vec2 projAtlasUv1 = vec2(0.5 + projTileUv1.x * 0.5, projTileUv1.y);
                                highp vec2 projTexelPos1 = projAtlasUv1 * projAtlasDims1 - vec2(0.5);
                                highp vec2 projFrac1 = fract(projTexelPos1);
                                highp vec2 projBaseUv1 = (floor(projTexelPos1) + vec2(0.5)) * projTexel1;
                                highp vec2 projTileMin1 = vec2(0.5 + 0.5 * projTexel1.x, 0.5 * projTexel1.y);
                                highp vec2 projTileMax1 = vec2(1.0 - 0.5 * projTexel1.x, 1.0 - 0.5 * projTexel1.y);
                                highp float projD00_1 = texture(materialParams_uProjShadowMap, clamp(projBaseUv1, projTileMin1, projTileMax1)).r;
                                highp float projD10_1 = texture(materialParams_uProjShadowMap, clamp(projBaseUv1 + vec2(projTexel1.x, 0.0), projTileMin1, projTileMax1)).r;
                                highp float projD01_1 = texture(materialParams_uProjShadowMap, clamp(projBaseUv1 + vec2(0.0, projTexel1.y), projTileMin1, projTileMax1)).r;
                                highp float projD11_1 = texture(materialParams_uProjShadowMap, clamp(projBaseUv1 + projTexel1, projTileMin1, projTileMax1)).r;
                                float projS00_1 = step(projD00_1, projRefDepth1);
                                float projS10_1 = step(projD10_1, projRefDepth1);
                                float projS01_1 = step(projD01_1, projRefDepth1);
                                float projS11_1 = step(projD11_1, projRefDepth1);
                                projShadow1 = mix(mix(projS00_1, projS10_1, projFrac1.x), mix(projS01_1, projS11_1, projFrac1.x), projFrac1.y);
                            }
                        }
                    }
                    vec3 projToCam1 = getWorldCameraPosition() - projPos1;
                    vec3 projV1 = projToCam1 / max(length(projToCam1), 0.001);
                    vec3 projHalfSum1 = projV1 + projL1;
                    float projHalfLen1 = length(projHalfSum1);
                    vec3 projH1 = projHalfLen1 > 1e-4 ? (projHalfSum1 / projHalfLen1) : worldNormal;
                    float projNdotV1 = max(dot(worldNormal, projV1), 0.001);
                    float projNdotH1 = max(dot(worldNormal, projH1), 0.0);
                    float projHdotV1 = clamp(dot(projH1, projV1), 0.0, 1.0);
                    float projRoughness1 = clamp(material.roughness, 0.04, 1.0);
                    float projDielectricBaseF0_1 = 0.16 * material.reflectance * material.reflectance;
#ifndef TERRAIN_SKIP_LOCAL_BOX_PROBE
                    vec3 projDielectricF0_1 = min(vec3(projDielectricBaseF0_1) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#else
                    vec3 projDielectricF0_1 = vec3(projDielectricBaseF0_1);
#endif
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                    vec3 projF0_1 = mix(projDielectricF0_1, c.rgb, material.metallic);
#else
                    vec3 projF0_1 = mix(projDielectricF0_1, material.baseColor.rgb, material.metallic);
#endif
                    vec3 projF1 = projF0_1 + (vec3(1.0) - projF0_1) * pow(1.0 - projHdotV1, 5.0);
                    float projA_1 = projRoughness1 * projRoughness1;
                    float projA2_1 = max(projA_1 * projA_1, 0.0001);
                    float projDenomD1 = projNdotH1 * projNdotH1 * (projA2_1 - 1.0) + 1.0;
                    float projD1 = projA2_1 / max(3.14159265 * projDenomD1 * projDenomD1, 0.0001);
                    float projK1 = (projRoughness1 + 1.0) * (projRoughness1 + 1.0) * 0.125;
                    float projGv1 = projNdotV1 / (projNdotV1 * (1.0 - projK1) + projK1);
                    float projGl1 = projNl1 / (projNl1 * (1.0 - projK1) + projK1);
                    float projG1 = projGv1 * projGl1;
                    vec3 projSpecBrdf1 = (projD1 * projG1 * projF1) / max(4.0 * projNdotV1 * projNl1, 0.001);
                    vec3 projKd1 = (vec3(1.0) - projF1) * (1.0 - material.metallic);
                    vec3 projRadiance1 = projDlit1 * 3.25 * projDistAtten1 * projShadow1 * projNl1;
                    vec3 projDiffuse1 = projRadiance1 * projKd1 * (material.baseColor.rgb / 3.14159265);
                    vec3 projSpec1 = projRadiance1 * projSpecBrdf1;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                    projSpec1 *= material.baseColor.a;
#endif
                    vec4 projAmbTex1 = vec4(1.0);
                    if (materialParams.uUseProjector1 < 2.5) {
                        projAmbTex1 = textureLod(materialParams_uProjMap, projTc1, materialParams.uProjLod1);
                        if (materialParams.uUseProjector1 > 1.5) {
                            projAmbTex1.rgb = srgbToLinear(projAmbTex1.rgb);
                        }
                    }
                    vec2 projAmbOff1 = projTc1 - vec2(0.5);
                    float projRadial1 = clamp((0.25 - dot(projAmbOff1, projAmbOff1)) / 0.25, 0.0, 1.0);
                    vec3 projAmbRgb1 = projAmbTex1.rgb * projAmbTex1.a * projRadial1;
                    float projAmbDa1 = materialParams.uProjAmbiance1 * (1.0 + (projNl1 * projNl1 * 0.5 + 0.5));
                    projAmbDa1 *= projDistAtten1;
                    projAmbDa1 = min(projAmbDa1, 1.0 - projNl1);
                    vec3 projAmb1 = projAmbDa1 * materialParams.uProjColor1 * projAmbRgb1 * 3.25
                        * (material.baseColor.rgb / 3.14159265)
                        * (1.0 - material.metallic) * material.ambientOcclusion;
                    postAdd += projDiffuse1 + projSpec1 + projAmb1;
                }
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
#ifndef TERRAIN_SKIP_LOCAL_BOX_PROBE
        // Oriented box-projected local reflection probe parallax:
        // When an enclosing box probe (probe.isBox) is active, intersect the reflection
        // ray with the oriented probe box in local coordinates, sample the prefiltered
        // local probe cubemap at roughness-mapped mip LOD, and attenuate Filament's
        // infinite-distance IBL specular to preserve energy balance.
        if (materialParams.uLocalProbeWeight > 0.001) {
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
                vec3 probeLocalR = vec3(
                    dot(probeR, materialParams.uLocalProbeAxisX),
                    dot(probeR, materialParams.uLocalProbeAxisY),
                    dot(probeR, materialParams.uLocalProbeAxisZ)
                );
                vec3 probeSafeR = vec3(
                    abs(probeLocalR.x) > 1e-4 ? probeLocalR.x : (probeLocalR.x >= 0.0 ? 1e-4 : -1e-4),
                    abs(probeLocalR.y) > 1e-4 ? probeLocalR.y : (probeLocalR.y >= 0.0 ? 1e-4 : -1e-4),
                    abs(probeLocalR.z) > 1e-4 ? probeLocalR.z : (probeLocalR.z >= 0.0 ? 1e-4 : -1e-4)
                );
                vec3 probeTMax = (probeHalfExt - probeLocalPos) / probeSafeR;
                vec3 probeTMin = (-probeHalfExt - probeLocalPos) / probeSafeR;
                vec3 probeTLargest = max(probeTMax, probeTMin);
                float probeTHit = max(min(min(probeTLargest.x, probeTLargest.y), probeTLargest.z), 0.0);
                vec3 probeHitWorld = probeFragPos + probeR * probeTHit;
                vec3 probeBoxDir = normalize(probeHitWorld - materialParams.uLocalProbeCenter);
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
                postAdd += probeContribution + probeDiffuseSh;
                // Suppress Filament's infinite-distance IBL via ambientOcclusion while
                // keeping material.reflectance intact for direct sun, moon, and local lights.
                material.ambientOcclusion *= max(1.0 - probeBlend, 0.0);
            }
        }
#endif
