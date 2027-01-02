package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.gles.GlesShaderCatalog.GlslDialect
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_POINT_LIGHTS_ES2
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_POINT_LIGHTS_ES3
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.acesFilmSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.applyWaterFogSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.blinnPhongPointLightsSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.frameUniformsBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.indentBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.linearToSrgbSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.pointLightAttenuationSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.sampleShadowPcfSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.shadowUniformDeclsSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.srgbToLinearSnippet

internal object GlesTerrainAndWaterShaders {
    fun evalPbrLightF0Snippet(indent: String): String = indentBlock(
        """
            vec3 evalPbrLightF0(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float metallic, float roughness, vec3 F0) {
                float NdotL = max(dot(N, L), 0.0);
                if (NdotL <= 0.0) return vec3(0.0);
                vec3 H = normalize(V + L);
                float NdotV = max(dot(N, V), 0.001);
                float NdotH = max(dot(N, H), 0.0);
                float HdotV = max(dot(H, V), 0.0);
                vec3 F = F0 + (vec3(1.0) - F0) * pow(1.0 - HdotV, 5.0);
                float a = roughness * roughness;
                float a2 = max(a * a, 0.0001);
                float denomD = NdotH * NdotH * (a2 - 1.0) + 1.0;
                float D = a2 / max(3.14159265 * denomD * denomD, 0.0001);
                float k = (roughness + 1.0) * (roughness + 1.0) * 0.125;
                float gV = NdotV / (NdotV * (1.0 - k) + k);
                float gL = NdotL / (NdotL * (1.0 - k) + k);
                float G = gV * gL;
                vec3 spec = (D * G * F) / max(4.0 * NdotV * NdotL, 0.001);
                vec3 kD = (vec3(1.0) - F) * (1.0 - metallic);
                return (kD * albedo / 3.14159265 + spec) * radiance * NdotL;
            }
            """,
        indent,
    )

