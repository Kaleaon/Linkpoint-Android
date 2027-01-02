        // Oriented local reflection probe parallax (box-projected or ellipsoid-projected):
        // When an enclosing non-mirror local probe (box or spherical/ellipsoidal) is active and
        // NOT already routed through Filament's native Scene.indirectLight (`uLocalProbeParams.w <= 0.5`),
        // compute boundary fade and intersect the reflection ray with the oriented volume in
        // local coordinates (branching on uLocalProbeParams.z > 0.5 for spherical/ellipsoidal
        // probes), sample the prefiltered local probe cubemap at roughness-mapped mip LOD,
        // evaluate base + clearcoat + sheen IBL lobes with energy conservation, and attenuate
        // Filament's infinite-distance IBL via ambientOcclusion. Camera-enclosing probes set
        // `uLocalProbeParams.w = 1.0` so this block is skipped and `material.ambientOcclusion`
        // stays intact for Filament SSAO, bent normals, SSCT, and native clearcoat/sheen IBL.
        if (materialParams.uLocalProbeWeight > 0.001 && materialParams.uLocalProbeParams.w <= 0.5) {
            highp vec3 probeFragPos = getWorldPosition();
            highp vec3 probeRelPos = probeFragPos - materialParams.uLocalProbeCenter;
            highp vec3 probeLocalPos = vec3(
                dot(probeRelPos, materialParams.uLocalProbeAxisX),
                dot(probeRelPos, materialParams.uLocalProbeAxisY),
                dot(probeRelPos, materialParams.uLocalProbeAxisZ)
            );
            vec3 probeHalfExt = max(materialParams.uLocalProbeHalfExtents, vec3(0.01));
            bool probeIsSphere = materialParams.uLocalProbeParams.z > 0.5;
            vec3 probeSignedNormPos = probeLocalPos / probeHalfExt;
            float probeDistNorm = probeIsSphere
                ? length(probeSignedNormPos)
                : max(abs(probeSignedNormPos.x), max(abs(probeSignedNormPos.y), abs(probeSignedNormPos.z)));
            float probeFade = 1.0 - smoothstep(0.85, 1.0, probeDistNorm);
            float probeBlend = clamp(materialParams.uLocalProbeWeight * probeFade, 0.0, 1.0);
            if (probeBlend > 0.001) {
                highp vec3 probeToCam = getWorldCameraPosition() - probeFragPos;
                vec3 probeV = probeToCam / max(length(probeToCam), 0.001);
                vec3 probeR = reflect(-probeV, worldNormal);
                vec3 probeLocalR = vec3(
                    dot(probeR, materialParams.uLocalProbeAxisX),
                    dot(probeR, materialParams.uLocalProbeAxisY),
                    dot(probeR, materialParams.uLocalProbeAxisZ)
                );
                float probeTHit = 0.0;
                if (probeIsSphere) {
                    vec3 probeRNorm = probeLocalR / probeHalfExt;
                    float probeA = dot(probeRNorm, probeRNorm);
                    float probeB = dot(probeSignedNormPos, probeRNorm);
                    float probeC = dot(probeSignedNormPos, probeSignedNormPos) - 1.0;
                    float probeDisc = probeB * probeB - probeA * probeC;
                    if (probeA > 1e-6 && probeDisc >= 0.0) {
                        probeTHit = max((-probeB + sqrt(probeDisc)) / probeA, 0.0);
                    }
                } else {
                    vec3 probeSafeR = vec3(
                        abs(probeLocalR.x) > 1e-4 ? probeLocalR.x : (probeLocalR.x >= 0.0 ? 1e-4 : -1e-4),
                        abs(probeLocalR.y) > 1e-4 ? probeLocalR.y : (probeLocalR.y >= 0.0 ? 1e-4 : -1e-4),
                        abs(probeLocalR.z) > 1e-4 ? probeLocalR.z : (probeLocalR.z >= 0.0 ? 1e-4 : -1e-4)
                    );
                    vec3 probeTMax = (probeHalfExt - probeLocalPos) / probeSafeR;
                    vec3 probeTMin = (-probeHalfExt - probeLocalPos) / probeSafeR;
                    vec3 probeTLargest = max(probeTMax, probeTMin);
                    probeTHit = max(min(min(probeTLargest.x, probeTLargest.y), probeTLargest.z), 0.0);
                }
                vec3 probeHitOffset = probeRelPos + probeR * probeTHit;
                float probeHitLenSq = dot(probeHitOffset, probeHitOffset);
                vec3 probeSampleDir = (probeHitLenSq > 1e-8)
                    ? (probeHitOffset * inversesqrt(probeHitLenSq))
                    : probeR;
                float probeRoughness = clamp(material.roughness, 0.04, 1.0);
                float probeLod = probeRoughness * max(materialParams.uLocalProbeParams.x, 0.0);
                vec3 probeBoxRadiance = textureLod(materialParams_uLocalProbeMap, probeSampleDir, probeLod).rgb;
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
                vec3 probeDiffuseColor = c.rgb * (1.0 - material.metallic) * postDiffuseTransmissionScale;
#else
                vec3 probeDiffuseColor = material.baseColor.rgb * (1.0 - material.metallic) * postDiffuseTransmissionScale;
#endif
                vec3 probeDiffuseSh = (probeDiffuseColor / 3.14159265) * evalShDiffuse(worldNormal) * pbrGtaoMultiBounce(surfaceAo, probeDiffuseColor) * probeBlend;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
                probeDiffuseSh *= material.baseColor.a;
#endif
#ifndef PBR_LIT_SUBSURFACE
                // Analytic sheen and clearcoat IBL lobes for secondary local probes with
                // energy-conserving base attenuation (`probeSheenScaling * (1.0 - Fc)`).
                float probeSheenScaling = 1.0;
                vec3 probeSheenContribution = vec3(0.0);
                float probeSheenMax = max(material.sheenColor.r, max(material.sheenColor.g, material.sheenColor.b));
                if (probeSheenMax > 0.001) {
                    float probeSheenRoughness = clamp(material.sheenRoughness, 0.04, 1.0);
                    float probeSheenDfg = pbrSheenDfg(probeNdotV, probeSheenRoughness);
                    float probeSheenLod = probeSheenRoughness * max(materialParams.uLocalProbeParams.x, 0.0);
                    vec3 probeSheenRadiance = textureLod(materialParams_uLocalProbeMap, probeSampleDir, probeSheenLod).rgb;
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
//!ifdef PBR_LIT_EXT_LOCAL_PROBE
                    vec3 probeCcNormal = normalize(getWorldTangentFrame() * material.clearCoatNormal);
//!endif
//!ifndef PBR_LIT_EXT_LOCAL_PROBE
                    vec3 probeCcNormal = getWorldGeometricNormalVector();
//!endif
                    float probeCcNoV = max(dot(probeCcNormal, probeV), 0.001);
                    float probeCcRoughness = clamp(material.clearCoatRoughness, 0.04, 1.0);
                    float probeCcFc = pbrClearCoatFresnel(probeCcNoV, probeCcStrength);
                    probeCcAttenuation = 1.0 - probeCcFc;
                    vec3 probeCcR = reflect(-probeV, probeCcNormal);
                    vec3 probeCcSampleDir;
                    if (probeIsSphere) {
                        vec3 probeCcLocalR = vec3(
                            dot(probeCcR, materialParams.uLocalProbeAxisX),
                            dot(probeCcR, materialParams.uLocalProbeAxisY),
                            dot(probeCcR, materialParams.uLocalProbeAxisZ)
                        );
                        vec3 probeCcRNorm = probeCcLocalR / probeHalfExt;
                        float probeCcA = dot(probeCcRNorm, probeCcRNorm);
                        float probeCcB = dot(probeSignedNormPos, probeCcRNorm);
                        float probeCcC = dot(probeSignedNormPos, probeSignedNormPos) - 1.0;
                        float probeCcDisc = probeCcB * probeCcB - probeCcA * probeCcC;
                        float probeCcTHit = (probeCcA > 1e-6 && probeCcDisc >= 0.0)
                            ? max((-probeCcB + sqrt(probeCcDisc)) / probeCcA, 0.0)
                            : 0.0;
                        vec3 probeCcHitOffset = probeRelPos + probeCcR * probeCcTHit;
                        float probeCcHitLenSq = dot(probeCcHitOffset, probeCcHitOffset);
                        probeCcSampleDir = (probeCcHitLenSq > 1e-8)
                            ? (probeCcHitOffset * inversesqrt(probeCcHitLenSq))
                            : probeCcR;
                    } else {
                        probeCcSampleDir = pbrBoxProjectDir(
                            probeFragPos,
                            probeCcR,
                            probeLocalPos,
                            probeHalfExt,
                            materialParams.uLocalProbeCenter,
                            materialParams.uLocalProbeAxisX,
                            materialParams.uLocalProbeAxisY,
                            materialParams.uLocalProbeAxisZ
                        );
                    }
                    float probeCcLod = probeCcRoughness * max(materialParams.uLocalProbeParams.x, 0.0);
                    vec3 probeCcRadiance = textureLod(materialParams_uLocalProbeMap, probeCcSampleDir, probeCcLod).rgb;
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
