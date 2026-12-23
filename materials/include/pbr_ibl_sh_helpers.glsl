    // Lagarde 2014 / Frostbite specular ambient occlusion (matches Filament computeSpecularAO).
    // Takes clamped NdotV, pre-attenuation surface AO, and linear roughness (perceptualRoughness^2).
    float pbrSpecularAo(float NoV, float ao, float linearRoughness) {
        return clamp(pow(NoV + ao, exp2(-16.0 * linearRoughness - 1.0)) - 1.0 + ao, 0.0, 1.0);
    }

    // Jimenez 2016 multi-bounce ambient occlusion approximation (matches Filament gtaoMultiBounce).
    // Preserves non-negative radiance (>= visibility >= 0.0) for both diffuse albedo and specular F0.
    vec3 pbrGtaoMultiBounce(float visibility, vec3 albedo) {
        vec3 a = 2.0404 * albedo - 0.3324;
        vec3 b = -4.7951 * albedo + 0.6417;
        vec3 c = 2.7552 * albedo + 0.6903;
        return max(vec3(visibility), ((visibility * a + b) * visibility + c) * visibility);
    }

    // 2-band spherical harmonics diffuse irradiance (pre-multiplied by IndirectLight intensity * PI
    // on the CPU so `(diffuseColor / PI) * evalShDiffuse(n)` matches Filament's suppressed diffuse IBL).
    // Clamped to >= 0.0 so postLightingColor never injects negative radiance.
    vec3 evalShDiffuse(vec3 n) {
        return max(
            materialParams.uIblDiffuseSh0
                + materialParams.uIblDiffuseSh1 * n.y
                + materialParams.uIblDiffuseSh2 * n.z
                + materialParams.uIblDiffuseSh3 * n.x,
            vec3(0.0)
        );
    }
