        vec3 worldNormal = getWorldNormalVector();
        vec3 postAdd = vec3(0.0);
        float postDiffuseTransmissionScale = 1.0;
#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SUBSURFACE)
        postDiffuseTransmissionScale *= (1.0 - material.diffuseTransmission);
#endif
#ifdef PBR_LIT_REFRACTIVE
        postDiffuseTransmissionScale *= (1.0 - material.transmission);
#endif
        // Spot-light projector postLighting term (design §6, E-3 material
        // pass, session 246; pinned spotLightF.glsl + deferredUtil.glsl at
        // cf58687). Accumulated into postAdd and written to postLightingColor
        // after the lit BRDF and before tone mapping.
        if (materialParams.uUseProjector > 0.5 || materialParams.uUseProjector1 > 0.5) {
#ifdef PBR_LIT_REFRACTIVE
            float projIor = max(materialParams.uIor, 1.0);
            float projIorRatio = (projIor - 1.0) / (projIor + 1.0);
            float projDielectricBaseF0 = projIorRatio * projIorRatio;
#else
            float projDielectricBaseF0 = 0.16 * material.reflectance * material.reflectance;
#endif
#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SUBSURFACE)
            vec3 projDielectricF0 = min(vec3(projDielectricBaseF0) * material.specularColorFactor, vec3(1.0)) * material.specularFactor;
#else
            vec3 projDielectricF0 = vec3(projDielectricBaseF0);
#endif
#ifdef PBR_LIT_ALPHA_SCALE_POST_ADD
            vec3 projF0 = mix(projDielectricF0, c.rgb, material.metallic);
            float projSpecAlphaScale = material.baseColor.a;
#else
            vec3 projF0 = mix(projDielectricF0, material.baseColor.rgb, material.metallic);
            float projSpecAlphaScale = 1.0;
#endif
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
                    materialParams.uProjUvRect0,
                    materialParams.uUseProjShadowMap > 0.5,
                    materialParams.uProjLightSpaceMatrix,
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
            // Second bound spot-light projector (slot 1 in uProjShadowMap and uProjMap
            // 2-slot gobo atlas via uProjUvRect1, or untextured cone when > 2.5).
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
                    materialParams.uProjUvRect1,
                    materialParams.uUseProjShadowMap > 1.5,
                    materialParams.uProjLightSpaceMatrix1,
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
        // Analytic amblit term (design §6, E-6 remainder, session 262; pinned
        // softenLightF.glsl:174 + atmosphericsFuncs.glsl:137-144, :154-159, :164
        // at cf58687): accumulates into postAdd alongside the projector term
        // using worldNormal before writing postLightingColor.
        float amblitDot = min(abs(dot(worldNormal, materialParams.uAmblitLightDir)), 1.0) * 0.5;
        float amblitFactor = 1.0 - amblitDot * amblitDot;
        vec3 amblitTerm = materialParams.uAmblitGrey * amblitFactor * materialParams.uAmblitWeight
            * (material.baseColor.rgb / 3.14159265) * postDiffuseTransmissionScale
            * (1.0 - material.metallic) * material.ambientOcclusion;
        postAdd += amblitTerm;
#if !defined(TERRAIN_SKIP_LOCAL_BOX_PROBE) && !defined(PBR_LIT_SKIP_LOCAL_BOX_PROBE)
//!include pbr_local_probe_post.glsl
#endif
