        // Metallic-roughness map (design §6, step 5; pinned pbropaqueF.glsl:93-101):
        // G is roughness, B is metallic, each MULTIPLIED by its resolved factor;
        // R is occlusion, carried through unmultiplied into Filament's
        // material.ambientOcclusion. Without the map occlusion stays 1.0.
        if (materialParams.uUseMetallicRoughnessMap > 0.5) {
            vec2 mruv = khrUv(uv, materialParams.uKhrMrXform, materialParams.uKhrMrRotation);
            vec4 mr = texture(materialParams_uMetallicRoughnessMap, mruv);
            material.roughness = mr.g * materialParams.uRoughness;
            material.metallic = mr.b * materialParams.uMetallic;
            material.ambientOcclusion = mr.r;
        } else {
            material.roughness = materialParams.uRoughness;
            material.metallic = materialParams.uMetallic;
            material.ambientOcclusion = 1.0;
        }
        // Emissive (design §6, step 5; pinned pbropaqueF.glsl:103-104): the
        // resolved emissive factor times the sampled emissive texture, decoded
        // sRGB→linear in-shader like the base colour.
        vec3 emissive = materialParams.uEmissive;
        if (materialParams.uUseEmissiveMap > 0.5) {
            vec2 euv = khrUv(uv, materialParams.uKhrEmissiveXform, materialParams.uKhrEmissiveRotation);
            emissive *= srgbToLinear(texture(materialParams_uEmissiveMap, euv).rgb);
        }
