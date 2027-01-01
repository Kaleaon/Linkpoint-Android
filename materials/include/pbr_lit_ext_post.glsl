        vec3 worldNormal = getWorldNormalVector();
        vec3 postAdd = vec3(0.0);
        float postDiffuseTransmissionScale = 1.0 - material.diffuseTransmission;
        // Spot-light projector postLighting term on extended PBR surfaces:
        // prim_lit_ext_proj* samples the 2-slot gobo atlas on uProjMap (9/9 FL1 samplers);
        // prim_lit_ext* and prim_lit_ext_probe* evaluate untextured cones (0 added samplers).
        if (materialParams.uUseProjector > 0.5 || materialParams.uUseProjector1 > 0.5) {
            float projDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
            vec3 projDielectricF0 = min(vec3(projDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
            vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);
            float projSpecAlphaScale = material.baseColor.a;
#else
            vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);
            float projSpecAlphaScale = 1.0;
#endif
//!ifdef PBR_LIT_EXT_PROJECTOR
            vec4 projRect0 = materialParams.uProjUvRect0;
            vec4 projRect1 = materialParams.uProjUvRect1;
//!endif
//!ifndef PBR_LIT_EXT_PROJECTOR
            vec4 projRect0 = vec4(0.0, 0.0, 1.0, 1.0);
            vec4 projRect1 = vec4(0.0, 0.0, 1.0, 1.0);
//!endif
            if (materialParams.uUseProjector > 0.5) {
                postAdd += evalProjectorSlot(
                    materialParams.uUseProjector,
                    materialParams.uProjOrigin,
                    materialParams.uProjAxis,
                    materialParams.uProjRight,
                    materialParams.uProjUp,
                    materialParams.uProjTanHalfFov,
                    materialParams.uProjAspect,
                    materialParams.uProjNear,
                    materialParams.uProjRange,
                    materialParams.uProjFocus,
                    materialParams.uProjAmbiance,
                    materialParams.uProjLod,
                    materialParams.uProjColor,
                    materialParams.uProjFalloff,
                    materialParams.uProjSize,
                    materialParams.uProjCenter,
                    projRect0,
//!ifndef PBR_PROJECTOR_NO_SHADOW_MAP
                    materialParams.uUseProjShadowMap > 0.5,
                    materialParams.uProjLightSpaceMatrix,
//!endif
//!ifdef PBR_PROJECTOR_NO_SHADOW_MAP
                    false,
                    mat4(1.0),
//!endif
                    0.0,
                    worldNormal,
                    material.baseColor.rgb * postDiffuseTransmissionScale,
                    material.metallic,
                    material.roughness,
                    material.ambientOcclusion,
                    projF0,
                    projSpecAlphaScale
                );
            }
            if (materialParams.uUseProjector1 > 0.5) {
                postAdd += evalProjectorSlot(
                    materialParams.uUseProjector1,
                    materialParams.uProjOrigin1,
                    materialParams.uProjAxis1,
                    materialParams.uProjRight1,
                    materialParams.uProjUp1,
                    materialParams.uProjTanHalfFov1,
                    materialParams.uProjAspect1,
                    materialParams.uProjNear1,
                    materialParams.uProjRange1,
                    materialParams.uProjFocus1,
                    materialParams.uProjAmbiance1,
                    materialParams.uProjLod1,
                    materialParams.uProjColor1,
                    materialParams.uProjFalloff1,
                    materialParams.uProjSize1,
                    materialParams.uProjCenter1,
                    projRect1,
//!ifndef PBR_PROJECTOR_NO_SHADOW_MAP
                    materialParams.uUseProjShadowMap > 1.5,
                    materialParams.uProjLightSpaceMatrix1,
//!endif
//!ifdef PBR_PROJECTOR_NO_SHADOW_MAP
                    false,
                    mat4(1.0),
//!endif
                    0.5,
                    worldNormal,
                    material.baseColor.rgb * postDiffuseTransmissionScale,
                    material.metallic,
                    material.roughness,
                    material.ambientOcclusion,
                    projF0,
                    projSpecAlphaScale
                );
            }
        }
        // Analytic amblit term
        float amblitDot = min(abs(dot(worldNormal, materialParams.uAmblitLightDir)), 1.0) * 0.5;
        float amblitFactor = 1.0 - amblitDot * amblitDot;
        vec3 amblitTerm = materialParams.uAmblitGrey * amblitFactor * materialParams.uAmblitWeight
            * (material.baseColor.rgb / 3.14159265) * postDiffuseTransmissionScale
            * (1.0 - material.metallic) * material.ambientOcclusion;
        postAdd += amblitTerm;
//!ifdef PBR_LIT_EXT_LOCAL_PROBE
//!include pbr_local_probe_post.glsl
//!endif
