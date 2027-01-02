    // Shared spot-light projector slot evaluator (design §6, E-3 material pass;
    // pinned spotLightF.glsl + deferredUtil.glsl at cf58687). Handles both slot 0
    // (atlasOffsetX = 0.0) and slot 1 (atlasOffsetX = 0.5) with optional 2-slot gobo
    // atlas UV sub-rect clamping (projUvRect = (uMin, vMin, uMax, vMax)), optional
    // untextured cone when useProjector >= 2.5 or PBR_PROJECTOR_NO_GOBO_MAP is defined,
    // reversed-Z 4-tap manual bilinear PCF, Cook-Torrance GGX specular, Lambertian
    // diffuse, and unshadowed ambiance.
    vec3 evalProjectorSlot(
        float useProjector,
        highp vec3 projOrigin,
        vec3 projAxis,
        vec3 projRight,
        vec3 projUp,
        float projTanHalfFov,
        float projAspect,
        float projNear,
        float projRange,
        float projFocus,
        float projAmbiance,
        float projMaxLod,
        vec3 projColor,
        float projFalloff,
        float projSize,
        highp vec3 projCenter,
        vec4 projUvRect,
        bool useShadowMap,
        highp mat4 projLightSpaceMatrix,
        highp float atlasOffsetX,
        vec3 worldNormal,
        vec3 baseColorRgb,
        float metallic,
        float roughness,
        float ambientOcclusion,
        vec3 projF0,
        float specAlphaScale
    ) {
        highp vec3 projPos = getWorldPosition();
        highp vec3 projToCenter = projPos - projCenter;
        highp float projCenterDist = length(projToCenter);
        highp vec3 projRel = projPos - projOrigin;
        highp float projZ = dot(projRel, projAxis);
        if (projCenterDist >= projSize || projZ < projNear) {
            return vec3(0.0);
        }
        highp float projX = dot(projRel, projRight);
        highp float projY = dot(projRel, projUp);
        vec2 projTc = vec2(0.5) + 0.5 * vec2(
            projX / (projZ * projTanHalfFov * projAspect),
            projY / (projZ * projTanHalfFov));
        if (!all(greaterThan(projTc, vec2(0.0))) || !all(lessThan(projTc, vec2(1.0)))) {
            return vec3(0.0);
        }
        highp float projLdist = dot(projPos - projCenter, projAxis);
        float projDiff = clamp((projLdist - projFocus) / projRange, 0.0, 1.0);
        float projLod = projDiff * projMaxLod;
        vec2 projSampleTc = (projUvRect.z > projUvRect.x && projUvRect.w > projUvRect.y)
            ? clamp(mix(projUvRect.xy, projUvRect.zw, projTc), projUvRect.xy, projUvRect.zw)
            : projTc;
        vec4 projPlcol = vec4(1.0);
//!ifndef PBR_PROJECTOR_NO_GOBO_MAP
        if (useProjector < 2.5) {
            projPlcol = textureLod(materialParams_uProjMap, projSampleTc, projLod);
            if (useProjector > 1.5) {
                projPlcol.rgb = srgbToLinear(projPlcol.rgb);
            }
        }
//!endif
        float projDet = projMaxLod > 0.0 ? min(projLod / (projMaxLod * 0.5), 1.0) : 1.0;
        float projEdge = 0.25 * projDet;
        float projDmin = min(0.5 - abs(projTc.x - 0.5), 0.5 - abs(projTc.y - 0.5));
        float projEdgeFade = projEdge > 0.0 ? clamp(projDmin / projEdge, 0.0, 1.0) : 1.0;
        vec3 projDlit = projColor * projPlcol.rgb * projPlcol.a * projEdgeFade;
        float projDistN = projCenterDist / projSize;
        float projAtten = 1.0 - clamp((projDistN + projFalloff) / (1.0 + projFalloff), 0.0, 1.0);
        float projDistAtten = projAtten * projAtten * 2.0;
        vec3 projL = normalize(projOrigin - projPos);
        float projNl = max(dot(worldNormal, projL), 0.0);
        // Dynamic 2-slot reversed-Z depth shadow atlas with manual bilinear PCF
        // clamped strictly inside the slot's [atlasOffsetX, atlasOffsetX + 0.5] tile;
        // falls back to uProjShadow (1.0) when shadows are disabled or Battery Saver is active.
        float projShadow = materialParams.uProjShadow;
//!ifndef PBR_PROJECTOR_NO_SHADOW_MAP
        if (useShadowMap) {
            highp vec4 projClip = projLightSpaceMatrix * vec4(projPos, 1.0);
            if (projClip.w > 0.0) {
                highp vec3 projNdc = projClip.xyz / projClip.w;
                highp vec2 projTileUv = uvToRenderTargetUV(projNdc.xy * 0.5 + vec2(0.5));
                if (all(greaterThanEqual(projTileUv, vec2(0.0))) && all(lessThanEqual(projTileUv, vec2(1.0)))) {
                    highp float projBias = max(0.005 * (1.0 - projNl), 0.001) * projNdc.z;
                    highp float projRefDepth = projNdc.z + projBias;
                    highp vec2 projTexel = materialParams.uProjShadowTexelSize.xy;
                    highp vec2 projAtlasDims = materialParams.uProjShadowTexelSize.zw;
                    highp vec2 projAtlasUv = vec2(atlasOffsetX + projTileUv.x * 0.5, projTileUv.y);
                    highp vec2 projTexelPos = projAtlasUv * projAtlasDims - vec2(0.5);
                    highp vec2 projFrac = fract(projTexelPos);
                    highp vec2 projBaseUv = (floor(projTexelPos) + vec2(0.5)) * projTexel;
                    highp vec2 projTileMin = vec2(atlasOffsetX + 0.5 * projTexel.x, 0.5 * projTexel.y);
                    highp vec2 projTileMax = vec2(atlasOffsetX + 0.5 - 0.5 * projTexel.x, 1.0 - 0.5 * projTexel.y);
                    highp float projD00 = texture(materialParams_uProjShadowMap, clamp(projBaseUv, projTileMin, projTileMax)).r;
                    highp float projD10 = texture(materialParams_uProjShadowMap, clamp(projBaseUv + vec2(projTexel.x, 0.0), projTileMin, projTileMax)).r;
                    highp float projD01 = texture(materialParams_uProjShadowMap, clamp(projBaseUv + vec2(0.0, projTexel.y), projTileMin, projTileMax)).r;
                    highp float projD11 = texture(materialParams_uProjShadowMap, clamp(projBaseUv + projTexel, projTileMin, projTileMax)).r;
                    float projS00 = step(projD00, projRefDepth);
                    float projS10 = step(projD10, projRefDepth);
                    float projS01 = step(projD01, projRefDepth);
                    float projS11 = step(projD11, projRefDepth);
                    projShadow = mix(mix(projS00, projS10, projFrac.x), mix(projS01, projS11, projFrac.x), projFrac.y);
                }
            }
        }
//!endif
        highp vec3 projToCam = getWorldCameraPosition() - projPos;
        vec3 projV = projToCam / max(length(projToCam), 0.001);
        vec3 projHalfSum = projV + projL;
        float projHalfLen = length(projHalfSum);
        vec3 projH = projHalfLen > 1e-4 ? (projHalfSum / projHalfLen) : worldNormal;
        float projNdotV = max(dot(worldNormal, projV), 0.001);
        float projNdotH = max(dot(worldNormal, projH), 0.0);
        float projHdotV = clamp(dot(projH, projV), 0.0, 1.0);
        float projRoughness = clamp(roughness, 0.04, 1.0);
        vec3 projF = projF0 + (vec3(1.0) - projF0) * pow(1.0 - projHdotV, 5.0);
        float projA = projRoughness * projRoughness;
        float projA2 = max(projA * projA, 0.0001);
        float projDenomD = projNdotH * projNdotH * (projA2 - 1.0) + 1.0;
        float projD = projA2 / max(3.14159265 * projDenomD * projDenomD, 0.0001);
        float projK = (projRoughness + 1.0) * (projRoughness + 1.0) * 0.125;
        float projGv = projNdotV / (projNdotV * (1.0 - projK) + projK);
        float projGl = projNl / (projNl * (1.0 - projK) + projK);
        float projG = projGv * projGl;
        vec3 projSpecBrdf = (projD * projG * projF) / max(4.0 * projNdotV * projNl, 0.001);
        vec3 projKd = (vec3(1.0) - projF) * (1.0 - metallic);
        vec3 projRadiance = projDlit * 3.25 * projDistAtten * projShadow * projNl;
        vec3 projDiffuse = projRadiance * projKd * (baseColorRgb / 3.14159265);
        vec3 projSpec = projRadiance * projSpecBrdf * specAlphaScale;
        vec4 projAmbTex = vec4(1.0);
//!ifndef PBR_PROJECTOR_NO_GOBO_MAP
        if (useProjector < 2.5) {
            projAmbTex = textureLod(materialParams_uProjMap, projSampleTc, projMaxLod);
            if (useProjector > 1.5) {
                projAmbTex.rgb = srgbToLinear(projAmbTex.rgb);
            }
        }
//!endif
        vec2 projAmbOff = projTc - vec2(0.5);
        float projRadial = clamp((0.25 - dot(projAmbOff, projAmbOff)) / 0.25, 0.0, 1.0);
        vec3 projAmbRgb = projAmbTex.rgb * projAmbTex.a * projRadial;
        float projAmbDa = projAmbiance * (1.0 + (projNl * projNl * 0.5 + 0.5));
        projAmbDa *= projDistAtten;
        projAmbDa = min(projAmbDa, 1.0 - projNl);
        vec3 projAmb = projAmbDa * projColor * projAmbRgb * 3.25
            * (baseColorRgb / 3.14159265)
            * (1.0 - metallic) * ambientOcclusion;
        return projDiffuse + projSpec + projAmb;
    }
