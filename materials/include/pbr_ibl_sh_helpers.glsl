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

    // Intersects a world-space reflection ray against an oriented local probe box and returns
    // the box-projected cubemap lookup direction from the probe center.
    vec3 pbrBoxProjectDir(
        highp vec3 fragPos,
        vec3 rayDir,
        highp vec3 localPos,
        vec3 halfExt,
        highp vec3 center,
        vec3 axisX,
        vec3 axisY,
        vec3 axisZ
    ) {
        vec3 localR = vec3(
            dot(rayDir, axisX),
            dot(rayDir, axisY),
            dot(rayDir, axisZ)
        );
        vec3 safeR = vec3(
            abs(localR.x) > 1e-4 ? localR.x : (localR.x >= 0.0 ? 1e-4 : -1e-4),
            abs(localR.y) > 1e-4 ? localR.y : (localR.y >= 0.0 ? 1e-4 : -1e-4),
            abs(localR.z) > 1e-4 ? localR.z : (localR.z >= 0.0 ? 1e-4 : -1e-4)
        );
        vec3 tMax = (halfExt - localPos) / safeR;
        vec3 tMin = (-halfExt - localPos) / safeR;
        vec3 tLargest = max(tMax, tMin);
        float tHit = max(min(min(tLargest.x, tLargest.y), tLargest.z), 0.0);
        return normalize(fragPos + rayDir * tHit - center);
    }

    // Dielectric IOR 1.5 (F0 = 0.04) Schlick Fresnel scaled by clearCoat strength for
    // energy-conserving base-layer attenuation (1.0 - Fc) inside secondary local probes.
    float pbrClearCoatFresnel(float NoV, float clearCoat) {
        float invNoV = clamp(1.0 - NoV, 0.0, 1.0);
        float invNoV2 = invNoV * invNoV;
        float f = 0.04 + 0.96 * invNoV2 * invNoV2 * invNoV;
        return clamp(f * clearCoat, 0.0, 1.0);
    }

    // Sampler-free analytic Charlie sheen directional albedo approximation E_sheen(NoV, roughness)
    // in [0, 1] matching Estevez & Kulla (2017) for KHR_materials_sheen IBL inside secondary probes.
    float pbrSheenDfg(float NoV, float roughness) {
        float r = clamp(roughness, 0.04, 1.0);
        float invNoV = clamp(1.0 - NoV, 0.0, 1.0);
        float rim = pow(invNoV, mix(4.0, 1.5, r));
        float base = mix(0.04, 0.45, r * r);
        float peak = mix(0.92, 0.65, r);
        return clamp(mix(base, peak, rim), 0.0, 1.0);
    }
