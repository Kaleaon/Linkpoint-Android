        // Normal map (design §6, step 5; pinned pbropaqueF.glsl:85 — decode
        // * 2.0 - 1.0, tangent space). Without the map material.normal stays at
        // the geometric normal.
        if (materialParams.uUseNormalMap > 0.5) {
            vec2 nuv = khrUv(uv, materialParams.uKhrNormalXform, materialParams.uKhrNormalRotation);
            material.normal = normalize(texture(materialParams_uNormalMap, nuv).rgb * 2.0 - 1.0);
        }
        // Spot-light projector postLighting term (design §6, E-3 material
        // pass, session 246; pinned spotLightF.glsl + deferredUtil.glsl at
        // cf58687). Added as Filament's postLightingColor after the lit BRDF
        // and before tone mapping.
        if (materialParams.uUseProjector > 0.5) {
            vec3 projPos = getWorldPosition();
            vec3 projToCenter = projPos - materialParams.uProjCenter;
            float projCenterDist = length(projToCenter);
            vec3 projRel = projPos - materialParams.uProjOrigin;
            float projZ = dot(projRel, materialParams.uProjAxis);
            if (projCenterDist < materialParams.uProjSize && projZ >= materialParams.uProjNear) {
                float projX = dot(projRel, materialParams.uProjRight);
                float projY = dot(projRel, materialParams.uProjUp);
                vec2 projTc = vec2(0.5) + 0.5 * vec2(
                    projX / (projZ * materialParams.uProjTanHalfFov * materialParams.uProjAspect),
                    projY / (projZ * materialParams.uProjTanHalfFov));
                if (all(greaterThan(projTc, vec2(0.0))) && all(lessThan(projTc, vec2(1.0)))) {
                    float projLdist = dot(projPos - materialParams.uProjCenter, materialParams.uProjAxis);
                    float projDiff = clamp((projLdist - materialParams.uProjFocus) / materialParams.uProjRange, 0.0, 1.0);
                    float projLod = projDiff * materialParams.uProjLod;
                    vec4 projPlcol = textureLod(materialParams_uProjMap, projTc, projLod);
                    projPlcol.rgb = srgbToLinear(projPlcol.rgb);
                    float projDet = materialParams.uProjLod > 0.0 ? min(projLod / (materialParams.uProjLod * 0.5), 1.0) : 1.0;
                    float projEdge = 0.25 * projDet;
                    float projDmin = min(0.5 - abs(projTc.x - 0.5), 0.5 - abs(projTc.y - 0.5));
                    float projEdgeFade = projEdge > 0.0 ? clamp(projDmin / projEdge, 0.0, 1.0) : 1.0;
                    vec3 projDlit = materialParams.uProjColor * projPlcol.rgb * projPlcol.a * projEdgeFade;
                    float projDistN = projCenterDist / materialParams.uProjSize;
                    float projAtten = 1.0 - clamp((projDistN + materialParams.uProjFalloff) / (1.0 + materialParams.uProjFalloff), 0.0, 1.0);
                    float projDistAtten = projAtten * projAtten * 2.0;
                    vec3 projL = normalize(materialParams.uProjOrigin - projPos);
                    float projNl = max(dot(material.normal, projL), 0.0);
                    // Dedicated 512x512 reversed-Z depth shadow map with 2x2 PCF
                    // comparison; falls back to uProjShadow (1.0) when shadows
                    // are disabled or Battery Saver is active.
                    float projShadow = materialParams.uProjShadow;
                    if (materialParams.uUseProjShadowMap > 0.5) {
                        vec4 projClip = materialParams.uProjLightSpaceMatrix * vec4(projPos, 1.0);
                        if (projClip.w > 0.0) {
                            vec3 projNdc = projClip.xyz / projClip.w;
                            vec2 projShadowUv = uvToRenderTargetUV(projNdc.xy * 0.5 + vec2(0.5));
                            if (all(greaterThanEqual(projShadowUv, vec2(0.0))) && all(lessThanEqual(projShadowUv, vec2(1.0)))) {
                                float projBias = max(0.005 * (1.0 - projNl), 0.001) * projNdc.z;
                                float projRefDepth = projNdc.z + projBias;
                                vec2 projTexel = vec2(1.0 / 512.0);
                                float projPcf = 0.0;
                                projPcf += step(texture(materialParams_uProjShadowMap, projShadowUv + vec2(-0.5, -0.5) * projTexel).r, projRefDepth);
                                projPcf += step(texture(materialParams_uProjShadowMap, projShadowUv + vec2( 0.5, -0.5) * projTexel).r, projRefDepth);
                                projPcf += step(texture(materialParams_uProjShadowMap, projShadowUv + vec2(-0.5,  0.5) * projTexel).r, projRefDepth);
                                projPcf += step(texture(materialParams_uProjShadowMap, projShadowUv + vec2( 0.5,  0.5) * projTexel).r, projRefDepth);
                                projShadow = projPcf * 0.25;
                            }
                        }
                    }
                    vec3 projDiffuse = projDlit * 3.25 * projDistAtten * projShadow
                        * (material.baseColor.rgb / 3.14159265) * projNl;
                    vec4 projAmbTex = textureLod(materialParams_uProjMap, projTc, materialParams.uProjLod);
                    projAmbTex.rgb = srgbToLinear(projAmbTex.rgb);
                    vec2 projAmbOff = projTc - vec2(0.5);
                    float projRadial = clamp((0.25 - dot(projAmbOff, projAmbOff)) / 0.25, 0.0, 1.0);
                    vec3 projAmbRgb = projAmbTex.rgb * projAmbTex.a * projRadial;
                    float projAmbDa = materialParams.uProjAmbiance * (1.0 + (projNl * projNl * 0.5 + 0.5));
                    projAmbDa *= projDistAtten;
                    projAmbDa = min(projAmbDa, 1.0 - projNl);
                    vec3 projAmb = projAmbDa * materialParams.uProjColor * projAmbRgb * 3.25
                        * (material.baseColor.rgb / 3.14159265);
                    material.postLightingColor = vec4(projDiffuse + projAmb, 1.0);
                }
            }
        }
        // Analytic amblit term (design §6, E-6 remainder, session 262; pinned
        // softenLightF.glsl:174 + atmosphericsFuncs.glsl:137-144, :154-159, :164
        // at cf58687): accumulates into postLightingColor (+=) after the
        // projector assignment above so it never overwrites the projector term.
        float amblitDot = min(abs(dot(material.normal, materialParams.uAmblitLightDir)), 1.0) * 0.5;
        float amblitFactor = 1.0 - amblitDot * amblitDot;
        vec3 amblitTerm = materialParams.uAmblitGrey * amblitFactor * materialParams.uAmblitWeight
            * (material.baseColor.rgb / 3.14159265);
        material.postLightingColor += vec4(amblitTerm, 0.0);
