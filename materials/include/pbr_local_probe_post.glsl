        // Oriented local reflection probe parallax (box-projected or ellipsoid-projected):
        // When an enclosing non-mirror local probe (box or spherical/ellipsoidal) is active,
        // compute boundary fade and intersect the reflection ray with the oriented volume in
        // local coordinates (branching on uLocalProbeParams.z > 0.5 for spherical/ellipsoidal
        // probes), sample the prefiltered local probe cubemap at roughness-mapped mip LOD, and
        // attenuate Filament's infinite-distance IBL via ambientOcclusion to preserve energy balance.
        if (materialParams.uLocalProbeWeight > 0.001) {
            vec3 probeFragPos = getWorldPosition();
            vec3 probeRelPos = probeFragPos - materialParams.uLocalProbeCenter;
            vec3 probeLocalPos = vec3(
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
                vec3 probeToCam = getWorldCameraPosition() - probeFragPos;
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
