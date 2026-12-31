        if (materialParams.uLegacySpecularMode > 0.5) {
            vec4 specSample = vec4(1.0);
            if (materialParams.uUseMetallicRoughnessMap > 0.5) {
                vec2 specUv = teUv(rawUv, materialParams.uKhrMrXform.zw, materialParams.uKhrMrXform.xy, materialParams.uKhrMrRotation);
                specSample = texture(materialParams_uMetallicRoughnessMap, specUv);
            }
            vec3 specTint = specSample.rgb * materialParams.uSpecColor;
            float specPeak = clamp(max(specTint.r, max(specTint.g, specTint.b)), 0.0, 1.0);
            vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);
            float gloss = clamp(materialParams.uSpecExp * normalAlpha, 0.0, 1.0);
            float env = clamp(materialParams.uEnvIntensity * specSample.a, 0.0, 1.0);
            material.roughness = clamp((1.0 - gloss) * (1.0 - 0.5 * env), 0.08, 1.0);
            material.metallic = 0.0;
            material.reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);
            material.specularFactor = 1.0;
            material.specularColorFactor = srgbToLinear(clamp(specChroma, 0.0, 1.0));
            material.ambientOcclusion = 1.0;
            material.clearCoat = 0.0;
            material.clearCoatRoughness = 0.0;
            material.sheenColor = vec3(0.0);
            material.sheenRoughness = 0.0;
            material.anisotropy = 0.0;
            material.anisotropyDirection = vec3(1.0, 0.0, 0.0);
            material.diffuseTransmission = 0.0;
            material.diffuseTransmissionColor = vec3(0.0);
            material.iridescence = 0.0;
        } else {
            float packedOcc = 1.0;
            if (materialParams.uUseMetallicRoughnessMap > 0.5) {
                vec2 mruv = khrUv(uv, materialParams.uKhrMrXform, materialParams.uKhrMrRotation);
                vec4 mr = texture(materialParams_uMetallicRoughnessMap, mruv);
                material.roughness = mr.g * materialParams.uRoughness;
                material.metallic = mr.b * materialParams.uMetallic;
                packedOcc = mr.r;
            } else {
                material.roughness = materialParams.uRoughness;
                material.metallic = materialParams.uMetallic;
            }
            if (materialParams.uUseOcclusionMap > 0.5 && materialParams.uUseMetallicRoughnessMap > 0.5) {
                material.ambientOcclusion = mix(1.0, packedOcc, materialParams.uOcclusionStrength);
            } else {
                material.ambientOcclusion = 1.0;
            }
            float clampedIor = max(materialParams.uIor, 1.0);
            float iorRatio = (clampedIor - 1.0) / (clampedIor + 1.0);
            material.reflectance = 2.5 * iorRatio;
            float specFactor = clamp(materialParams.uSpecularFactor, 0.0, 1.0);
            vec3 specColorFactor = max(materialParams.uSpecularColorFactor, vec3(0.0));
            if (materialParams.uUseSpecularMap > 0.5 && materialParams.uSpecularChannelMask > 0.5) {
                vec2 specUv = khrUv(uv, materialParams.uKhrSpecularXform, materialParams.uKhrSpecularRotation);
                vec4 specTex = texture(materialParams_uSpecularMap, specUv);
                float specMask = floor(materialParams.uSpecularChannelMask + 0.5);
                bool useSpecAlpha = mod(specMask, 2.0) > 0.5;
                bool useSpecRgb = specMask >= 1.5;
                if (useSpecAlpha) {
                    specFactor *= specTex.a;
                }
                if (useSpecRgb) {
                    if (materialParams.uUseSpecularMap > 1.5) {
                        specTex.rgb = srgbToLinear(specTex.rgb);
                    }
                    specColorFactor *= specTex.rgb;
                }
            }
            material.specularFactor = specFactor;
            material.specularColorFactor = specColorFactor;
            // KHR_materials_clearcoat: bit 0 = R -> clearCoat, bit 1 = G -> clearCoatRoughness.
            float ccFactor = clamp(materialParams.uClearCoat, 0.0, 1.0);
            float ccRoughness = clamp(materialParams.uClearCoatRoughness, 0.0, 1.0);
            vec4 ccTex = vec4(1.0);
            bool hasCcSample = false;
            if (materialParams.uUseClearcoatMap > 0.5 && materialParams.uClearcoatChannelMask > 0.5) {
                vec2 ccUv = khrUv(uv, materialParams.uKhrClearcoatXform, materialParams.uKhrClearcoatRotation);
                ccTex = texture(materialParams_uClearcoatMap, ccUv);
                hasCcSample = true;
                float ccMask = floor(materialParams.uClearcoatChannelMask + 0.5);
                if (mod(ccMask, 2.0) > 0.5) {
                    ccFactor *= ccTex.r;
                }
                if (ccMask >= 1.5) {
                    ccRoughness *= ccTex.g;
                }
            }
            material.clearCoat = clamp(ccFactor, 0.0, 1.0);
            material.clearCoatRoughness = clamp(ccRoughness, 0.0, 1.0);
            // KHR_materials_iridescence: native Filament inputs with optional linear maps packed
            // into uClearcoatMap (bit 0 = factor, bit 1 = thickness, bit 2 = BA channels from
            // RGBA8 clearcoat+iridescence repack; otherwise RG channels).
            float iridFactor = clamp(materialParams.uIridescenceFactor, 0.0, 1.0);
            float iridThickness = max(materialParams.uIridescenceThickness, 0.0);
            if (materialParams.uUseClearcoatMap > 0.5 && materialParams.uIridescenceChannelMask > 0.5) {
                float iridMask = floor(materialParams.uIridescenceChannelMask + 0.5);
                bool iridInBa = iridMask >= 3.5;
                float iridChannelBits = iridInBa ? (iridMask - 4.0) : iridMask;
                bool useIridFactor = mod(iridChannelBits, 2.0) > 0.5;
                bool useIridThickness = iridChannelBits >= 1.5;
                vec4 iridTex;
                if (iridInBa && hasCcSample) {
                    iridTex = ccTex;
                } else {
                    vec2 iridUv = khrUv(uv, materialParams.uKhrIridescenceXform, materialParams.uKhrIridescenceRotation);
                    iridTex = texture(materialParams_uClearcoatMap, iridUv);
                }
                float factorSample = iridInBa ? iridTex.b : iridTex.r;
                float thicknessSample = iridInBa ? iridTex.a : iridTex.g;
                if (useIridFactor) {
                    iridFactor *= factorSample;
                }
                if (useIridThickness) {
                    float iridThicknessMin = max(materialParams.uIridescenceThicknessMin, 0.0);
                    iridThickness = mix(iridThicknessMin, iridThickness, thicknessSample);
                }
            }
            material.iridescence = clamp(iridFactor, 0.0, 1.0);
            material.iridescenceIor = max(materialParams.uIridescenceIor, 1.0);
            material.iridescenceThickness = max(iridThickness, 0.0);
            // KHR_materials_sheen: bit 0 = sRGB RGB -> sheenColor, bit 1 = linear A -> sheenRoughness.
            vec3 shColor = clamp(materialParams.uSheenColor, vec3(0.0), vec3(1.0));
            float shRoughness = clamp(materialParams.uSheenRoughness, 0.0, 1.0);
            if (materialParams.uUseSheenMap > 0.5 && materialParams.uSheenChannelMask > 0.5) {
                vec2 shUv = khrUv(uv, materialParams.uKhrSheenXform, materialParams.uKhrSheenRotation);
                vec4 shTex = texture(materialParams_uSheenMap, shUv);
                float shMask = floor(materialParams.uSheenChannelMask + 0.5);
                if (mod(shMask, 2.0) > 0.5) {
                    if (materialParams.uUseSheenMap > 1.5) {
                        shTex.rgb = srgbToLinear(shTex.rgb);
                    }
                    shColor *= shTex.rgb;
                }
                if (shMask >= 1.5) {
                    shRoughness *= shTex.a;
                }
            }
            material.sheenColor = clamp(shColor, vec3(0.0), vec3(1.0));
            material.sheenRoughness = clamp(shRoughness, 0.0, 1.0);
            // KHR_materials_anisotropy: RG = tangent-space direction [-1,1] rotated by uAnisotropyDirection.xy, B = strength.
            float anisoStrength = clamp(materialParams.uAnisotropy, -1.0, 1.0);
            vec3 anisoDir = materialParams.uAnisotropyDirection;
//!ifdef PBR_LIT_EXT_HAS_ANISOTROPY_MAP
            if (materialParams.uUseAnisotropyMap > 0.5) {
                vec2 anisoUv = khrUv(uv, materialParams.uKhrAnisotropyXform, materialParams.uKhrAnisotropyRotation);
                vec3 anisoTex = texture(materialParams_uAnisotropyMap, anisoUv).rgb;
                vec2 texDir = anisoTex.rg * 2.0 - 1.0;
                vec2 rot = anisoDir.xy;
                vec2 rotatedDir = vec2(
                    rot.x * texDir.x - rot.y * texDir.y,
                    rot.y * texDir.x + rot.x * texDir.y
                );
                float dirLen = length(rotatedDir);
                anisoDir = dirLen > 1e-4 ? vec3(rotatedDir / dirLen, 0.0) : vec3(1.0, 0.0, 0.0);
                anisoStrength *= anisoTex.b;
            }
//!endif
            material.anisotropy = clamp(anisoStrength, -1.0, 1.0);
            material.anisotropyDirection = anisoDir;
            // KHR_materials_diffuse_transmission: shares uSheenMap (bit 0 = linear A -> factor,
            // bit 1 = sRGB RGB -> diffuseTransmissionColor) with zero additional samplers.
            float dtFactor = clamp(materialParams.uDiffuseTransmissionFactor, 0.0, 1.0);
            vec3 dtColor = clamp(materialParams.uDiffuseTransmissionColor, vec3(0.0), vec3(1.0));
            if (materialParams.uUseSheenMap > 0.5 && materialParams.uDiffuseTransmissionChannelMask > 0.5) {
                vec2 dtUv = khrUv(uv, materialParams.uKhrDiffuseTransmissionXform, materialParams.uKhrDiffuseTransmissionRotation);
                vec4 dtTex = texture(materialParams_uSheenMap, dtUv);
                float dtMask = floor(materialParams.uDiffuseTransmissionChannelMask + 0.5);
                if (mod(dtMask, 2.0) > 0.5) {
                    dtFactor *= dtTex.a;
                }
                if (dtMask >= 1.5) {
                    if (materialParams.uUseSheenMap > 1.5) {
                        dtTex.rgb = srgbToLinear(dtTex.rgb);
                    }
                    dtColor *= dtTex.rgb;
                }
            }
            material.diffuseTransmission = clamp(dtFactor, 0.0, 1.0);
            material.diffuseTransmissionColor = clamp(dtColor, vec3(0.0), vec3(1.0));
        }
        vec3 emissive = materialParams.uEmissive;
        if (materialParams.uUseEmissiveMap > 0.5) {
            vec2 euv = khrUv(uv, materialParams.uKhrEmissiveXform, materialParams.uKhrEmissiveRotation);
            vec3 emissiveTex = texture(materialParams_uEmissiveMap, euv).rgb;
            if (materialParams.uUseEmissiveMap > 1.5) {
                emissiveTex = srgbToLinear(emissiveTex);
            }
            emissive *= emissiveTex;
        }
