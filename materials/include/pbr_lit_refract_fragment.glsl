//!ifdef PBR_LIT_SKIP_LOCAL_BOX_PROBE
#define PBR_LIT_SKIP_LOCAL_BOX_PROBE 1
//!endif
//!include pbr_lit_helpers.glsl
//!ifndef PBR_LIT_SKIP_LOCAL_BOX_PROBE
//!include pbr_ibl_sh_helpers.glsl
//!endif
//!include pbr_water_fog_helpers.glsl
//!include pbr_projector_helper.glsl

    void material(inout MaterialInputs material) {
//!include pbr_lit_base_sample.glsl
        material.baseColor = vec4(c.rgb, c.a);
#define PBR_LIT_REFRACTIVE 1
//!include pbr_lit_channels.glsl
        float transmission = clamp(materialParams.uTransmission, 0.0, 1.0);
        float thickness = max(materialParams.uThickness, 0.0);
        if (materialParams.uUseTransmissionThicknessMap > 0.5 && materialParams.uTransmissionThicknessChannelMask > 0.5) {
            float ttMask = floor(materialParams.uTransmissionThicknessChannelMask + 0.5);
            bool useTransmissionMap = mod(ttMask, 2.0) > 0.5;
            bool useThicknessMap = ttMask >= 1.5;
            if (useTransmissionMap && useThicknessMap) {
                vec2 transUv = khrUv(uv, materialParams.uKhrTransmissionXform, materialParams.uKhrTransmissionRotation);
                if (all(equal(materialParams.uKhrTransmissionXform, materialParams.uKhrThicknessXform)) &&
                    all(equal(materialParams.uKhrTransmissionRotation, materialParams.uKhrThicknessRotation))) {
                    vec2 ttTex = texture(materialParams_uTransmissionThicknessMap, transUv).rg;
                    transmission *= ttTex.r;
                    thickness *= ttTex.g;
                } else {
                    vec2 thickUv = khrUv(uv, materialParams.uKhrThicknessXform, materialParams.uKhrThicknessRotation);
                    transmission *= texture(materialParams_uTransmissionThicknessMap, transUv).r;
                    thickness *= texture(materialParams_uTransmissionThicknessMap, thickUv).g;
                }
            } else if (useTransmissionMap) {
                vec2 transUv = khrUv(uv, materialParams.uKhrTransmissionXform, materialParams.uKhrTransmissionRotation);
                transmission *= texture(materialParams_uTransmissionThicknessMap, transUv).r;
            } else if (useThicknessMap) {
                vec2 thickUv = khrUv(uv, materialParams.uKhrThicknessXform, materialParams.uKhrThicknessRotation);
                thickness *= texture(materialParams_uTransmissionThicknessMap, thickUv).g;
            }
        }
        material.transmission = clamp(transmission, 0.0, 1.0);
        material.thickness = max(thickness, 0.0);
        material.absorption = max(materialParams.uAbsorption, vec3(0.0));
//!ifndef PBR_LIT_REFRACT_THIN
        material.dispersion = max(materialParams.uDispersion, 0.0);
//!endif
        emissive += c.rgb * materialParams.uGlow;
        if (materialParams.uEmissiveMask > 0.5) {
            emissive += c.rgb * tex.a;
        }
        material.emissive = vec4(emissive, 1.0);
//!include pbr_lit_normal_and_post.glsl
        // Aerial and water fog for refractive PBR: apply through Filament's
        // postLightingBlending : transparent (`post.rgb + lit.rgb * (1 - post.a)`)
        // so the full post-lighting output (including material.transmission and
        // Fresnel reflections from material.ior) is attenuated uniformly before
        // adding fog in-scatter, without touching material.reflectance.
        highp vec3 fragPos = getWorldPosition();
        float exposure = getExposure();
        if (fragPos.z > materialParams.uWaterHeight) {
//!include pbr_aerial_fog.glsl
            material.postLightingColor = vec4((postAdd * (1.0 - fogFactor) + fogColor * fogFactor) * exposure, fogFactor);
        } else {
//!include pbr_water_fog.glsl
            material.postLightingColor = vec4(
                (postAdd * D + srgbToLinear(materialParams.uWaterFogColor) * L) * exposure,
                clamp(1.0 - D, 0.0, 1.0)
            );
        }
    }
