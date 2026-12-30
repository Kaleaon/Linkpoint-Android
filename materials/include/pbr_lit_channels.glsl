        // Metallic-roughness and ambient occlusion (glTF 2.0 §3.9.2; design §6, step 5):
        // G is roughness, B is metallic, each MULTIPLIED by its resolved factor.
        // uUseOcclusionMap selects occlusion mode:
        //   0 = none (material.ambientOcclusion = 1.0, preventing blackened non-ORM assets)
        //   1 = packed ORM fast path (reuses mr.r from uMetallicRoughnessMap with zero extra fetches)
        //   2 = separate/standalone uOcclusionMap with uKhrOcclusionXform/uKhrOcclusionRotation.
        // When uLegacySpecularMode > 0.5 (legacy RenderMaterials without a glTF
        // PBR override), reuse uMetallicRoughnessMap + uKhrMrXform/Rotation for
        // SpecMap (sampled with Second Life teUv math) and derive per-texel
        // dielectric roughness and reflectance from normalAlpha, SpecMap RGBA,
        // uSpecColor, uSpecExp, and uEnvIntensity.
        if (materialParams.uLegacySpecularMode > 0.5) {
            vec4 specSample = vec4(1.0);
            if (materialParams.uUseMetallicRoughnessMap > 0.5) {
                vec2 specUv = teUv(rawUv, materialParams.uKhrMrXform.zw, materialParams.uKhrMrXform.xy, materialParams.uKhrMrRotation);
                specSample = texture(materialParams_uMetallicRoughnessMap, specUv);
            }
            vec3 specTint = specSample.rgb * materialParams.uSpecColor;
            float specPeak = clamp(max(specTint.r, max(specTint.g, specTint.b)), 0.0, 1.0);
            float gloss = clamp(materialParams.uSpecExp * normalAlpha, 0.0, 1.0);
            float env = clamp(materialParams.uEnvIntensity * specSample.a, 0.0, 1.0);
            material.roughness = clamp((1.0 - gloss) * (1.0 - 0.5 * env), 0.08, 1.0);
            material.metallic = 0.0;
#ifdef PBR_LIT_REFRACTIVE
            material.ior = 1.5;
#else
            material.reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);
#endif
            material.ambientOcclusion = 1.0;
#ifndef PBR_LIT_SUBSURFACE
            vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);
            material.specularFactor = 1.0;
            material.specularColorFactor = srgbToLinear(clamp(specChroma, 0.0, 1.0));
            material.clearCoat = 0.0;
            material.clearCoatRoughness = 0.0;
            material.sheenColor = vec3(0.0);
            material.sheenRoughness = 0.0;
            material.anisotropy = 0.0;
            material.anisotropyDirection = vec3(1.0, 0.0, 0.0);
            material.diffuseTransmission = 0.0;
            material.diffuseTransmissionColor = vec3(0.0);
#endif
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
            if (materialParams.uUseOcclusionMap > 1.5) {
                vec2 occUv = khrUv(uv, materialParams.uKhrOcclusionXform, materialParams.uKhrOcclusionRotation);
                float occSample = texture(materialParams_uOcclusionMap, occUv).r;
                material.ambientOcclusion = mix(1.0, occSample, materialParams.uOcclusionStrength);
            } else if (materialParams.uUseOcclusionMap > 0.5 && materialParams.uUseMetallicRoughnessMap > 0.5) {
                material.ambientOcclusion = mix(1.0, packedOcc, materialParams.uOcclusionStrength);
            } else {
                material.ambientOcclusion = 1.0;
            }
            // KHR_materials_ior -> Filament dielectric reflectance (`0.16 * reflectance^2 = ((ior - 1)/(ior + 1))^2`,
            // so reflectance = 2.5 * (ior - 1) / (ior + 1); ior = 1.5 maps to Filament's default 0.5 without
            // conflicting with material.reflectance in legacy specular, local box probe, or underwater fog).
            // Under PBR_LIT_REFRACTIVE, Filament MaterialInputs treats material.ior and material.reflectance
            // as mutually exclusive, so prim_lit_refract.mat assigns material.ior directly.
            float clampedIor = max(materialParams.uIor, 1.0);