    fun terrainShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val viewProjDecl = if (isEs3) frameUniformsBlock("                ") else "uniform mat4 uViewProj;"
        val vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                $viewProjDecl
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;
                void main() {
                    vWorldPos = aPosition;
                    vNormal = normalize(aNormal);
                    vUv = aUv;
                    gl_Position = uViewProj * vec4(aPosition, 1.0);
                }
            """.trimIndent()
        val fragmentSource =
            if (isEs3) {
                terrainEs3FragmentShader(d)
            } else {
                terrainEs2FragmentShader(d)
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource = vertexSource,
            fragmentSource = fragmentSource,
        )
    }

    private fun terrainEs3FragmentShader(d: GlslDialect): String =
        """
            ${d.header}
            ${d.fragPrecisionPreamble("            ")}
            precision mediump sampler2DArray;
            precision mediump samplerCube;
            ${d.vIn} ${d.highp} vec3 vWorldPos;
            ${d.vIn} vec3 vNormal;
            ${d.vIn} vec2 vUv;
            uniform sampler2D uComposition;
            uniform sampler2DArray uDetailArray;
            uniform sampler2DArray uNormalArray;
            uniform sampler2DArray uMrArray;
            uniform sampler2DArray uEmissiveArray;
            uniform vec4 uDetailUse;
            uniform vec4 uNormalUse;
            uniform vec4 uMrUse;
            uniform vec4 uOcclusionUse;
            uniform vec4 uEmissiveUse;
            uniform vec3 uFallback0;
            uniform vec3 uFallback1;
            uniform vec3 uFallback2;
            uniform vec3 uFallback3;
            uniform vec3 uBaseColorFactor0;
            uniform vec3 uBaseColorFactor1;
            uniform vec3 uBaseColorFactor2;
            uniform vec3 uBaseColorFactor3;
            uniform vec3 uEmissiveFactor0;
            uniform vec3 uEmissiveFactor1;
            uniform vec3 uEmissiveFactor2;
            uniform vec3 uEmissiveFactor3;
            uniform vec4 uRoughnessFactors;
            uniform vec4 uMetallicFactors;
            uniform vec4 uNormalScales;
            uniform vec4 uOcclusionStrengths;
            uniform vec4 uBaseXform0;
            uniform vec4 uBaseXform1;
            uniform vec4 uBaseXform2;
            uniform vec4 uBaseXform3;
            uniform vec4 uBaseOffset01;
            uniform vec4 uBaseOffset23;
            uniform vec4 uNormalXform0;
            uniform vec4 uNormalXform1;
            uniform vec4 uNormalXform2;
            uniform vec4 uNormalXform3;
            uniform vec4 uNormalOffset01;
            uniform vec4 uNormalOffset23;
            uniform vec4 uMrXform0;
            uniform vec4 uMrXform1;
            uniform vec4 uMrXform2;
            uniform vec4 uMrXform3;
            uniform vec4 uMrOffset01;
            uniform vec4 uMrOffset23;
            uniform vec4 uOcclusionXform0;
            uniform vec4 uOcclusionXform1;
            uniform vec4 uOcclusionXform2;
            uniform vec4 uOcclusionXform3;
            uniform vec4 uOcclusionOffset01;
            uniform vec4 uOcclusionOffset23;
            uniform vec4 uEmissiveXform0;
            uniform vec4 uEmissiveXform1;
            uniform vec4 uEmissiveXform2;
            uniform vec4 uEmissiveXform3;
            uniform vec4 uEmissiveOffset01;
            uniform vec4 uEmissiveOffset23;
            uniform float uTileScale;
            uniform float uUseTriplanar;
            uniform vec2 uTriplanarFadeParams;
            ${frameUniformsBlock("            ")}
            ${shadowUniformDeclsSnippet("            ")}
            uniform float uLinearOutput;
            ${spotProjectorDeclsSnippet("            ")}
            ${GlesSkyIblShaderSnippets.iblUniformsDeclsSnippet("            ")}
            layout(location = 0) out vec4 fragColor;
            layout(location = 1) out vec2 fragMaterial;
            ${acesFilmSnippet("            ")}
            ${srgbToLinearSnippet("            ")}
            ${linearToSrgbSnippet("            ")}
            ${sampleShadowPcfSnippet("            ")}
            ${evalPbrLightF0Snippet("            ")}
            ${GlesSkyIblShaderSnippets.evalShIrradianceSnippet("            ")}
            ${spotProjectorCommonHelpersSnippet("            ")}
            ${spotProjectorPbrHelperSnippet("            ")}
            ${applyWaterFogSnippet(d.highp, "            ", linearSpace = true)}
            vec2 khrUv(vec2 uv, vec4 xform, vec2 offset) {
                return vec2(xform.x * uv.x + xform.y * uv.y, xform.z * uv.x + xform.w * uv.y) + offset;
            }
            vec2 khrGrad(vec2 g, vec4 xform) {
                return vec2(xform.x * g.x + xform.y * g.y, xform.z * g.x + xform.w * g.y);
            }
            vec4 sampleTerrainArray(sampler2DArray texArray, vec2 uv, float layer, vec2 ddx, vec2 ddy) {
                return textureGrad(
                    texArray,
                    vec3(uv.x, 1.0 - uv.y, layer),
                    vec2(ddx.x, -ddx.y),
                    vec2(ddy.x, -ddy.y)
                );
            }
            vec3 safeNormalize(vec3 v, vec3 fallback) {
                float lenSq = dot(v, v);
                return lenSq > 1e-8 ? v * inversesqrt(lenSq) : fallback;
            }
            float computeHeightBlendWeight(
                float linearF,
                vec3 lowerRgb,
                float lowerAo,
                vec3 upperRgb,
                float upperAo,
                float blendStrength
            ) {
                if (blendStrength <= 0.001) {
                    return linearF;
                }
                float lowerLum = sqrt(clamp(dot(lowerRgb, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0));
                float upperLum = sqrt(clamp(dot(upperRgb, vec3(0.2126, 0.7152, 0.0722)), 0.0, 1.0));
                float h0 = clamp(lowerLum * 0.75 + clamp(lowerAo, 0.0, 1.0) * 0.25, 0.0, 1.0);
                float h1 = clamp(upperLum * 0.75 + clamp(upperAo, 0.0, 1.0) * 0.25, 0.0, 1.0);
                float edgeEnvelope = smoothstep(0.0, 0.15, linearF) * (1.0 - smoothstep(0.85, 1.0, linearF));
                float effectiveStrength = blendStrength * edgeEnvelope;
                float w0 = (1.0 - linearF) + h0 * effectiveStrength;
                float w1 = linearF + h1 * effectiveStrength;
                float ma = max(w0, w1) - 0.18;
                float b0 = max(w0 - ma, 0.0);
                float b1 = max(w1 - ma, 0.0);
                float denom = b0 + b1;
                float heightF = denom > 1e-5 ? (b1 / denom) : linearF;
                return mix(linearF, heightF, effectiveStrength);
            }
            vec3 sampleLayerDetail(
                float layer,
                vec2 uvXY,
                vec2 ddxXY,
                vec2 ddyXY,
                vec2 uvXZ,
                vec2 ddxXZ,
                vec2 ddyXZ,
                vec2 uvYZ,
                vec2 ddxYZ,
                vec2 ddyYZ,
                bool useTriplanar,
                vec3 triW,
                float useDetail,
                vec4 xform,
                vec2 offset,
                vec3 baseColorFactor
            ) {
                if (!useTriplanar) {
                    vec3 cXY = sampleTerrainArray(
                        uDetailArray,
                        khrUv(uvXY, xform, offset),
                        layer,
                        khrGrad(ddxXY, xform),
                        khrGrad(ddyXY, xform)
                    ).rgb;
                    if (useDetail > 1.5) {
                        cXY = srgbToLinear(cXY);
                    }
                    return cXY * baseColorFactor;
                }
                vec3 accum = vec3(0.0);
                if (triW.z > 0.0) {
                    vec3 cXY = sampleTerrainArray(
                        uDetailArray,
                        khrUv(uvXY, xform, offset),
                        layer,
                        khrGrad(ddxXY, xform),
                        khrGrad(ddyXY, xform)
                    ).rgb;
                    if (useDetail > 1.5) {
                        cXY = srgbToLinear(cXY);
                    }
                    accum += cXY * triW.z;
                }
                if (triW.y > 0.0) {
                    vec3 cXZ = sampleTerrainArray(
                        uDetailArray,
                        khrUv(uvXZ, xform, offset),
                        layer,
                        khrGrad(ddxXZ, xform),
                        khrGrad(ddyXZ, xform)
                    ).rgb;
                    if (useDetail > 1.5) {
                        cXZ = srgbToLinear(cXZ);
                    }
                    accum += cXZ * triW.y;
                }
                if (triW.x > 0.0) {
                    vec3 cYZ = sampleTerrainArray(
                        uDetailArray,
                        khrUv(uvYZ, xform, offset),
                        layer,
                        khrGrad(ddxYZ, xform),
                        khrGrad(ddyYZ, xform)
                    ).rgb;
                    if (useDetail > 1.5) {
                        cYZ = srgbToLinear(cYZ);
                    }
                    accum += cYZ * triW.x;
                }
                return accum * baseColorFactor;
            }
            vec3 sampleLayerEmissive(
                float layer,
                vec2 uvXY,
                vec2 ddxXY,
                vec2 ddyXY,
                vec2 uvXZ,
                vec2 ddxXZ,
                vec2 ddyXZ,
                vec2 uvYZ,
                vec2 ddxYZ,
                vec2 ddyYZ,
                bool useTriplanar,
                vec3 triW,
                float useEmissive,
                vec4 xform,
                vec2 offset,
                vec3 emissiveFactor
            ) {
                if (useEmissive <= 0.5) {
                    return emissiveFactor;
                }
                if (!useTriplanar) {
                    vec3 eXY = sampleTerrainArray(
                        uEmissiveArray,
                        khrUv(uvXY, xform, offset),
                        layer,
                        khrGrad(ddxXY, xform),
                        khrGrad(ddyXY, xform)
                    ).rgb;
                    if (useEmissive > 1.5) {
                        eXY = srgbToLinear(eXY);
                    }
                    return eXY * emissiveFactor;
                }
                vec3 accum = vec3(0.0);
                if (triW.z > 0.0) {
                    vec3 eXY = sampleTerrainArray(
                        uEmissiveArray,
                        khrUv(uvXY, xform, offset),
                        layer,
                        khrGrad(ddxXY, xform),
                        khrGrad(ddyXY, xform)
                    ).rgb;
                    if (useEmissive > 1.5) {
                        eXY = srgbToLinear(eXY);
                    }
                    accum += eXY * triW.z;
                }
                if (triW.y > 0.0) {
                    vec3 eXZ = sampleTerrainArray(
                        uEmissiveArray,
                        khrUv(uvXZ, xform, offset),
                        layer,
                        khrGrad(ddxXZ, xform),
                        khrGrad(ddyXZ, xform)
                    ).rgb;
                    if (useEmissive > 1.5) {
                        eXZ = srgbToLinear(eXZ);
                    }
                    accum += eXZ * triW.y;
                }
                if (triW.x > 0.0) {
                    vec3 eYZ = sampleTerrainArray(
                        uEmissiveArray,
                        khrUv(uvYZ, xform, offset),
                        layer,
                        khrGrad(ddxYZ, xform),
                        khrGrad(ddyYZ, xform)
                    ).rgb;
                    if (useEmissive > 1.5) {
                        eYZ = srgbToLinear(eYZ);
                    }
                    accum += eYZ * triW.x;
                }
                return accum * emissiveFactor;
            }
            vec3 sampleLayerNormalPlane(
                float layer,
                vec2 uv,
                vec2 ddx,
                vec2 ddy,
                float normalScale,
                vec4 xform,
                vec2 offset
            ) {
                vec2 nuv = khrUv(uv, xform, offset);
                vec2 nddx = khrGrad(ddx, xform);
                vec2 nddy = khrGrad(ddy, xform);
                vec2 xy = sampleTerrainArray(uNormalArray, nuv, layer, nddx, nddy).rg * 2.0 - 1.0;
                vec3 n = vec3(xy, sqrt(max(1.0 - dot(xy, xy), 0.0)));
                n.xy *= normalScale;
                return safeNormalize(n, vec3(0.0, 0.0, 1.0));
            }
            vec3 sampleLayerNormal(
                float layer,
                vec2 tiled,
                vec2 ddx,
                vec2 ddy,
                vec2 uvXZ,
                vec2 ddxXZ,
                vec2 ddyXZ,
                vec2 uvYZ,
                vec2 ddxYZ,
                vec2 ddyYZ,
                bool useTriplanar,
                vec3 triW,
                vec3 worldGeoNormal,
                mat3 worldTbn,
                float signX,
                float signY,
                float useNormal,
                float normalScale,
                vec4 xform,
                vec2 offset
            ) {
                if (useNormal <= 0.5) {
                    return vec3(0.0, 0.0, 1.0);
                }
                if (!useTriplanar) {
                    return sampleLayerNormalPlane(layer, tiled, ddx, ddy, normalScale, xform, offset);
                }
                vec3 worldAccum = vec3(0.0);
                if (triW.z > 0.0) {
                    vec3 nXY = sampleLayerNormalPlane(layer, tiled, ddx, ddy, normalScale, xform, offset);
                    vec3 worldNXY = worldTbn * nXY;
                    worldAccum += worldNXY * triW.z;
                }
                if (triW.y > 0.0) {
                    vec3 nXZ = sampleLayerNormalPlane(layer, uvXZ, ddxXZ, ddyXZ, normalScale, xform, offset);
                    vec3 worldNXZ = vec3(-signY * nXZ.x + worldGeoNormal.x, nXZ.z * worldGeoNormal.y, nXZ.y + worldGeoNormal.z);
                    worldAccum += worldNXZ * triW.y;
                }
                if (triW.x > 0.0) {
                    vec3 nYZ = sampleLayerNormalPlane(layer, uvYZ, ddxYZ, ddyYZ, normalScale, xform, offset);
                    vec3 worldNYZ = vec3(nYZ.z * worldGeoNormal.x, signX * nYZ.x + worldGeoNormal.y, nYZ.y + worldGeoNormal.z);
                    worldAccum += worldNYZ * triW.x;
                }
                vec3 worldBlended = safeNormalize(worldAccum, worldGeoNormal);
                return safeNormalize(transpose(worldTbn) * worldBlended, vec3(0.0, 0.0, 1.0));
            }
            vec3 sampleLayerMrPlane(
                float layer,
                vec2 uv,
                vec2 ddx,
                vec2 ddy,
                float useMr,
                float roughFactor,
                float metalFactor,
                float useOcc,
                float occStrength,
                vec4 mrXform,
                vec2 mrOffset,
                vec4 occXform,
                vec2 occOffset
            ) {
                float roughness = roughFactor;
                float metallic = metalFactor;
                float packedOcc = 1.0;
                if (useMr > 0.5) {
                    vec2 mruv = khrUv(uv, mrXform, mrOffset);
                    vec2 mrddx = khrGrad(ddx, mrXform);
                    vec2 mrddy = khrGrad(ddy, mrXform);
                    vec4 mr = sampleTerrainArray(uMrArray, mruv, layer, mrddx, mrddy);
                    roughness = mr.g * roughFactor;
                    metallic = mr.b * metalFactor;
                    packedOcc = mr.r;
                }
                float ao = 1.0;
                if (useOcc > 1.5) {
                    vec2 occuv = khrUv(uv, occXform, occOffset);
                    vec2 occddx = khrGrad(ddx, occXform);
                    vec2 occddy = khrGrad(ddy, occXform);
                    float occ = sampleTerrainArray(uMrArray, occuv, layer, occddx, occddy).a;
                    ao = mix(1.0, occ, occStrength);
                } else if (useOcc > 0.5 && useMr > 0.5) {
                    ao = mix(1.0, packedOcc, occStrength);
                }
                return vec3(roughness, metallic, ao);
            }
            vec3 sampleLayerMr(
                float layer,
                vec2 tiled,
                vec2 ddx,
                vec2 ddy,
                vec2 uvXZ,
                vec2 ddxXZ,
                vec2 ddyXZ,
                vec2 uvYZ,
                vec2 ddxYZ,
                vec2 ddyYZ,
                bool useTriplanar,
                vec3 triW,
                float useMr,
                float roughFactor,
                float metalFactor,
                float useOcc,
                float occStrength,
                vec4 mrXform,
                vec2 mrOffset,
                vec4 occXform,
                vec2 occOffset
            ) {
                if (useMr <= 0.5 && useOcc <= 1.5) {
                    return vec3(roughFactor, metalFactor, 1.0);
                }
                if (!useTriplanar) {
                    return sampleLayerMrPlane(layer, tiled, ddx, ddy, useMr, roughFactor, metalFactor, useOcc, occStrength, mrXform, mrOffset, occXform, occOffset);
                }
                vec3 accum = vec3(0.0);
                if (triW.z > 0.0) {
                    accum += sampleLayerMrPlane(layer, tiled, ddx, ddy, useMr, roughFactor, metalFactor, useOcc, occStrength, mrXform, mrOffset, occXform, occOffset) * triW.z;
                }
                if (triW.y > 0.0) {
                    accum += sampleLayerMrPlane(layer, uvXZ, ddxXZ, ddyXZ, useMr, roughFactor, metalFactor, useOcc, occStrength, mrXform, mrOffset, occXform, occOffset) * triW.y;
                }
                if (triW.x > 0.0) {
                    accum += sampleLayerMrPlane(layer, uvYZ, ddxYZ, ddyYZ, useMr, roughFactor, metalFactor, useOcc, occStrength, mrXform, mrOffset, occXform, occOffset) * triW.x;
                }
                return accum;
            }
            ${pointLightAttenuationSnippet("            ")}
            void main() {
                float value = clamp(texture(uComposition, vUv).r * 3.0, 0.0, 3.0);
                float base = min(floor(value), 2.0);
                float f = value - base;
                const float layerWeightEps = 0.01;
                bool sampleLower = f < (1.0 - layerWeightEps);
                bool sampleUpper = f > layerWeightEps;
                f = !sampleUpper ? 0.0 : (!sampleLower ? 1.0 : f);

                vec2 tiled = vUv * uTileScale;
                vec2 ddx = dFdx(tiled);
                vec2 ddy = dFdy(tiled);

                // Analytic heightfield tangent frame from vNormal (no vertex tangent attribute required).
                vec3 worldGeoNormal = safeNormalize(vNormal, vec3(0.0, 0.0, 1.0));
                vec3 hT = (worldGeoNormal.x * worldGeoNormal.x < 0.998)
                    ? safeNormalize(vec3(1.0, 0.0, 0.0) - worldGeoNormal * worldGeoNormal.x, vec3(1.0, 0.0, 0.0))
                    : vec3(0.0, 1.0, 0.0);
                vec3 hB = safeNormalize(cross(worldGeoNormal, hT), vec3(0.0, 1.0, 0.0));
                mat3 worldTbn = mat3(hT, hB, worldGeoNormal);

                // World-space XZ/YZ triplanar coordinates and derivatives computed before dynamic branches.
                float triScale = uTileScale / 256.0;
                vec2 rawUvXZ = vWorldPos.xz * triScale;
                vec2 rawUvYZ = vWorldPos.yz * triScale;
                vec2 rawDdxXZ = dFdx(rawUvXZ);
                vec2 rawDdyXZ = dFdy(rawUvXZ);
                vec2 rawDdxYZ = dFdx(rawUvYZ);
                vec2 rawDdyYZ = dFdy(rawUvYZ);

                // Planar reflection horizontal clip plane (after derivatives so helper lanes stay valid).
                if (vWorldPos.z < uWaterClipZ) discard;

                highp vec3 toCam = uCameraPos - vWorldPos;
                highp float camDist = length(toCam);
                float triFadeStart = uTriplanarFadeParams.x;
                float triFadeEnd = uTriplanarFadeParams.y;

                const float slopeThreshold = 0.90;
                bool useTriplanar = uUseTriplanar > 0.5 && abs(worldGeoNormal.z) < slopeThreshold;
                if (triFadeEnd <= 0.0 || camDist >= triFadeEnd) {
                    useTriplanar = false;
                }
                float signX = worldGeoNormal.x < 0.0 ? -1.0 : 1.0;
                float signY = worldGeoNormal.y < 0.0 ? -1.0 : 1.0;
                vec2 uvXZ = vec2(-signY * rawUvXZ.x, rawUvXZ.y);
                vec2 ddxXZ = vec2(-signY * rawDdxXZ.x, rawDdxXZ.y);
                vec2 ddyXZ = vec2(-signY * rawDdyXZ.x, rawDdyXZ.y);
                vec2 uvYZ = vec2(signX * rawUvYZ.x, rawUvYZ.y);
                vec2 ddxYZ = vec2(signX * rawDdxYZ.x, rawDdxYZ.y);
                vec2 ddyYZ = vec2(signX * rawDdyYZ.x, rawDdyYZ.y);

                const float triWeightEps = 0.05;
                vec3 triW = vec3(0.0, 0.0, 1.0);
                if (useTriplanar) {
                    vec3 triAbsN = abs(worldGeoNormal);
                    triW = pow(triAbsN, vec3(4.0));
                    float sideFade = smoothstep(slopeThreshold, slopeThreshold - 0.15, triAbsN.z);
                    triW.xy *= sideFade;
                    float triWSum = triW.x + triW.y + triW.z;
                    triW = triWSum > 1e-5 ? (triW / triWSum) : vec3(0.0, 0.0, 1.0);
                    float distFade = 1.0 - smoothstep(triFadeStart, max(triFadeEnd, triFadeStart + 0.001), camDist);
                    triW = mix(vec3(0.0, 0.0, 1.0), triW, distFade);
                    if (triW.x <= triW.y && triW.x <= triW.z) {
                        triW.x = 0.0;
                    } else if (triW.y <= triW.z) {
                        triW.y = 0.0;
                    } else {
                        triW.z = 0.0;
                    }
                    triW *= step(vec3(triWeightEps), triW);
                    float prunedTriWSum = triW.x + triW.y + triW.z;
                    triW = prunedTriWSum > 1e-5 ? (triW / prunedTriWSum) : vec3(0.0, 0.0, 1.0);
                    if (triW.x <= 0.0 && triW.y <= 0.0) {
                        useTriplanar = false;
                    }
                }

                bool anyNormal = false;
                bool bothDetailsLoaded = false;
                vec3 lowerNormal = vec3(0.0, 0.0, 1.0);
                vec3 upperNormal = vec3(0.0, 0.0, 1.0);
                vec3 lower = vec3(0.0);
                vec3 upper = vec3(0.0);
                vec3 lowerMrAo = vec3(1.0, 0.0, 1.0);
                vec3 upperMrAo = vec3(1.0, 0.0, 1.0);
                vec3 lowerEmissive = vec3(0.0);
                vec3 upperEmissive = vec3(0.0);

                if (base < 0.5) {
                    anyNormal = (sampleLower && uNormalUse.x > 0.5) || (sampleUpper && uNormalUse.y > 0.5);
                    bothDetailsLoaded = uDetailUse.x > 0.5 && uDetailUse.y > 0.5;
                    if (sampleLower) {
                        if (anyNormal) {
                            lowerNormal = sampleLayerNormal(0.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, worldGeoNormal, worldTbn, signX, signY, uNormalUse.x, uNormalScales.x, uNormalXform0, uNormalOffset01.xy);
                        }
                        lower = uDetailUse.x > 0.5
                            ? sampleLayerDetail(0.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uDetailUse.x, uBaseXform0, uBaseOffset01.xy, uBaseColorFactor0)
                            : uFallback0;
                        lowerMrAo = sampleLayerMr(0.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uMrUse.x, uRoughnessFactors.x, uMetallicFactors.x, uOcclusionUse.x, uOcclusionStrengths.x, uMrXform0, uMrOffset01.xy, uOcclusionXform0, uOcclusionOffset01.xy);
                        lowerEmissive = sampleLayerEmissive(0.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uEmissiveUse.x, uEmissiveXform0, uEmissiveOffset01.xy, uEmissiveFactor0);
                    }
                    if (sampleUpper) {
                        if (anyNormal) {
                            upperNormal = sampleLayerNormal(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, worldGeoNormal, worldTbn, signX, signY, uNormalUse.y, uNormalScales.y, uNormalXform1, uNormalOffset01.zw);
                        }
                        upper = uDetailUse.y > 0.5
                            ? sampleLayerDetail(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uDetailUse.y, uBaseXform1, uBaseOffset01.zw, uBaseColorFactor1)
                            : uFallback1;
                        upperMrAo = sampleLayerMr(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uMrUse.y, uRoughnessFactors.y, uMetallicFactors.y, uOcclusionUse.y, uOcclusionStrengths.y, uMrXform1, uMrOffset01.zw, uOcclusionXform1, uOcclusionOffset01.zw);
                        upperEmissive = sampleLayerEmissive(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uEmissiveUse.y, uEmissiveXform1, uEmissiveOffset01.zw, uEmissiveFactor1);
                    }
                } else if (base < 1.5) {
                    anyNormal = (sampleLower && uNormalUse.y > 0.5) || (sampleUpper && uNormalUse.z > 0.5);
                    bothDetailsLoaded = uDetailUse.y > 0.5 && uDetailUse.z > 0.5;
                    if (sampleLower) {
                        if (anyNormal) {
                            lowerNormal = sampleLayerNormal(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, worldGeoNormal, worldTbn, signX, signY, uNormalUse.y, uNormalScales.y, uNormalXform1, uNormalOffset01.zw);
                        }
                        lower = uDetailUse.y > 0.5
                            ? sampleLayerDetail(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uDetailUse.y, uBaseXform1, uBaseOffset01.zw, uBaseColorFactor1)
                            : uFallback1;
                        lowerMrAo = sampleLayerMr(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uMrUse.y, uRoughnessFactors.y, uMetallicFactors.y, uOcclusionUse.y, uOcclusionStrengths.y, uMrXform1, uMrOffset01.zw, uOcclusionXform1, uOcclusionOffset01.zw);
                        lowerEmissive = sampleLayerEmissive(1.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uEmissiveUse.y, uEmissiveXform1, uEmissiveOffset01.zw, uEmissiveFactor1);
                    }
                    if (sampleUpper) {
                        if (anyNormal) {
                            upperNormal = sampleLayerNormal(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, worldGeoNormal, worldTbn, signX, signY, uNormalUse.z, uNormalScales.z, uNormalXform2, uNormalOffset23.xy);
                        }
                        upper = uDetailUse.z > 0.5
                            ? sampleLayerDetail(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uDetailUse.z, uBaseXform2, uBaseOffset23.xy, uBaseColorFactor2)
                            : uFallback2;
                        upperMrAo = sampleLayerMr(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uMrUse.z, uRoughnessFactors.z, uMetallicFactors.z, uOcclusionUse.z, uOcclusionStrengths.z, uMrXform2, uMrOffset23.xy, uOcclusionXform2, uOcclusionOffset23.xy);
                        upperEmissive = sampleLayerEmissive(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uEmissiveUse.z, uEmissiveXform2, uEmissiveOffset23.xy, uEmissiveFactor2);
                    }
                } else {
                    anyNormal = (sampleLower && uNormalUse.z > 0.5) || (sampleUpper && uNormalUse.w > 0.5);
                    bothDetailsLoaded = uDetailUse.z > 0.5 && uDetailUse.w > 0.5;
                    if (sampleLower) {
                        if (anyNormal) {
                            lowerNormal = sampleLayerNormal(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, worldGeoNormal, worldTbn, signX, signY, uNormalUse.z, uNormalScales.z, uNormalXform2, uNormalOffset23.xy);
                        }
                        lower = uDetailUse.z > 0.5
                            ? sampleLayerDetail(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uDetailUse.z, uBaseXform2, uBaseOffset23.xy, uBaseColorFactor2)
                            : uFallback2;
                        lowerMrAo = sampleLayerMr(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uMrUse.z, uRoughnessFactors.z, uMetallicFactors.z, uOcclusionUse.z, uOcclusionStrengths.z, uMrXform2, uMrOffset23.xy, uOcclusionXform2, uOcclusionOffset23.xy);
                        lowerEmissive = sampleLayerEmissive(2.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uEmissiveUse.z, uEmissiveXform2, uEmissiveOffset23.xy, uEmissiveFactor2);
                    }
                    if (sampleUpper) {
                        if (anyNormal) {
                            upperNormal = sampleLayerNormal(3.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, worldGeoNormal, worldTbn, signX, signY, uNormalUse.w, uNormalScales.w, uNormalXform3, uNormalOffset23.zw);
                        }
                        upper = uDetailUse.w > 0.5
                            ? sampleLayerDetail(3.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uDetailUse.w, uBaseXform3, uBaseOffset23.zw, uBaseColorFactor3)
                            : uFallback3;
                        upperMrAo = sampleLayerMr(3.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uMrUse.w, uRoughnessFactors.w, uMetallicFactors.w, uOcclusionUse.w, uOcclusionStrengths.w, uMrXform3, uMrOffset23.zw, uOcclusionXform3, uOcclusionOffset23.zw);
                        upperEmissive = sampleLayerEmissive(3.0, tiled, ddx, ddy, uvXZ, ddxXZ, ddyXZ, uvYZ, ddxYZ, ddyYZ, useTriplanar, triW, uEmissiveUse.w, uEmissiveXform3, uEmissiveOffset23.zw, uEmissiveFactor3);
                    }
                }

                if (!sampleUpper) {
                    upper = lower;
                    upperNormal = lowerNormal;
                    upperMrAo = lowerMrAo;
                    upperEmissive = lowerEmissive;
                } else if (!sampleLower) {
                    lower = upper;
                    lowerNormal = upperNormal;
                    lowerMrAo = upperMrAo;
                    lowerEmissive = upperEmissive;
                }

                if (sampleLower && sampleUpper && bothDetailsLoaded) {
                    float heightFadeStart = triFadeEnd > 0.0 ? triFadeStart : 48.0;
                    float heightFadeEnd = triFadeEnd > 0.0 ? max(triFadeEnd, triFadeStart + 0.001) : 96.0;
                    float heightBlendStrength = 1.0 - smoothstep(heightFadeStart, heightFadeEnd, camDist);
                    f = computeHeightBlendWeight(f, lower, lowerMrAo.z, upper, upperMrAo.z, heightBlendStrength);
                }

                vec3 albedoLin = mix(lower, upper, f);
                vec3 mrAo = mix(lowerMrAo, upperMrAo, f);
                vec3 emissive = mix(lowerEmissive, upperEmissive, f);
                vec3 n = worldGeoNormal;
                if (anyNormal) {
                    vec3 blendedTanN = safeNormalize(mix(lowerNormal, upperNormal, f), vec3(0.0, 0.0, 1.0));
                    n = safeNormalize(worldTbn * blendedTanN, worldGeoNormal);
                }

                vec3 lDir = normalize(uLightDir);
                vec3 viewDir = toCam / max(camDist, 0.001);
                float ndl = max(dot(n, lDir), 0.0);
                float shadow = sampleShadowPcf(vWorldPos, worldGeoNormal, ndl);
                float hemi = 0.5 + 0.5 * n.z;
                float roughness = clamp(mrAo.x, 0.04, 1.0);
                float metallic = clamp(mrAo.y, 0.0, 1.0);
                float ao = clamp(mrAo.z, 0.0, 1.0);
                vec3 F0 = mix(vec3(0.04), albedoLin, metallic);
                vec3 direct = evalPbrLightF0(n, viewDir, lDir, uLightColor * (2.2 * shadow), albedoLin, metallic, roughness, F0);
                vec3 ambEnv = uAmbientColor * mix(0.78, 1.12, hemi) * ao;
                float ndv = max(dot(n, viewDir), 0.0);
                vec3 Fenv = F0 + (max(vec3(1.0 - roughness), F0) - F0) * pow(1.0 - ndv, 5.0);
                vec3 fogLin = srgbToLinear(uFogColor);
                ${GlesSkyIblShaderSnippets.iblEnvDiffuseSpecSnippet("                ")}
                for (int i = 0; i < $MAX_POINT_LIGHTS_ES3; i++) {
                    if (i >= uLightCount) break;
                    highp vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                    highp float radius = max(uLightPosRange[i].w, 0.1);
                    highp float d = length(toLight);
                    if (d < radius) {
                        float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);
                        vec3 pDir = toLight / max(d, 0.001);
                        direct += evalPbrLightF0(n, viewDir, pDir, uLightColorInt[i].rgb * (att * 2.2), albedoLin, metallic, roughness, F0);
                    }
                }
                direct += evalSpotProjectorsPbr(vWorldPos, n, viewDir, albedoLin, metallic, roughness, F0, ao);
                vec3 lit = envDiff + envSpec + direct + emissive;

                vec3 finalCol;
                if (vWorldPos.z <= uWaterHeight && uSuppressUnderwaterCamFog < 0.5) {
                    finalCol = applyWaterFog(lit, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                } else if (uCameraPos.z > uWaterHeight || uSuppressUnderwaterCamFog > 0.5) {
                    ${d.highp} vec3 toFrag = vWorldPos - uCameraPos;
                    ${d.highp} float dist = length(toFrag);
                    vec3 viewRay = toFrag / max(dist, 0.001);
                    ${d.highp} float fogCamZ = uSuppressUnderwaterCamFog > 0.5 ? max(uCameraPos.z, uWaterHeight) : uCameraPos.z;
                    float heightAtten = exp(-max(vWorldPos.z - fogCamZ, 0.0) * max(uFogHeightFalloff, 0.0));
                    float fogFactor = clamp((1.0 - exp(-max(dist - 28.0, 0.0) * max(uFogDensity, 0.0015))) * heightAtten, 0.0, 0.82);
                    float sunScatter = pow(max(dot(viewRay, lDir), 0.0), 6.0) * 0.35;
                    vec3 fogTint = mix(fogLin, srgbToLinear(uFogInscatterColor), sunScatter);
                    finalCol = mix(lit, fogTint, clamp(fogFactor, 0.0, 1.0));
                } else {
                    ${d.highp} float tWater = clamp((uWaterHeight - uCameraPos.z) / max(vWorldPos.z - uCameraPos.z, 1e-5), 0.0, 1.0);
                    ${d.highp} vec3 surfacePos = mix(uCameraPos, vWorldPos, tWater);
                    ${d.highp} vec3 toFrag = vWorldPos - uCameraPos;
                    ${d.highp} float airDist = length(vWorldPos - surfacePos);
                    vec3 viewRay = toFrag / max(length(toFrag), 0.001);
                    float heightAtten = exp(-max(vWorldPos.z - uWaterHeight, 0.0) * max(uFogHeightFalloff, 0.0));
                    float fogFactor = clamp((1.0 - exp(-max(airDist - 28.0, 0.0) * max(uFogDensity, 0.0015))) * heightAtten, 0.0, 0.82);
                    float sunScatter = pow(max(dot(viewRay, lDir), 0.0), 6.0) * 0.35;
                    vec3 fogTint = mix(fogLin, srgbToLinear(uFogInscatterColor), sunScatter);
                    vec3 aboveCol = mix(lit, fogTint, clamp(fogFactor, 0.0, 1.0));
                    finalCol = applyWaterFog(aboveCol, surfacePos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                }
                if (uLinearOutput < 0.5) finalCol = linearToSrgb(acesFilm(finalCol));
                ${d.outAssign} = vec4(finalCol, 1.0);
                fragMaterial = vec2(roughness, metallic);
            }
        """.trimIndent()

    private fun terrainEs2FragmentShader(d: GlslDialect): String =
        """
            ${d.header}
            ${d.fragPrecisionPreamble("            ")}
            ${d.vIn} ${d.highp} vec3 vWorldPos;
            ${d.vIn} vec3 vNormal;
            ${d.vIn} vec2 vUv;
            uniform sampler2D uComposition;
            uniform sampler2D uDetail0;
            uniform sampler2D uDetail1;
            uniform sampler2D uDetail2;
            uniform sampler2D uDetail3;
            uniform vec4 uDetailUse;
            uniform vec4 uDetailFlipY;
            uniform vec3 uFallback0;
            uniform vec3 uFallback1;
            uniform vec3 uFallback2;
            uniform vec3 uFallback3;
            uniform vec3 uBaseColorFactor0;
            uniform vec3 uBaseColorFactor1;
            uniform vec3 uBaseColorFactor2;
            uniform vec3 uBaseColorFactor3;
            uniform vec3 uEmissiveFactor0;
            uniform vec3 uEmissiveFactor1;
            uniform vec3 uEmissiveFactor2;
            uniform vec3 uEmissiveFactor3;
            uniform float uTileScale;
            uniform vec3 uLightDir;
            uniform vec3 uLightColor;
            uniform vec3 uAmbientColor;
            uniform int uLightCount;
            uniform ${d.highp} vec4 uLightPosRange[$MAX_POINT_LIGHTS_ES2];
            uniform vec4 uLightColorInt[$MAX_POINT_LIGHTS_ES2];
            uniform vec3 uFogColor;
            uniform float uFogDensity;
            uniform float uFogHeightFalloff;
            uniform vec3 uFogInscatterColor;
            uniform ${d.highp} float uWaterHeight;
            uniform ${d.highp} float uWaterClipZ;
            uniform vec3 uWaterFogColor;
            uniform float uWaterFogDensity;
            uniform float uWaterFogKS;
            uniform float uSuppressUnderwaterCamFog;
            uniform ${d.highp} vec3 uCameraPos;
            ${pointLightAttenuationSnippet("            ")}
            ${applyWaterFogSnippet(d.highp, "            ", linearSpace = false)}
            void main() {
                if (vWorldPos.z < uWaterClipZ) discard;
                float value = clamp(${d.texFn}(uComposition, vUv).r * 3.0, 0.0, 3.0);
                float base = min(floor(value), 2.0);
                float f = value - base;
                const float layerWeightEps = 0.004;
                bool sampleLower = f < (1.0 - layerWeightEps);
                bool sampleUpper = f > layerWeightEps;
                f = !sampleUpper ? 0.0 : (!sampleLower ? 1.0 : f);
                vec2 tuv = vUv * uTileScale;
                vec3 lower = vec3(0.0);
                vec3 upper = vec3(0.0);
                vec3 lowerEmissive = vec3(0.0);
                vec3 upperEmissive = vec3(0.0);
                if (base < 0.5) {
                    if (sampleLower) {
                        if (uDetailUse.x > 0.5) {
                            vec2 tuv0 = vec2(tuv.x, mix(tuv.y, 1.0 - tuv.y, uDetailFlipY.x));
                            lower = ${d.texFn}(uDetail0, tuv0).rgb * uBaseColorFactor0;
                        } else {
                            lower = uFallback0;
                        }
                        lowerEmissive = uEmissiveFactor0;
                    }
                    if (sampleUpper) {
                        if (uDetailUse.y > 0.5) {
                            vec2 tuv1 = vec2(tuv.x, mix(tuv.y, 1.0 - tuv.y, uDetailFlipY.y));
                            upper = ${d.texFn}(uDetail1, tuv1).rgb * uBaseColorFactor1;
                        } else {
                            upper = uFallback1;
                        }
                        upperEmissive = uEmissiveFactor1;
                    }
                } else if (base < 1.5) {
                    if (sampleLower) {
                        if (uDetailUse.y > 0.5) {
                            vec2 tuv1 = vec2(tuv.x, mix(tuv.y, 1.0 - tuv.y, uDetailFlipY.y));
                            lower = ${d.texFn}(uDetail1, tuv1).rgb * uBaseColorFactor1;
                        } else {
                            lower = uFallback1;
                        }
                        lowerEmissive = uEmissiveFactor1;
                    }
                    if (sampleUpper) {
                        if (uDetailUse.z > 0.5) {
                            vec2 tuv2 = vec2(tuv.x, mix(tuv.y, 1.0 - tuv.y, uDetailFlipY.z));
                            upper = ${d.texFn}(uDetail2, tuv2).rgb * uBaseColorFactor2;
                        } else {
                            upper = uFallback2;
                        }
                        upperEmissive = uEmissiveFactor2;
                    }
                } else {
                    if (sampleLower) {
                        if (uDetailUse.z > 0.5) {
                            vec2 tuv2 = vec2(tuv.x, mix(tuv.y, 1.0 - tuv.y, uDetailFlipY.z));
                            lower = ${d.texFn}(uDetail2, tuv2).rgb * uBaseColorFactor2;
                        } else {
                            lower = uFallback2;
                        }
                        lowerEmissive = uEmissiveFactor2;
                    }
                    if (sampleUpper) {
                        if (uDetailUse.w > 0.5) {
                            vec2 tuv3 = vec2(tuv.x, mix(tuv.y, 1.0 - tuv.y, uDetailFlipY.w));
                            upper = ${d.texFn}(uDetail3, tuv3).rgb * uBaseColorFactor3;
                        } else {
                            upper = uFallback3;
                        }
                        upperEmissive = uEmissiveFactor3;
                    }
                }
                if (!sampleUpper) {
                    upper = lower;
                    upperEmissive = lowerEmissive;
                } else if (!sampleLower) {
                    lower = upper;
                    lowerEmissive = upperEmissive;
                }
                vec3 albedo = mix(lower, upper, f);
                vec3 emissive = mix(lowerEmissive, upperEmissive, f);

                vec3 n = normalize(vNormal);
                vec3 lDir = normalize(uLightDir);
                float ndl = max(dot(n, lDir), 0.0);
                vec3 accum = uAmbientColor + uLightColor * ndl;
                ${blinnPhongPointLightsSnippet(d.highp, MAX_POINT_LIGHTS_ES2, "                ")}
                vec3 lit = albedo * accum + emissive;

                vec3 finalCol;
                if (vWorldPos.z <= uWaterHeight && uSuppressUnderwaterCamFog < 0.5) {
                    finalCol = applyWaterFog(lit, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                } else if (uCameraPos.z > uWaterHeight || uSuppressUnderwaterCamFog > 0.5) {
                    ${d.highp} vec3 toFrag = vWorldPos - uCameraPos;
                    ${d.highp} float dist = length(toFrag);
                    vec3 viewRay = toFrag / max(dist, 0.001);
                    ${d.highp} float fogCamZ = uSuppressUnderwaterCamFog > 0.5 ? max(uCameraPos.z, uWaterHeight) : uCameraPos.z;
                    float heightAtten = exp(-max(vWorldPos.z - fogCamZ, 0.0) * max(uFogHeightFalloff, 0.0));
                    float fogFactor = clamp((1.0 - exp(-max(dist - 28.0, 0.0) * max(uFogDensity, 0.0015))) * heightAtten, 0.0, 0.82);
                    float sunScatter = pow(max(dot(viewRay, lDir), 0.0), 6.0) * 0.35;
                    vec3 fogTint = mix(uFogColor, uFogInscatterColor, sunScatter);
                    finalCol = mix(lit, fogTint, clamp(fogFactor, 0.0, 1.0));
                } else {
                    ${d.highp} float tWater = clamp((uWaterHeight - uCameraPos.z) / max(vWorldPos.z - uCameraPos.z, 1e-5), 0.0, 1.0);
                    ${d.highp} vec3 surfacePos = mix(uCameraPos, vWorldPos, tWater);
                    ${d.highp} vec3 toFrag = vWorldPos - uCameraPos;
                    ${d.highp} float airDist = length(vWorldPos - surfacePos);
                    vec3 viewRay = toFrag / max(length(toFrag), 0.001);
                    float heightAtten = exp(-max(vWorldPos.z - uWaterHeight, 0.0) * max(uFogHeightFalloff, 0.0));
                    float fogFactor = clamp((1.0 - exp(-max(airDist - 28.0, 0.0) * max(uFogDensity, 0.0015))) * heightAtten, 0.0, 0.82);
                    float sunScatter = pow(max(dot(viewRay, lDir), 0.0), 6.0) * 0.35;
                    vec3 fogTint = mix(uFogColor, uFogInscatterColor, sunScatter);
                    vec3 aboveCol = mix(lit, fogTint, clamp(fogFactor, 0.0, 1.0));
                    finalCol = applyWaterFog(aboveCol, surfacePos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                }
                ${d.outAssign} = vec4(finalCol, 1.0);
            }
        """.trimIndent()

    fun waterShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val proceduralWaves =
            if (isEs3) {
                indentBlock(
                    """
                    float turbScale = 1.0 + uTurbulence;
                    float wx = (sin(p.x * 5.2 + waveTime * 1.4) * 0.055 + cos(p.y * 4.1 - waveTime * 1.1) * 0.045) * turbScale;
                    float wy = (cos(p.y * 5.7 + waveTime * 1.2) * 0.055 + sin(p.x * 3.7 + waveTime * 0.9) * 0.045) * turbScale;
                    n = normalize(vec3(wx, wy, 1.0));
                    """,
                    "                        ",
                )
            } else {
                indentBlock(
                    """
                    float turbScale = 1.0 + uTurbulence;
                    float wx = sin(p.x * 5.2 + waveTime * 1.4) * 0.055 * turbScale;
                    float wy = cos(p.y * 5.7 + waveTime * 1.2) * 0.055 * turbScale;
                    n = normalize(vec3(wx, wy, 1.0));
                    """,
                    "                        ",
                )
            }
        val specExpr =
            if (isEs3) {
                indentBlock(
                    """
                    float waterRough = clamp(uPlanarReflectionParams.x, 0.03137, 1.0);
                    float specExp = mix(104.0, 8.0, waterRough);
                    float specStrength = mix(1.0, 0.25, waterRough);
                    float spec = pow(max(dot(n, halfVec), 0.0), specExp) * specStrength;
                    """,
                    "                        ",
                )
            } else {
                indentBlock(
                    """
                    float waterRough = clamp(uWaterRoughness, 0.03137, 1.0);
                    float specExp = mix(68.0, 8.0, waterRough);
                    float specStrength = mix(0.90, 0.25, waterRough);
                    float spec = pow(max(dot(n, halfVec), 0.0), specExp) * specStrength;
                    """,
                    "                        ",
                )
            }
        val es3UniformDecls =
            if (isEs3) {
                indentBlock(
                    """
                    uniform float uLinearOutput;
                    uniform sampler2D uRefractionColorMap;
                    uniform highp sampler2D uRefractionDepthMap;
                    uniform sampler2D uPlanarReflectionMap;
                    uniform vec4 uWaterPassFlags;
                    uniform vec4 uRefractionParams;
                    uniform highp vec4 uViewportNearFar;
                    uniform mat4 uViewMatrix;
                    uniform highp mat4 uPlanarReflectionMatrix;
                    uniform vec4 uPlanarReflectionParams;
                    ${shadowUniformDeclsSnippet("                    ")}
                    """,
                    "                ",
                )
            } else {
                "uniform float uWaterRoughness;"
            }
        val displacerHelper =
            indentBlock(
                """
                bool displacerCut(${d.highp} vec2 p, ${d.highp} vec4 rect, float wake, ${d.highp} float time, inout vec2 wakeSlope) {
                    ${d.highp} vec2 toEdge = p - clamp(p, rect.xy, rect.zw);
                    ${d.highp} float sd = length(toEdge);
                    if (sd <= 0.0) return true;
                    if (wake > 0.0 && sd < 1.0) {
                        float falloff = 1.0 - sd;
                        vec2 dir = toEdge / max(sd, 1e-4);
                        wakeSlope += dir * (wake / 10.0) * 0.15 * falloff * sin(sd * 6.0 - time * 3.0);
                    }
                    return false;
                }
                """,
                "                ",
            )
        val waterColorHelpers =
            if (isEs3) {
                indentBlock(
                    """
                    ${acesFilmSnippet("                    ")}
                    ${srgbToLinearSnippet("                    ")}
                    ${linearToSrgbSnippet("                    ")}
                    ${sampleShadowPcfSnippet("                    ")}
                    highp float linearizeWaterDepth(highp float depthSample) {
                        highp float nearP = max(uViewportNearFar.z, 0.01);
                        highp float farP = max(uViewportNearFar.w, nearP + 1.0);
                        highp float zNdc = depthSample * 2.0 - 1.0;
                        return (2.0 * nearP * farP) / max(farP + nearP - zNdc * (farP - nearP), 1e-4);
                    }
                    """,
                    "                ",
                )
            } else {
                ""
            }
        val es3ColorPrelude =
            if (isEs3) {
                indentBlock(
                    """
                    vec3 fogLin = srgbToLinear(uFogColor);
                    vec3 zenithLin = (uLinearOutput > 0.5) ? max(uZenithColor, vec3(0.0)) : srgbToLinear(uZenithColor);
                    """,
                    "                    ",
                )
            } else {
                ""
            }
        val es3OutputConvert =
            if (isEs3) {
                "if (uLinearOutput < 0.5) waterCol = linearToSrgb(acesFilm(waterCol));"
            } else {
                ""
            }
        val underwaterFogColorVar = if (isEs3) "fogLin" else "uFogColor"
        val underwaterZenithVar = if (isEs3) "zenithLin" else "uZenithColor"
        val underwaterBody =
            indentBlock(
                """
                vec3 uwFogBase = $underwaterFogColorVar;
                vec3 uwZenith = $underwaterZenithVar;
                vec3 uwColor = clamp(uwFogBase * (uUnderwaterOptics.yzw + uLightColor * 0.6) * 1.6, 0.0, 1.0);
                vec3 view = -viewDir;
                float es = -view.z;
                float e0 = max(uWaterHeight - uCameraPos.z, 0.0);
                float l = max(distanceToCamera, 0.1);
                float kd = uFogDensity;
                float ks = uUnderwaterParams.y;
                float t1 = -kd * pow(0.98, ks * e0);
                float t2 = kd + ks * es;
                float t3 = pow(0.98, t2 * l) - 1.0;
                float inscatter = abs(t2) < 1e-4 ? t1 * l * log(0.98) : t1 / t2 * t3;
                float fogL = pow(max(clamp(inscatter, 0.0, 1.0), 1e-6), 1.0 / 1.7);
                float fogD = pow(0.98, l * kd);
                float volumetric = 0.0;
                if (uUnderwaterParams.z > 0.5) {
                    float sunAlign = max(dot(view, lDir), 0.0);
                    volumetric = sunAlign * sunAlign;
                }
                uwColor = uwColor * fogD + uwFogBase * fogL * (1.0 + uUnderwaterParams.z * volumetric);
                float facing = max(-viewDir.z, 0.12);
                float uwOpacity = clamp(1.0 - exp(-kd * 0.6 / facing), 0.45, 0.97);
                if (uUnderwaterParams.w > 0.001) {
                    float snellWeight = clamp(uUnderwaterParams.w, 0.0, 1.0);
                    float upCos = clamp(-viewDir.z, 0.0, 1.0);
                    float snellWindow = smoothstep(0.58, 0.74, upCos);
                    float depthTrans = exp(-e0 * kd * 0.12) * fogD;
                    vec3 skyTransmit = uwZenith * depthTrans;
                    vec3 tirColor = uwColor * 0.68 + uwFogBase * 0.18;
                    vec3 snellColor = mix(tirColor, mix(uwColor, skyTransmit, 0.55), snellWindow);
                    uwColor = mix(uwColor, snellColor, snellWeight);
                    uwOpacity = mix(uwOpacity, mix(min(uwOpacity + 0.18, 0.98), max(uwOpacity * 0.72, 0.28), snellWindow), snellWeight);
                }
                if (uUnderwaterOptics.x > 0.001) {
                    float meniscus = clamp(uUnderwaterOptics.x, 0.0, 1.0);
                    float rimBase = clamp(1.0 - abs(viewDir.z), 0.0, 1.0);
                    float rim = rimBase * rimBase * rimBase;
                    uwColor += (uwZenith * 0.25 + uwFogBase * 0.35) * rim * meniscus;
                    uwOpacity = mix(uwOpacity, max(uwOpacity * 0.82, 0.38), meniscus * 0.5);
                }
                waterCol = uwColor;
                alpha = uwOpacity;
                """,
                "                        ",
            )
        val waterColorBody =
            if (isEs3) {
                indentBlock(
                    """
                    vec3 skyLin = (uLinearOutput > 0.5) ? max(uSkyColor, vec3(0.0)) : srgbToLinear(uSkyColor);
                    vec3 sunLin = (uLinearOutput > 0.5) ? max(uSunColor, vec3(0.0)) : srgbToLinear(uSunColor);
                    vec3 reflDir = reflect(-viewDir, nRefl);
                    float skyElev = clamp(reflDir.z, 0.0, 1.0);
                    float sunShadow = sampleShadowPcf(vWorldPos, vec3(0.0, 0.0, 1.0), max(lDir.z, 0.0));
                    float sunHalo = pow(max(dot(reflDir, lDir), 0.0), 24.0) * 0.35 * sunShadow;
                    vec3 analyticSky = mix(skyLin, zenithLin, pow(skyElev, 0.55)) + sunLin * sunHalo;

                    highp vec2 screenUv = clamp(gl_FragCoord.xy * uViewportNearFar.xy, vec2(0.002), vec2(0.998));
                    vec3 reflCol = analyticSky;
                    if (uWaterPassFlags.z > 0.5) {
                        highp vec4 planarClip = uPlanarReflectionMatrix * vec4(vWorldPos, 1.0);
                        if (planarClip.w > 0.0) {
                            highp vec2 planarNdc = planarClip.xy / planarClip.w;
                            highp vec2 planarBaseUv = planarNdc * 0.5 + vec2(0.5);
                            if (planarBaseUv.x >= 0.0 && planarBaseUv.x <= 1.0 && planarBaseUv.y >= 0.0 && planarBaseUv.y <= 1.0) {
                                vec2 reflUv = clamp(planarBaseUv + (mat3(uViewMatrix) * vec3(nRefl.xy, 0.0)).xy * 0.038, vec2(0.002), vec2(0.998));
                                float planarLod = clamp(uPlanarReflectionParams.x, 0.0, 1.0) * max(uPlanarReflectionParams.y, 0.0);
                                vec3 planarRaw = textureLod(uPlanarReflectionMap, reflUv, planarLod).rgb;
                                vec3 planarLin = (uLinearOutput > 0.5) ? max(planarRaw, vec3(0.0)) : srgbToLinear(planarRaw);
                                float edgeDist = min(min(planarBaseUv.x, 1.0 - planarBaseUv.x), min(planarBaseUv.y, 1.0 - planarBaseUv.y));
                                float edgeFade = smoothstep(0.0, 0.06, edgeDist);
                                reflCol = mix(analyticSky, planarLin, edgeFade);
                            }
                        }
                    }
                    float terrainShoreFade = 1.0;
                    if (uUseTerrainHeight > 0.5 && vWorldPos.x >= 0.0 && vWorldPos.x <= 256.0 && vWorldPos.y >= 0.0 && vWorldPos.y <= 256.0) {
                        float terrainZ = uTerrainHeightRange.x + texture(uTerrainHeightMap, vWorldPos.xy * (1.0 / 256.0)).r * uTerrainHeightRange.y;
                        terrainShoreFade = smoothstep(0.0, 1.6, max(uWaterHeight - terrainZ, 0.0));
                    }

                    float shoreFade = terrainShoreFade;
                    float shoreFoam = 0.0;
                    if (uWaterPassFlags.x > 0.5) {
                        vec3 worldOffset = vec3(n.xy, 0.0);
                        if (uRefractionParams.w > 0.001) {
                            vec3 refr = refract(-viewDir, n, uRefractionParams.w);
                            if (dot(refr, refr) > 0.0001) worldOffset = refr + viewDir;
                        }
                        vec2 offsetDir = (mat3(uViewMatrix) * worldOffset).xy;
                        float refractOff = uRefractionParams.x;
                        float refractDisp = uRefractionParams.z;
                        float columnDepth = max(uRefractionParams.y, 0.05);
                        highp float waterDepth = gl_FragCoord.z;
                        highp float baseSceneDepth = 1.0;
                        highp float waterViewZ = linearizeWaterDepth(waterDepth);
                        if (uWaterPassFlags.y > 0.5) {
                            baseSceneDepth = texture(uRefractionDepthMap, screenUv).r;
                            highp float baseSceneViewZ = linearizeWaterDepth(baseSceneDepth);
                            float baseColumnDepth = clamp(baseSceneViewZ - waterViewZ, 0.0, 100.0);
                            refractOff *= smoothstep(0.0, 0.85, baseColumnDepth);
                        }
                        vec2 uvR = clamp(screenUv + offsetDir * (refractOff * (1.0 + refractDisp)), vec2(0.002), vec2(0.998));
                        vec2 uvG = clamp(screenUv + offsetDir * refractOff, vec2(0.002), vec2(0.998));
                        vec2 uvB = clamp(screenUv + offsetDir * (refractOff * (1.0 - refractDisp)), vec2(0.002), vec2(0.998));
                        if (uWaterPassFlags.y > 0.5) {
                            highp float depthR = texture(uRefractionDepthMap, uvR).r;
                            highp float depthG = texture(uRefractionDepthMap, uvG).r;
                            highp float depthB = texture(uRefractionDepthMap, uvB).r;
                            if (depthR < waterDepth) uvR = screenUv;
                            if (depthG < waterDepth) {
                                uvG = screenUv;
                                depthG = baseSceneDepth;
                            }
                            if (depthB < waterDepth) uvB = screenUv;
                            highp float sceneViewZ = linearizeWaterDepth(depthG);
                            columnDepth = clamp(sceneViewZ - waterViewZ, 0.0, 100.0);
                            shoreFade = smoothstep(0.0, 0.75, columnDepth);
                            float foamDepthBand = 1.0 - smoothstep(0.02, max(uPlanarReflectionParams.z, 0.05), columnDepth);
                            if (foamDepthBand > 0.001 && uPlanarReflectionParams.w > 0.001) {
                                float foamTime = waveTime * 0.5;
                                vec2 fUv1 = vWorldPos.xy * 1.15 + uWaveDirs.xy * foamTime * 0.35 + n.xy * 1.4;
                                vec2 fUv2 = vWorldPos.xy * 2.45 - uWaveDirs.zw * foamTime * 0.48 - n.xy * 0.9;
                                float ripple1 = sin(fUv1.x * 3.1 + sin(fUv1.y * 2.7)) * 0.5 + 0.5;
                                float ripple2 = sin(fUv2.y * 4.3 + cos(fUv2.x * 3.7)) * 0.5 + 0.5;
                                float crestMask = smoothstep(0.32, 0.82, ripple1 * 0.6 + ripple2 * 0.4);
                                float slopeBoost = clamp(length(n.xy) * 2.5 + length(wakeSlope) * 6.0, 0.0, 1.0);
                                float lapBand = smoothstep(0.0, 0.14, columnDepth);
                                shoreFoam = foamDepthBand * lapBand * clamp(crestMask * 0.75 + slopeBoost * 0.45, 0.0, 1.0) * uPlanarReflectionParams.w;
                            }
                        }
                        vec3 sampledRaw;
                        sampledRaw.r = texture(uRefractionColorMap, uvR).r;
                        sampledRaw.g = texture(uRefractionColorMap, uvG).g;
                        sampledRaw.b = texture(uRefractionColorMap, uvB).b;
                        vec3 sampledLin = (uLinearOutput > 0.5) ? max(sampledRaw, vec3(0.0)) : srgbToLinear(sampledRaw);
                        float refractFog = clamp(1.0 - exp(-max(uFogDensity, 0.15) * 0.6 * columnDepth), 0.0, 0.96);
                        vec3 refracted = mix(sampledLin, fogLin, refractFog);
                        if (uWaterPassFlags.w > 0.001) {
                            float caustic = pow(clamp((1.0 - abs(n.z)) * 4.0, 0.0, 1.0), 2.0);
                            refracted *= 1.0 + uWaterPassFlags.w * 0.1 * caustic;
                        }
                        vec3 foamTint = clamp(uUnderwaterOptics.yzw + uLightColor * 0.85, vec3(0.0), vec3(1.5));
                        vec3 waterSurface = mix(refracted, reflCol, fresnel * shoreFade);
                        waterSurface = mix(waterSurface, foamTint, clamp(shoreFoam, 0.0, 0.85));
                        waterCol = waterSurface + uLightColor * (spec * shoreFade * sunShadow);
                        alpha = max(shoreFade, clamp(shoreFoam, 0.0, 0.85));
                    } else {
                        waterCol = mix(fogLin, reflCol, fresnel) + uLightColor * (spec * sunShadow);
                        alpha = clamp(0.62 + fresnel * 0.34, 0.55, 0.94) * shoreFade;
                    }
                    highp float dist = distanceToCamera;
                    float fog = clamp(1.0 - exp(-dist * max(uFogDensity * 0.004, 0.0015)), 0.0, 0.85);
                    waterCol = mix(waterCol, skyLin, fog);
                    """,
                    "                        ",
                )
            } else {
                indentBlock(
                    """
                    vec3 reflDir = reflect(-viewDir, nRefl);
                    float skyElev = clamp(reflDir.z, 0.0, 1.0);
                    float sunHalo = pow(max(dot(reflDir, lDir), 0.0), 20.0) * 0.30;
                    vec3 analyticSky = mix(uSkyColor, uZenithColor, pow(skyElev, 0.55)) + uSunColor * sunHalo;
                    float shoreFade = 1.0;
                    if (uUseTerrainHeight > 0.5 && vWorldPos.x >= 0.0 && vWorldPos.x <= 256.0 && vWorldPos.y >= 0.0 && vWorldPos.y <= 256.0) {
                        float terrainZ = uTerrainHeightRange.x + texture2D(uTerrainHeightMap, vWorldPos.xy * (1.0 / 256.0)).r * uTerrainHeightRange.y;
                        shoreFade = smoothstep(0.0, 1.6, max(uWaterHeight - terrainZ, 0.0));
                    }
                    waterCol = mix(uFogColor, analyticSky, fresnel) + uLightColor * (spec * shoreFade);
                    float dist = distanceToCamera;
                    float fog = clamp(1.0 - exp(-dist * max(uFogDensity * 0.004, 0.0015)), 0.0, 0.85);
                    waterCol = mix(waterCol, uSkyColor, fog);
                    alpha = clamp(0.62 + fresnel * 0.34, 0.55, 0.94) * shoreFade;
                    """,
                    "                        ",
                )
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                ${d.vertPrecisionPreamble("                ")}
                ${d.attr} vec3 aPosition;
                ${d.attr} vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform ${d.highp} vec3 uCameraPos;
                uniform ${d.highp} float uTime;
                uniform vec4 uWaterWaveParams;
                uniform vec4 uWaveFrequency;
                uniform vec4 uWavePhase;
                uniform vec4 uWaveAmplitude;
                uniform vec4 uWaveDirection01;
                uniform vec4 uWaveDirection23;
                ${d.vOut} ${d.highp} vec3 vWorldPos;
                ${d.vOut} vec2 vWaveSlope;
                ${d.vOut} vec2 vUv;
                const float WATER_GRID_SNAP_STEP = 8.0;
                const float WATER_GRID_RADIUS = 1536.0;
                const float WATER_BOUNDS_MIN = 128.0 - 1536.0;
                const float WATER_BOUNDS_MAX = 128.0 + 1536.0;
                const float WATER_SWELL_FREQ_SCALE = 0.05;
                const float WATER_ATTEN_START = 64.0;
                const float WATER_ATTEN_END = 256.0;
                float mapWaterGridAxis(float localCoord, float origin) {
                    if (localCoord < -WATER_ATTEN_END) {
                        float t = (localCoord + WATER_GRID_RADIUS) / (WATER_GRID_RADIUS - WATER_ATTEN_END);
                        return mix(WATER_BOUNDS_MIN, origin - WATER_ATTEN_END, t);
                    }
                    if (localCoord > WATER_ATTEN_END) {
                        float t = (localCoord - WATER_ATTEN_END) / (WATER_GRID_RADIUS - WATER_ATTEN_END);
                        return mix(origin + WATER_ATTEN_END, WATER_BOUNDS_MAX, t);
                    }
                    return localCoord + origin;
                }
                vec3 computeWaterVertexWorldPosition(vec2 localPos, float baseZ) {
                    vec2 camXY = uCameraPos.xy;
                    vec2 worldXY = localPos;
                    if (uWaterWaveParams.x > 0.5) {
                        vec2 snappedOrigin = floor(camXY / WATER_GRID_SNAP_STEP + 0.5) * WATER_GRID_SNAP_STEP;
                        float outerMargin = WATER_ATTEN_END + WATER_GRID_SNAP_STEP;
                        snappedOrigin = clamp(snappedOrigin, vec2(WATER_BOUNDS_MIN + outerMargin), vec2(WATER_BOUNDS_MAX - outerMargin));
                        worldXY = vec2(mapWaterGridAxis(localPos.x, snappedOrigin.x), mapWaterGridAxis(localPos.y, snappedOrigin.y));
                    }
                    float z = baseZ;
                    float dispScale = uWaterWaveParams.y;
                    if (dispScale > 0.0001) {
                        float distFromCam = length(worldXY - camXY);
                        float atten = 1.0 - smoothstep(WATER_ATTEN_START, WATER_ATTEN_END, distFromCam);
                        if (atten > 0.0001) {
                            vec4 frequency = uWaveFrequency * WATER_SWELL_FREQ_SCALE;
                            vec4 phase = uWavePhase;
                            vec4 amplitude = uWaveAmplitude;
                            float t = uTime * uWaterWaveParams.z;
                            float h = 0.0;
                            h += amplitude.x * sin(dot(uWaveDirection01.xy, worldXY) * frequency.x + t * phase.x);
                            h += amplitude.y * sin(dot(uWaveDirection01.zw, worldXY) * frequency.y + t * phase.y);
                            h += amplitude.z * sin(dot(uWaveDirection23.xy, worldXY) * frequency.z + t * phase.z);
                            h += amplitude.w * sin(dot(uWaveDirection23.zw, worldXY) * frequency.w + t * phase.w);
                            z += h * dispScale * atten;
                        }
                    }
                    return vec3(worldXY, z);
                }
                vec2 computeWaterWaveSlope(vec2 worldXY) {
                    float dispScale = uWaterWaveParams.y;
                    if (dispScale <= 0.0001) return vec2(0.0);
                    float distFromCam = length(worldXY - uCameraPos.xy);
                    float atten = 1.0 - smoothstep(WATER_ATTEN_START, WATER_ATTEN_END, distFromCam);
                    if (atten <= 0.0001) return vec2(0.0);
                    vec4 frequency = uWaveFrequency * WATER_SWELL_FREQ_SCALE;
                    vec4 phase = uWavePhase;
                    vec4 amplitude = uWaveAmplitude;
                    float t = uTime * uWaterWaveParams.z;
                    vec2 grad = vec2(0.0);
                    grad += uWaveDirection01.xy * (amplitude.x * frequency.x * cos(dot(uWaveDirection01.xy, worldXY) * frequency.x + t * phase.x));
                    grad += uWaveDirection01.zw * (amplitude.y * frequency.y * cos(dot(uWaveDirection01.zw, worldXY) * frequency.y + t * phase.y));
                    grad += uWaveDirection23.xy * (amplitude.z * frequency.z * cos(dot(uWaveDirection23.xy, worldXY) * frequency.z + t * phase.z));
                    grad += uWaveDirection23.zw * (amplitude.w * frequency.w * cos(dot(uWaveDirection23.zw, worldXY) * frequency.w + t * phase.w));
                    return grad * (dispScale * atten);
                }
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vec2 waveSlope = vec2(0.0);
                    if (uWaterWaveParams.x > 0.5 || uWaterWaveParams.y > 0.0001) {
                        wp.xyz = computeWaterVertexWorldPosition(wp.xy, wp.z);
                        waveSlope = computeWaterWaveSlope(wp.xy);
                    }
                    vWorldPos = wp.xyz;
                    vWaveSlope = waveSlope;
                    vUv = aUv;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                ${d.vIn} vec2 vWaveSlope;
                ${d.vIn} vec2 vUv;
                uniform sampler2D uNormalMap;
                uniform float uUseNormalMap;
                uniform float uNormalMapFlipY;
                uniform sampler2D uTerrainHeightMap;
                uniform float uUseTerrainHeight;
                uniform vec2 uTerrainHeightRange;
                uniform sampler2D uRippleMap;
                uniform ${d.highp} vec4 uRippleBounds;
                uniform float uUseRippleMap;
                uniform ${d.highp} float uTime;
                uniform ${d.highp} vec3 uCameraPos;
                uniform float uWaterHeight;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform vec3 uSkyColor;
                uniform vec3 uZenithColor;
                uniform vec3 uSunColor;
                uniform vec3 uLightDir;
                uniform vec3 uLightColor;
                uniform vec2 uFresnelParams;
                uniform vec4 uWaveDirs;
                uniform float uDynamicWaves;
                uniform vec3 uWaveletNormalScale;
                uniform float uTurbulence;
                uniform vec4 uUnderwaterParams;
                uniform vec4 uUnderwaterOptics;
                uniform float uDisplacerCount;
                uniform ${d.highp} vec4 uDisplacerRect0;
                uniform ${d.highp} vec4 uDisplacerRect1;
                uniform ${d.highp} vec4 uDisplacerRect2;
                uniform ${d.highp} vec4 uDisplacerRect3;
                uniform vec4 uDisplacerWakes;
                $es3UniformDecls
                ${d.outDecl}
                $displacerHelper
                $waterColorHelpers
                void main() {
                    vec2 wakeSlope = vec2(0.0);
                    if (uDisplacerCount > 0.5) {
                        if (displacerCut(vWorldPos.xy, uDisplacerRect0, uDisplacerWakes.x, uTime, wakeSlope)) discard;
                        if (uDisplacerCount > 1.5 && displacerCut(vWorldPos.xy, uDisplacerRect1, uDisplacerWakes.y, uTime, wakeSlope)) discard;
                        if (uDisplacerCount > 2.5 && displacerCut(vWorldPos.xy, uDisplacerRect2, uDisplacerWakes.z, uTime, wakeSlope)) discard;
                        if (uDisplacerCount > 3.5 && displacerCut(vWorldPos.xy, uDisplacerRect3, uDisplacerWakes.w, uTime, wakeSlope)) discard;
                    }
                    ${d.highp} vec3 toCamera = uCameraPos - vWorldPos;
                    ${d.highp} float distanceToCamera = length(toCamera);
                    vec3 viewDir = toCamera / max(distanceToCamera, 0.0001);
                    vec3 lDir = normalize(uLightDir);
                    $es3ColorPrelude
                    vec3 waterCol;
                    float alpha;
                    if (uUnderwaterParams.x > 0.5) {
                        $underwaterBody
                    } else {
                        ${d.highp} float waveTime = uTime * uDynamicWaves;
                        ${d.highp} vec2 p = vWorldPos.xy * 0.085;
                        ${d.highp} vec2 uv1 = p + uWaveDirs.xy * (waveTime * 0.08);
                        ${d.highp} vec2 uv2 = p * 1.45 + uWaveDirs.zw * (waveTime * 0.06);
                        vec3 n;
                        if (uUseNormalMap > 0.5) {
                            ${d.highp} vec2 nuv1 = vec2(uv1.x, mix(uv1.y, 1.0 - uv1.y, uNormalMapFlipY));
                            ${d.highp} vec2 nuv2 = vec2(uv2.x, mix(uv2.y, 1.0 - uv2.y, uNormalMapFlipY));
                            vec3 n1 = ${d.texFn}(uNormalMap, nuv1).xyz * 2.0 - 1.0;
                            vec3 n2 = ${d.texFn}(uNormalMap, nuv2).xyz * 2.0 - 1.0;
                            n = normalize(vec3((n1.xy + n2.xy * (1.0 + uTurbulence)) * 0.35, 1.0));
                        } else {
                            $proceduralWaves
                        }
                        if (uUseRippleMap > 0.5) {
                            ${d.highp} vec2 rippleUv = (vWorldPos.xy - uRippleBounds.xy) * uRippleBounds.z + vec2(0.5);
                            if (rippleUv.x > 0.01 && rippleUv.x < 0.99 && rippleUv.y > 0.01 && rippleUv.y < 0.99) {
                                vec2 localSlope = ${d.texFn}(uRippleMap, rippleUv).rg * 2.0 - 1.0;
                                float edgeDist = length(rippleUv - vec2(0.5));
                                float edgeFade = smoothstep(0.5, 0.34, edgeDist);
                                n = normalize(vec3(n.xy - localSlope * (uRippleBounds.w * edgeFade), n.z));
                            }
                        }
                        if (uDisplacerCount > 0.5) {
                            n = normalize(vec3(n.xy + wakeSlope, n.z));
                        }
                        n = normalize(vec3(n.xy - vWaveSlope, n.z));
                        vec3 nRefl = normalize(n * max(uWaveletNormalScale, vec3(0.0001)));
                        float ndv = clamp(abs(dot(n, viewDir)), 0.0, 1.0);
                        float fresnel = clamp(uFresnelParams.y + uFresnelParams.x * pow(1.0 - ndv, 4.0), 0.06, 0.95);
                        vec3 halfVec = normalize(lDir + viewDir);
                        $specExpr
                        $waterColorBody
                    }
                    $es3OutputConvert
                    ${d.outAssign} = vec4(waterCol, alpha);
                }
            """.trimIndent(),
        )
    }
}
