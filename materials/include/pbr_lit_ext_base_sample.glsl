        vec2 rawUv = getUV0();
        vec2 uv = teUv(rawUv, materialParams.uUvXform.xy, materialParams.uUvXform.zw, materialParams.uRotation);
        float normalAlpha = 1.0;
        if (materialParams.uUseNormalMap > 0.5) {
            vec2 nuv = materialParams.uLegacyNormalUv > 0.5
                ? teUv(rawUv, materialParams.uKhrNormalXform.zw, materialParams.uKhrNormalXform.xy, materialParams.uKhrNormalRotation)
                : khrUv(uv, materialParams.uKhrNormalXform, materialParams.uKhrNormalRotation);
            vec4 normalSample = texture(materialParams_uNormalMap, nuv);
            vec3 n;
            if (materialParams.uUseNormalMap > 1.5) {
                vec2 xy = normalSample.rg * 2.0 - 1.0;
                float z = sqrt(max(1.0 - dot(xy, xy), 0.0));
                n = vec3(xy, z);
            } else {
                normalAlpha = normalSample.a;
                n = normalSample.rgb * 2.0 - 1.0;
            }
            n.xy *= materialParams.uNormalScale;
            material.normal = normalize(n);
        }
        // KHR_materials_clearcoat normal map: must be assigned BEFORE prepareMaterial(material)
        // so Filament transforms material.clearCoatNormal into world space for clearcoat shading.
        if (materialParams.uUseClearcoatNormalMap > 0.5 && materialParams.uLegacySpecularMode <= 0.5) {
            vec2 ccNuv = khrUv(uv, materialParams.uKhrClearcoatNormalXform, materialParams.uKhrClearcoatNormalRotation);
            vec4 ccNormalSample = texture(materialParams_uClearcoatNormalMap, ccNuv);
            vec3 ccn;
            if (materialParams.uUseClearcoatNormalMap > 1.5) {
                vec2 ccXy = ccNormalSample.rg * 2.0 - 1.0;
                float ccZ = sqrt(max(1.0 - dot(ccXy, ccXy), 0.0));
                ccn = vec3(ccXy, ccZ);
            } else {
                ccn = ccNormalSample.rgb * 2.0 - 1.0;
            }
            ccn.xy *= materialParams.uClearcoatNormalScale;
            material.clearCoatNormal = normalize(ccn);
        }
        prepareMaterial(material);
        vec4 tex = vec4(1.0);
        if (materialParams.uUseTexture > 0.5) {
            vec2 baseUv = khrUv(uv, materialParams.uKhrXform, materialParams.uKhrRotation);
            tex = texture(materialParams_uTexture, baseUv);
            if (materialParams.uUseTexture > 1.5) {
                tex.rgb = srgbToLinear(tex.rgb);
            }
        }
        vec4 base = tex;
        vec4 c = base * materialParams.uColor;
//!ifdef PBR_LIT_INSTANCED_TINT
        if (materialParams.uUseInstanceColors > 0.5) {
            c *= materialParams.uInstanceColors[getInstanceIndex()];
        }
//!endif