#ifdef PBR_LIT_REFRACTIVE
            material.ior = clampedIor;
#else
            float iorRatio = (clampedIor - 1.0) / (clampedIor + 1.0);
            material.reflectance = 2.5 * iorRatio;
#endif
#ifndef PBR_LIT_SUBSURFACE
            // KHR_materials_specular: channel-masked uSpecularMap (bit 0 = linear alpha ->
            // specularFactor, bit 1 = sRGB RGB -> specularColorFactor, 3.0 = packed RGBA).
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
            float iridFactor = clamp(materialParams.uIridescenceFactor, 0.0, 1.0);
            float iridThickness = max(materialParams.uIridescenceThickness, 0.0);
            if (iridFactor > 0.001 && iridThickness > 0.0) {
                vec3 iridN = getWorldNormalVector();
                vec3 iridV = normalize(getWorldCameraPosition() - getWorldPosition());
                float iridCosTheta = clamp(abs(dot(iridN, iridV)), 0.0, 1.0);
                vec3 iridFresnel = evalThinFilmIridescenceFresnel(
                    materialParams.uIridescenceIor,
                    iridThickness,
                    clampedIor,
                    iridCosTheta
                );
                float iridIorRatio = (clampedIor - 1.0) / (clampedIor + 1.0);
                float iridBaseF0 = max(iridIorRatio * iridIorRatio, 0.04);
                vec3 iridF0Scale = clamp(iridFresnel / iridBaseF0, vec3(0.0), vec3(1.0 / iridBaseF0));
                specColorFactor = mix(specColorFactor, iridF0Scale, iridFactor);
            }
            material.specularFactor = specFactor;
            material.specularColorFactor = specColorFactor;
            material.clearCoat = clamp(materialParams.uClearCoat, 0.0, 1.0);
            material.clearCoatRoughness = clamp(materialParams.uClearCoatRoughness, 0.0, 1.0);
            material.sheenColor = clamp(materialParams.uSheenColor, vec3(0.0), vec3(1.0));
            material.sheenRoughness = clamp(materialParams.uSheenRoughness, 0.0, 1.0);
            material.anisotropy = clamp(materialParams.uAnisotropy, -1.0, 1.0);
            material.anisotropyDirection = materialParams.uAnisotropyDirection;
            material.diffuseTransmission = clamp(materialParams.uDiffuseTransmissionFactor, 0.0, 1.0);
            material.diffuseTransmissionColor = clamp(materialParams.uDiffuseTransmissionColor, vec3(0.0), vec3(1.0));
#endif
        }
#ifdef PBR_LIT_SUBSURFACE
        material.thickness = clamp(materialParams.uSubsurfaceThickness, 0.0, 1.0);
        material.subsurfacePower = max(materialParams.uSubsurfacePower, 0.001);
        material.subsurfaceColor = max(materialParams.uSubsurfaceColor, vec3(0.0));
#endif
        // Emissive (design §6, step 5): the resolved emissive factor times the
        // sRGB emissive texture sample (hardware-decoded via SRGB8_A8 when
        // uUseEmissiveMap == 1.0, or shader-decoded from compacted RGB565 when
        // uUseEmissiveMap > 1.5); without the map the factor stands alone.
        // Normal and metallic-roughness textures stay linear.
        vec3 emissive = materialParams.uEmissive;
        if (materialParams.uUseEmissiveMap > 0.5) {
            vec2 euv = khrUv(uv, materialParams.uKhrEmissiveXform, materialParams.uKhrEmissiveRotation);
            vec3 emissiveTex = texture(materialParams_uEmissiveMap, euv).rgb;
            if (materialParams.uUseEmissiveMap > 1.5) {
                emissiveTex = srgbToLinear(emissiveTex);
            }
            emissive *= emissiveTex;
        }
