package app.linkpoint.viewer.world.gles

/**
 * Full-screen post-processing shader builder for [GlesShaderProgramId.POST_BLOOM],
 * covering Dual-Kawase bloom, lens flare, depth-only ES 3.0 SSAO + bilateral blur,
 * screen-space reflections (SSR), depth-aware depth of field, adaptive exposure,
 * GL_RGBA8 SDR fallback decoding, vignette, and cinematic grading.
 */
internal fun buildGlesPostBloomShader(isEs3: Boolean): GlesShaderPair {
    val d = GlesShaderCatalog.GlslDialect(isEs3)
    return GlesShaderPair(
        glslVersionLabel = d.label,
        vertexSource =
        """
            ${d.header}
            precision highp float;
            ${d.attr} vec2 aPosition;
            ${d.attr} vec2 aUv;
            ${d.vOut} vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
        """.trimIndent(),
        fragmentSource =
        """
            ${d.header}
            ${d.fragPrecisionPreamble("            ")}
            ${d.vIn} vec2 vUv;
            uniform sampler2D uSceneTex;
            uniform sampler2D uBloomTex;
            uniform ${d.highp} sampler2D uDepthTex;
            uniform sampler2D uDofTex;
            uniform sampler2D uFlareTex;
            uniform sampler2D uSsaoTex;
            uniform sampler2D uSsrTex;
            uniform sampler2D uMaterialMaskTex;
            uniform vec2 uTexelSize;
            uniform int uPassMode;
            uniform float uBloomThreshold;
            uniform float uBloomStrength;
            uniform float uBloomLensFlare;
            uniform float uHdrInput;
            uniform float uExposure;
            uniform int uToneMapper;
            uniform float uGradeExposureEv;
            uniform float uAdaptiveExposureEv;
            uniform float uContrast;
            uniform float uSaturation;
            uniform vec2 uWhiteBalance;
            uniform vec4 uShadowsBalance;
            uniform vec4 uMidtonesBalance;
            uniform vec4 uHighlightsBalance;
            uniform vec4 uThreeWayRanges;
            uniform vec4 uVignetteParams;
            uniform float uDofEnabled;
            uniform ${d.highp} float uDofFocusDistance;
            uniform float uDofCocScale;
            uniform ${d.highp} vec2 uCameraNearFar;
            uniform ${d.highp} vec2 uProjScale;
            uniform float uSsaoEnabled;
            uniform vec4 uSsaoParams;
            uniform float uSsrEnabled;
            uniform float uSsrStrength;
            uniform float uSsrHdrTarget;
            uniform vec4 uSplitWipeParams;
            uniform int uRefToneMapper;
            uniform float uRefGradeExposureEv;
            uniform float uRefContrast;
            uniform float uRefSaturation;
            uniform vec2 uRefWhiteBalance;
            uniform vec4 uRefShadowsBalance;
            uniform vec4 uRefMidtonesBalance;
            uniform vec4 uRefHighlightsBalance;
            uniform vec4 uRefThreeWayRanges;
            uniform vec4 uRefVignetteParams;
            uniform float uVisionSphereEnabled;
            uniform ${d.highp} vec4 uVisionSphereParams;
            uniform vec4 uVisionSphereTintMode;
            uniform ${d.highp} vec3 uVisionSphereOriginView;
            ${d.outDecl}

            ${GlesShaderCatalog.acesFilmSnippet("            ")}

            ${GlesShaderCatalog.srgbToLinearSnippet("            ")}

            ${GlesShaderCatalog.linearToSrgbSnippet("            ")}

            vec3 decodeSceneInput(vec3 c) {
                return (uHdrInput > 0.5) ? max(c, vec3(0.0)) : srgbToLinear(clamp(c, 0.0, 1.0));
            }

            vec3 sampleShadedScene(vec2 uv) {
                vec3 sceneCol = decodeSceneInput(${d.texFn}(uSceneTex, uv).rgb);
                if (uSsaoEnabled > 0.5) {
                    float ao = ${d.texFn}(uSsaoTex, uv).r;
                    sceneCol *= ao;
                }
                if (uSsrEnabled > 0.5) {
                    vec4 ssr = ${d.texFn}(uSsrTex, uv);
                    float ssrAlpha = clamp(ssr.a, 0.0, 0.45);
                    if (uSsrHdrTarget > 0.5) {
                        sceneCol = sceneCol * (1.0 - ssrAlpha) + ssr.rgb;
                    } else if (ssr.a > 1e-4) {
                        vec3 ssrEncoded = clamp(ssr.rgb / max(ssr.a, 1e-4), 0.0, 0.992);
                        vec3 ssrSq = ssrEncoded * ssrEncoded;
                        vec3 ssrLinear = ssrSq / max(vec3(1.0) - ssrSq, vec3(1e-4));
                        sceneCol = mix(sceneCol, ssrLinear, ssrAlpha);
                    }
                }
                return sceneCol;
            }

            float karisWeight(vec3 c) {
                float luma = max(dot(c, vec3(0.2126, 0.7152, 0.0722)), 0.0);
                return 1.0 / (1.0 + luma);
            }

            vec3 filmicCurve(vec3 x) {
                vec3 a = x * (0.15 * x + 0.05) + 0.004;
                vec3 b = x * (0.15 * x + 0.50) + 0.06;
                vec3 raw = (a / max(b, vec3(0.0001))) - (0.02 / 0.30);
                float w = ((11.2 * (0.15 * 11.2 + 0.05) + 0.004) / (11.2 * (0.15 * 11.2 + 0.50) + 0.06)) - (0.02 / 0.30);
                return clamp(raw / max(w, 0.0001), 0.0, 1.0);
            }

            vec3 neutralTone(vec3 x) {
                vec3 safeX = max(x, vec3(0.0));
                return clamp(safeX / (vec3(1.0) + safeX * 0.65) * 1.18, 0.0, 1.0);
            }

            ${d.highp} vec3 agxTone(${d.highp} vec3 val, int look) {
                ${d.highp} mat3 agxInset = mat3(
                    0.842479062253094, 0.0423282422610123, 0.0423756549057051,
                    0.0784335999999992, 0.878468636469772, 0.0784336,
                    0.0792237451477643, 0.0791661274605434, 0.879142973793104
                );
                ${d.highp} mat3 agxOutset = mat3(
                    1.19687900512017, -0.0528968517574562, -0.0529716355144438,
                    -0.0980208811401368, 1.15190312990417, -0.0980434501171241,
                    -0.0990297440797205, -0.0989611768448433, 1.15107367264116
                );
                ${d.highp} float minEv = -12.47393;
                ${d.highp} float maxEv = 4.026069;
                ${d.highp} vec3 v = max(agxInset * max(val, vec3(0.0)), vec3(1e-4));
                v = clamp(log2(v), minEv, maxEv);
                v = (v - minEv) / (maxEv - minEv);
                ${d.highp} vec3 x2 = v * v;
                ${d.highp} vec3 x4 = x2 * x2;
                v = 15.5 * x4 * x2
                    - 40.14 * x4 * v
                    + 31.96 * x4
                    - 6.868 * x2 * v
                    + 0.4298 * x2
                    + 0.1191 * v
                    - 0.00232;
                if (look == 1) {
                    ${d.highp} vec3 lw = vec3(0.2126, 0.7152, 0.0722);
                    v = pow(max(v, vec3(0.0)), vec3(1.35));
                    ${d.highp} float luma = dot(v, lw);
                    v = vec3(luma) + 1.4 * (v - vec3(luma));
                } else if (look == 2) {
                    ${d.highp} vec3 lw = vec3(0.2126, 0.7152, 0.0722);
                    v = pow(max(v * vec3(1.0, 0.9, 0.5), vec3(0.0)), vec3(0.8));
                    ${d.highp} float luma = dot(v, lw);
                    v = vec3(luma) + 0.8 * (v - vec3(luma));
                }
                v = clamp(agxOutset * v, 0.0, 1.0);
                return pow(v, vec3(2.2));
            }

            vec3 pbrNeutralTone(vec3 color) {
                vec3 c = max(color, vec3(0.0));
                float startCompression = 0.8 - 0.04;
                float desaturation = 0.15;
                float x = min(c.r, min(c.g, c.b));
                float offset = x < 0.08 ? x - 6.25 * x * x : 0.04;
                c -= offset;
                float peak = max(c.r, max(c.g, c.b));
                if (peak < startCompression) return clamp(c, 0.0, 1.0);
                float d = 1.0 - startCompression;
                float newPeak = 1.0 - d * d / (peak + d - startCompression);
                c *= newPeak / peak;
                float g = 1.0 - 1.0 / (desaturation * (peak - newPeak) + 1.0);
                return clamp(mix(c, vec3(newPeak), g), 0.0, 1.0);
            }

            vec3 applyToneMap(vec3 x, int curve) {
                if (curve == 1) return acesFilm(x);
                if (curve == 2) return filmicCurve(x);
                if (curve == 3) return clamp(x, 0.0, 1.0);
                if (curve == 4) return agxTone(x, 0);
                if (curve == 5) return agxTone(x, 1);
                if (curve == 6) return agxTone(x, 2);
                if (curve == 7) return pbrNeutralTone(x);
                return neutralTone(x);
            }

            ${d.highp} float linearizeDepth(${d.highp} float rawDepth) {
                ${d.highp} float zNdc = rawDepth * 2.0 - 1.0;
                ${d.highp} float n = uCameraNearFar.x;
                ${d.highp} float f = uCameraNearFar.y;
                return (2.0 * n * f) / max(f + n - zNdc * (f - n), 0.001);
            }

            ${d.highp} vec3 reconstructViewPos(vec2 uv, ${d.highp} float linearD) {
                ${d.highp} vec2 ndc = uv * 2.0 - 1.0;
                return vec3(ndc * uProjScale * linearD, -linearD);
            }

            ${d.highp} vec3 reconstructViewNormal(vec2 uv, ${d.highp} vec3 centerPos, vec2 texel) {
                vec2 uvR = clamp(uv + vec2(texel.x, 0.0), vec2(0.001), vec2(0.999));
                vec2 uvL = clamp(uv - vec2(texel.x, 0.0), vec2(0.001), vec2(0.999));
                vec2 uvU = clamp(uv + vec2(0.0, texel.y), vec2(0.001), vec2(0.999));
                vec2 uvD = clamp(uv - vec2(0.0, texel.y), vec2(0.001), vec2(0.999));
                ${d.highp} vec3 posR = reconstructViewPos(uvR, linearizeDepth(${d.texFn}(uDepthTex, uvR).r));
                ${d.highp} vec3 posL = reconstructViewPos(uvL, linearizeDepth(${d.texFn}(uDepthTex, uvL).r));
                ${d.highp} vec3 posU = reconstructViewPos(uvU, linearizeDepth(${d.texFn}(uDepthTex, uvU).r));
                ${d.highp} vec3 posD = reconstructViewPos(uvD, linearizeDepth(${d.texFn}(uDepthTex, uvD).r));
                ${d.highp} vec3 dPdx = abs(posR.z - centerPos.z) < abs(centerPos.z - posL.z) ? (posR - centerPos) : (centerPos - posL);
                ${d.highp} vec3 dPdy = abs(posU.z - centerPos.z) < abs(centerPos.z - posD.z) ? (posU - centerPos) : (centerPos - posD);
                ${d.highp} vec3 n = cross(dPdx, dPdy);
                ${d.highp} float lenSq = dot(n, n);
                return lenSq > 1e-8 ? (n * inversesqrt(lenSq)) : vec3(0.0, 0.0, 1.0);
            }

            ${d.highp} float computeSignedCocFromLinearDepth(${d.highp} float linearD) {
                ${d.highp} float distDelta = abs(linearD - uDofFocusDistance);
                ${d.highp} float signDir = (linearD < uDofFocusDistance) ? -1.0 : 1.0;
                return signDir * clamp((distDelta / max(uDofFocusDistance, 0.5)) * uDofCocScale, 0.0, 1.0);
            }

            ${d.highp} float computeSignedCoc(vec2 uv) {
                ${d.highp} float rawDepth = ${d.texFn}(uDepthTex, uv).r;
                return computeSignedCocFromLinearDepth(linearizeDepth(rawDepth));
            }

            float computeCoc(vec2 uv) {
                return abs(computeSignedCoc(uv));
            }

            float dofTapWeight(${d.highp} float centerDepth, float centerSignedCoc, ${d.highp} float tapDepth, float tapSignedCoc) {
                float centerCoc = abs(centerSignedCoc);
                float tapCoc = abs(tapSignedCoc);
                ${d.highp} float depthScale = max(centerDepth * 0.12, 0.35);
                float depthCompat = 1.0;
                if (tapDepth < centerDepth) {
                    float nearFactor = smoothstep(depthScale * 0.25, depthScale, centerDepth - tapDepth);
                    float blurCompat = smoothstep(0.04, max(centerCoc * 0.85, 0.12), tapCoc);
                    depthCompat = mix(1.0, blurCompat, nearFactor);
                } else {
                    float farFactor = smoothstep(depthScale * 0.25, depthScale, tapDepth - centerDepth);
                    float centerBlur = smoothstep(0.05, 0.25, centerCoc);
                    depthCompat = mix(1.0, centerBlur, farFactor);
                }
                float cocCompat = 1.0 / (1.0 + abs(tapCoc - centerCoc) * 4.0);
                return depthCompat * cocCompat;
            }

            vec3 sampleLensFlare(vec2 uv) {
                vec2 ghostVec = vec2(0.5) - uv;
                vec3 flare = vec3(0.0);
                vec2 uv1 = uv + ghostVec * 0.45;
                float w1 = pow(max(0.0, 1.0 - length(vec2(0.5) - uv1) * 1.414), 2.5);
                flare += ${d.texFn}(uFlareTex, clamp(uv1, vec2(0.001), vec2(0.999))).rgb * vec3(1.0, 0.86, 0.72) * (w1 * 0.55);

                vec2 uv2 = uv + ghostVec * 0.90;
                float w2 = pow(max(0.0, 1.0 - length(vec2(0.5) - uv2) * 1.414), 2.5);
                flare += ${d.texFn}(uFlareTex, clamp(uv2, vec2(0.001), vec2(0.999))).rgb * vec3(0.75, 0.92, 1.0) * (w2 * 0.45);

                vec2 uv3 = uv + ghostVec * 1.45;
                float w3 = pow(max(0.0, 1.0 - length(vec2(0.5) - uv3) * 1.414), 2.5);
                flare += ${d.texFn}(uFlareTex, clamp(uv3, vec2(0.001), vec2(0.999))).rgb * vec3(0.96, 0.78, 1.0) * (w3 * 0.32);

                float distToCenter = length(ghostVec);
                vec2 haloDir = ghostVec / max(distToCenter, 1e-4);
                vec2 haloUv = uv + haloDir * 0.32;
                float haloW = pow(max(0.0, 1.0 - abs(distToCenter - 0.32) * 3.8), 3.0);
                flare += ${d.texFn}(uFlareTex, clamp(haloUv, vec2(0.001), vec2(0.999))).rgb * vec3(0.88, 0.94, 1.0) * (haloW * 0.40);
                return flare;
            }

            vec3 applyCinematicGrade(vec3 hdr) {
                float effectiveBaseExposure = (uHdrInput > 0.5) ? uExposure : 1.0;
                vec3 col = max(hdr * effectiveBaseExposure * exp2(uGradeExposureEv + uAdaptiveExposureEv), vec3(0.0));
                float temp = uWhiteBalance.x * 0.22;
                float tint = uWhiteBalance.y * 0.18;
                col *= vec3(1.0 + temp + tint * 0.5, 1.0 - tint, 1.0 - temp + tint * 0.5);
                col = max(col, vec3(0.0));

                float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
                float sWeight = 1.0 - smoothstep(uThreeWayRanges.x, uThreeWayRanges.y, luma);
                float hWeight = smoothstep(uThreeWayRanges.z, uThreeWayRanges.w, luma);
                float mWeight = max(0.0, 1.0 - sWeight - hWeight);
                vec3 sCol = col * uShadowsBalance.rgb + vec3(uShadowsBalance.w * 0.18);
                vec3 mCol = col * uMidtonesBalance.rgb + vec3(uMidtonesBalance.w * 0.18);
                vec3 hCol = col * uHighlightsBalance.rgb + vec3(uHighlightsBalance.w * 0.18);
                col = max(sCol * sWeight + mCol * mWeight + hCol * hWeight, vec3(0.0));

                vec3 mapped = (uHdrInput > 0.5)
                    ? linearToSrgb(applyToneMap(col, uToneMapper))
                    : linearToSrgb(clamp(col, 0.0, 1.0));
                vec3 contrasted = clamp((mapped - vec3(0.5)) * uContrast + vec3(0.5), 0.0, 1.0);
                float outLuma = dot(contrasted, vec3(0.2126, 0.7152, 0.0722));
                return clamp(mix(vec3(outLuma), contrasted, uSaturation), 0.0, 1.0);
            }

            vec3 applyRefCinematicGrade(vec3 hdr) {
                float effectiveBaseExposure = (uHdrInput > 0.5) ? uExposure : 1.0;
                vec3 col = max(hdr * effectiveBaseExposure * exp2(uRefGradeExposureEv + uAdaptiveExposureEv), vec3(0.0));
                float temp = uRefWhiteBalance.x * 0.22;
                float tint = uRefWhiteBalance.y * 0.18;
                col *= vec3(1.0 + temp + tint * 0.5, 1.0 - tint, 1.0 - temp + tint * 0.5);
                col = max(col, vec3(0.0));

                float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
                float sWeight = 1.0 - smoothstep(uRefThreeWayRanges.x, uRefThreeWayRanges.y, luma);
                float hWeight = smoothstep(uRefThreeWayRanges.z, uRefThreeWayRanges.w, luma);
                float mWeight = max(0.0, 1.0 - sWeight - hWeight);
                vec3 sCol = col * uRefShadowsBalance.rgb + vec3(uRefShadowsBalance.w * 0.18);
                vec3 mCol = col * uRefMidtonesBalance.rgb + vec3(uRefMidtonesBalance.w * 0.18);
                vec3 hCol = col * uRefHighlightsBalance.rgb + vec3(uRefHighlightsBalance.w * 0.18);
                col = max(sCol * sWeight + mCol * mWeight + hCol * hWeight, vec3(0.0));

                vec3 mapped = (uHdrInput > 0.5)
                    ? linearToSrgb(applyToneMap(col, uRefToneMapper))
                    : linearToSrgb(clamp(col, 0.0, 1.0));
                vec3 contrasted = clamp((mapped - vec3(0.5)) * uRefContrast + vec3(0.5), 0.0, 1.0);
                float outLuma = dot(contrasted, vec3(0.2126, 0.7152, 0.0722));
                return clamp(mix(vec3(outLuma), contrasted, uRefSaturation), 0.0, 1.0);
            }

            vec3 applyVignetteParams(vec3 col, vec2 uv, vec4 params) {
                if (params.w <= 0.5) return col;
                vec2 p = abs(uv * 2.0 - vec2(1.0));
                float mid = clamp(params.x, 0.0, 1.0);
                float roundness = clamp(params.y, 0.0, 1.0);
                float feather = clamp(params.z, 0.05, 1.0);
                float exponent = mix(6.0, 2.0, roundness);
                float dist = pow(pow(max(p.x, 1e-4), exponent) + pow(max(p.y, 1e-4), exponent), 1.0 / exponent);
                float inner = max(mid * 1.25 - feather * 0.55, 0.0);
                float outer = max(inner + feather * 1.15, inner + 0.02);
                float vig = 1.0 - smoothstep(inner, outer, dist);
                return col * vig;
            }

            vec3 applyVignette(vec3 col, vec2 uv) {
                return applyVignetteParams(col, uv, uVignetteParams);
            }

            float fxaaLuma(vec3 rgb) {
                return dot(rgb, vec3(0.299, 0.587, 0.114));
            }

            vec3 applyVisionSphere(vec3 col, vec2 uv) {
                if (uVisionSphereEnabled <= 0.5) return col;
                ${d.highp} float rawDepth = ${d.texFn}(uDepthTex, uv).r;
                ${d.highp} float linearD = linearizeDepth(rawDepth);
                ${d.highp} vec3 viewPos = reconstructViewPos(uv, linearD);
                ${d.highp} float sphereDist = length(viewPos - uVisionSphereOriginView);
                ${d.highp} float dMin = max(uVisionSphereParams.x, 0.0);
                ${d.highp} float dMax = max(uVisionSphereParams.y, dMin);
                ${d.highp} float span = dMax - dMin;
                ${d.highp} float t = (span <= 1e-4)
                    ? ((sphereDist > dMin) ? 1.0 : 0.0)
                    : clamp((sphereDist - dMin) / span, 0.0, 1.0);
                float vMin = clamp(uVisionSphereParams.z, 0.0, 1.0);
                float vMax = clamp(uVisionSphereParams.w, 0.0, 1.0);
                float sphereAlpha = clamp(mix(vMin, vMax, t), 0.0, 1.0);
                vec3 tint = clamp(uVisionSphereTintMode.rgb, 0.0, 1.0);
                float sphereMode = uVisionSphereTintMode.w;
                if (sphereMode > 1.5) {
                    float hardAlpha = clamp(mix(vMin, vMax, smoothstep(0.35, 0.65, t)), 0.0, 1.0);
                    return mix(col, tint, hardAlpha);
                } else if (sphereMode > 0.5) {
                    float luma = dot(col, vec3(0.2126, 0.7152, 0.0722));
                    vec3 chromLuma = mix(col, vec3(luma), sphereAlpha);
                    return mix(chromLuma, tint, sphereAlpha);
                }
                return mix(col, tint, sphereAlpha);
            }

            void main() {
                if (uPassMode == 0) {
                    vec2 halfPixel = uTexelSize * 0.5;
                    vec3 c0 = decodeSceneInput(${d.texFn}(uSceneTex, vUv).rgb);
                    vec3 c1 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv - halfPixel, vec2(0.001), vec2(0.999))).rgb);
                    vec3 c2 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv + halfPixel, vec2(0.001), vec2(0.999))).rgb);
                    vec3 c3 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb);
                    vec3 c4 = decodeSceneInput(${d.texFn}(uSceneTex, clamp(vUv - vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb);
                    float w0 = karisWeight(c0) * 4.0;
                    float w1 = karisWeight(c1);
                    float w2 = karisWeight(c2);
                    float w3 = karisWeight(c3);
                    float w4 = karisWeight(c4);
                    vec3 c = (c0 * w0 + c1 * w1 + c2 * w2 + c3 * w3 + c4 * w4) / max(w0 + w1 + w2 + w3 + w4, 1e-4);
                    float luma = dot(c, vec3(0.2126, 0.7152, 0.0722));
                    float effThreshold = (uHdrInput > 0.5) ? uBloomThreshold : min(uBloomThreshold, 0.75);
                    float soft = clamp((luma - effThreshold * 0.72) / max(0.35, 1.0 - effThreshold * 0.5), 0.0, 1.0);
                    ${d.outAssign} = vec4(c * soft * soft, 1.0);
                } else if (uPassMode == 1) {
                    vec2 halfPixel = uTexelSize * 0.5;
                    vec3 sum = ${d.texFn}(uSceneTex, vUv).rgb * 4.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv - halfPixel, vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + halfPixel, vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv - vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb;
                    ${d.outAssign} = vec4(sum * 0.125, 1.0);
                } else if (uPassMode == 5) {
                    vec2 halfPixel = uTexelSize * 0.5;
                    vec3 sum = ${d.texFn}(uSceneTex, clamp(vUv + vec2(-halfPixel.x * 2.0, 0.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(-halfPixel.x, halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(0.0, halfPixel.y * 2.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x * 2.0, 0.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(0.0, -halfPixel.y * 2.0), vec2(0.001), vec2(0.999))).rgb;
                    sum += ${d.texFn}(uSceneTex, clamp(vUv + vec2(-halfPixel.x, -halfPixel.y), vec2(0.001), vec2(0.999))).rgb * 2.0;
                    ${d.outAssign} = vec4(sum * (0.65 / 12.0), 1.0);
                } else if (uPassMode == 3 || uPassMode == 4) {
                    ${d.highp} float centerDepth = linearizeDepth(${d.texFn}(uDepthTex, vUv).r);
                    float centerSignedCoc = computeSignedCocFromLinearDepth(centerDepth);
                    float centerCoc = abs(centerSignedCoc);
                    vec2 stepVec = uTexelSize * (0.65 + centerCoc * 2.6);
                    vec3 centerCol = (uPassMode == 3) ? sampleShadedScene(vUv) : ${d.texFn}(uSceneTex, vUv).rgb;
                    float totalWeight = 0.227027;
                    vec3 sum = centerCol * totalWeight;

                    vec2 uvP1 = clamp(vUv + stepVec * 1.3846, vec2(0.001), vec2(0.999));
                    ${d.highp} float depthP1 = linearizeDepth(${d.texFn}(uDepthTex, uvP1).r);
                    float wP1 = 0.316216 * dofTapWeight(centerDepth, centerSignedCoc, depthP1, computeSignedCocFromLinearDepth(depthP1));
                    vec3 tapP1 = (uPassMode == 3) ? sampleShadedScene(uvP1) : ${d.texFn}(uSceneTex, uvP1).rgb;
                    sum += tapP1 * wP1;
                    totalWeight += wP1;

                    vec2 uvM1 = clamp(vUv - stepVec * 1.3846, vec2(0.001), vec2(0.999));
                    ${d.highp} float depthM1 = linearizeDepth(${d.texFn}(uDepthTex, uvM1).r);
                    float wM1 = 0.316216 * dofTapWeight(centerDepth, centerSignedCoc, depthM1, computeSignedCocFromLinearDepth(depthM1));
                    vec3 tapM1 = (uPassMode == 3) ? sampleShadedScene(uvM1) : ${d.texFn}(uSceneTex, uvM1).rgb;
                    sum += tapM1 * wM1;
                    totalWeight += wM1;

                    vec2 uvP2 = clamp(vUv + stepVec * 3.2308, vec2(0.001), vec2(0.999));
                    ${d.highp} float depthP2 = linearizeDepth(${d.texFn}(uDepthTex, uvP2).r);
                    float wP2 = 0.070270 * dofTapWeight(centerDepth, centerSignedCoc, depthP2, computeSignedCocFromLinearDepth(depthP2));
                    vec3 tapP2 = (uPassMode == 3) ? sampleShadedScene(uvP2) : ${d.texFn}(uSceneTex, uvP2).rgb;
                    sum += tapP2 * wP2;
                    totalWeight += wP2;

                    vec2 uvM2 = clamp(vUv - stepVec * 3.2308, vec2(0.001), vec2(0.999));
                    ${d.highp} float depthM2 = linearizeDepth(${d.texFn}(uDepthTex, uvM2).r);
                    float wM2 = 0.070270 * dofTapWeight(centerDepth, centerSignedCoc, depthM2, computeSignedCocFromLinearDepth(depthM2));
                    vec3 tapM2 = (uPassMode == 3) ? sampleShadedScene(uvM2) : ${d.texFn}(uSceneTex, uvM2).rgb;
                    sum += tapM2 * wM2;
                    totalWeight += wM2;

                    ${d.outAssign} = vec4(sum / max(totalWeight, 1e-4), 1.0);
                } else if (uPassMode == 6) {
                    ${d.highp} float rawDepth = ${d.texFn}(uDepthTex, vUv).r;
                    if (rawDepth >= 0.9998 || uSsaoParams.x < 0.5) {
                        ${d.outAssign} = vec4(1.0);
                    } else {
                        ${d.highp} float linearD = linearizeDepth(rawDepth);
                        ${d.highp} vec3 centerPos = reconstructViewPos(vUv, linearD);
                        ${d.highp} vec3 viewNormal = reconstructViewNormal(vUv, centerPos, uTexelSize * 2.0);
                        ${d.highp} float radius = uSsaoParams.y;
                        ${d.highp} float bias = uSsaoParams.w;
                        ${d.highp} float sampleLimit = uSsaoParams.x;
                        ${d.highp} vec2 screenRadius = vec2(
                            radius / max(linearD * uProjScale.x * 2.0, 0.05),
                            radius / max(linearD * uProjScale.y * 2.0, 0.05)
                        );
                        screenRadius = clamp(screenRadius, uTexelSize * 2.0, vec2(0.08));
                        float noiseAngle = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715)))) * 6.2831853;
                        float occ = 0.0;
                        for (int i = 0; i < 12; i++) {
                            float fi = float(i);
                            if (fi >= sampleLimit) break;
                            float frac = (fi + 0.5) / max(sampleLimit, 1.0);
                            float angle = noiseAngle + fi * 2.3999632;
                            vec2 offsetUv = vUv + vec2(cos(angle), sin(angle)) * screenRadius * frac;
                            if (offsetUv.x <= 0.001 || offsetUv.x >= 0.999 || offsetUv.y <= 0.001 || offsetUv.y >= 0.999) {
                                continue;
                            }
                            ${d.highp} float sRaw = ${d.texFn}(uDepthTex, offsetUv).r;
                            if (sRaw >= 0.9998) continue;
                            ${d.highp} vec3 sPos = reconstructViewPos(offsetUv, linearizeDepth(sRaw));
                            ${d.highp} vec3 delta = sPos - centerPos;
                            ${d.highp} float dist = length(delta);
                            if (dist > 0.001) {
                                ${d.highp} float ndotd = dot(viewNormal, delta / dist);
                                ${d.highp} float rangeWeight = smoothstep(0.0, 1.0, radius / max(dist, 0.001));
                                occ += max(ndotd - bias, 0.0) * rangeWeight;
                            }
                        }
                        float distFade = 1.0 - smoothstep(uCameraNearFar.y * 0.45, uCameraNearFar.y * 0.85, linearD);
                        float ao = clamp(1.0 - (occ / max(sampleLimit, 1.0)) * uSsaoParams.z * 2.2 * distFade, 0.15, 1.0);
                        ${d.outAssign} = vec4(ao, ao, ao, 1.0);
                    }
                } else if (uPassMode == 7) {
                    ${d.highp} float centerRaw = ${d.texFn}(uDepthTex, vUv).r;
                    ${d.highp} float centerLinear = linearizeDepth(centerRaw);
                    float centerAo = ${d.texFn}(uSceneTex, vUv).r;
                    float totalAo = centerAo * 0.294118;
                    float totalWeight = 0.294118;
                    for (int i = -2; i <= 2; i++) {
                        if (i == 0) continue;
                        float fi = float(i);
                        vec2 sampleUv = clamp(vUv + uTexelSize * fi * 1.5, vec2(0.001), vec2(0.999));
                        float sAo = ${d.texFn}(uSceneTex, sampleUv).r;
                        ${d.highp} float sLinear = linearizeDepth(${d.texFn}(uDepthTex, sampleUv).r);
                        float spatialW = (i == -1 || i == 1) ? 0.235294 : 0.117647;
                        ${d.highp} float depthDelta = abs(sLinear - centerLinear) / max(centerLinear * 0.08, 0.15);
                        float depthW = exp(-depthDelta * depthDelta);
                        float w = spatialW * depthW;
                        totalAo += sAo * w;
                        totalWeight += w;
                    }
                    float blurred = totalAo / max(totalWeight, 0.0001);
                    ${d.outAssign} = vec4(blurred, blurred, blurred, 1.0);
                } else if (uPassMode == 8) {
                    ${d.highp} float rawDepth = ${d.texFn}(uDepthTex, vUv).r;
                    vec2 matMask = ${d.texFn}(uMaterialMaskTex, vUv).rg;
                    float roughness = clamp(matMask.r, 0.04, 1.0);
                    float metallic = clamp(matMask.g, 0.0, 1.0);
                    const float ssrMaxRoughness = 0.65;
                    if (rawDepth >= 0.9995 || uSsrStrength <= 0.001 || roughness >= ssrMaxRoughness) {
                        ${d.outAssign} = vec4(0.0);
                    } else {
                        ${d.highp} float linearD = linearizeDepth(rawDepth);
                        ${d.highp} vec3 viewPos = reconstructViewPos(vUv, linearD);
                        ${d.highp} vec3 viewNormal = reconstructViewNormal(vUv, viewPos, uTexelSize * 2.0);
                        ${d.highp} vec3 viewDir = normalize(viewPos);
                        ${d.highp} vec3 reflDir = reflect(viewDir, viewNormal);
                        float ndotv = clamp(dot(viewNormal, -viewDir), 0.0, 1.0);
                        float smoothness = 1.0 - smoothstep(0.08, ssrMaxRoughness, roughness);
                        float f0 = mix(0.04, 0.85, metallic);
                        float fresnel = f0 + (1.0 - f0) * pow(1.0 - ndotv, 5.0);
                        float materialWeight = fresnel * smoothness;
                        float facingFade = 1.0 - smoothstep(-0.05, 0.35, reflDir.z);
                        vec3 hitColor = vec3(0.0);
                        float hitWeight = 0.0;
                        if (materialWeight * facingFade > 0.01) {
                            float jitter = fract(52.9829189 * fract(dot(gl_FragCoord.xy, vec2(0.06711056, 0.00583715))));
                            ${d.highp} vec3 rayPos = viewPos + viewNormal * (0.04 + linearD * 0.004) + reflDir * (0.25 * jitter);
                            ${d.highp} vec3 prevRayPos = rayPos;
                            for (int i = 0; i < 16; i++) {
                                ${d.highp} float stepLen = 0.20 + float(i) * 0.12;
                                prevRayPos = rayPos;
                                rayPos += reflDir * stepLen;
                                if (rayPos.z >= -uCameraNearFar.x || rayPos.z <= -uCameraNearFar.y) break;
                                ${d.highp} vec2 rayUv = (rayPos.xy / (max(-rayPos.z, 0.001) * uProjScale)) * 0.5 + 0.5;
                                if (rayUv.x < 0.002 || rayUv.x > 0.998 || rayUv.y < 0.002 || rayUv.y > 0.998) break;
                                ${d.highp} float sampleRaw = ${d.texFn}(uDepthTex, rayUv).r;
                                if (sampleRaw >= 0.9995) continue;
                                ${d.highp} float sampleD = linearizeDepth(sampleRaw);
                                ${d.highp} float rayD = -rayPos.z;
                                ${d.highp} float diff = rayD - sampleD;
                                ${d.highp} float thickness = clamp(stepLen * 0.45, 0.08, 0.45);
                                if (diff > 0.015 && diff < thickness) {
                                    ${d.highp} vec3 lo = prevRayPos;
                                    ${d.highp} vec3 hi = rayPos;
                                    ${d.highp} vec2 bestUv = rayUv;
                                    for (int b = 0; b < 5; b++) {
                                        ${d.highp} vec3 mid = (lo + hi) * 0.5;
                                        ${d.highp} vec2 midUv = (mid.xy / (max(-mid.z, 0.001) * uProjScale)) * 0.5 + 0.5;
                                        if (midUv.x < 0.002 || midUv.x > 0.998 || midUv.y < 0.002 || midUv.y > 0.998) {
                                            hi = mid;
                                            continue;
                                        }
                                        ${d.highp} float midRaw = ${d.texFn}(uDepthTex, midUv).r;
                                        ${d.highp} float midDiff = (-mid.z) - linearizeDepth(midRaw);
                                        if (midRaw < 0.9995 && midDiff > 0.01) {
                                            hi = mid;
                                            bestUv = midUv;
                                        } else {
                                            lo = mid;
                                        }
                                    }
                                    ${d.highp} float finalRaw = ${d.texFn}(uDepthTex, bestUv).r;
                                    ${d.highp} float finalDiff = (-hi.z) - linearizeDepth(finalRaw);
                                    if (finalRaw < 0.9995 && finalDiff > 0.0 && finalDiff < 0.35) {
                                        float edgeMin = min(min(bestUv.x, 1.0 - bestUv.x), min(bestUv.y, 1.0 - bestUv.y));
                                        float edgeFade = smoothstep(0.0, 0.12, edgeMin);
                                        float stepFade = 1.0 - (float(i) / 16.0);
                                        float skyFade = 1.0 - smoothstep(uCameraNearFar.y * 0.55, uCameraNearFar.y * 0.90, linearD);
                                        hitColor = decodeSceneInput(${d.texFn}(uSceneTex, bestUv).rgb);
                                        hitWeight = clamp(materialWeight * facingFade * edgeFade * stepFade * skyFade * uSsrStrength, 0.0, 0.45);
                                    }
                                    break;
                                }
                            }
                        }
                        vec3 safeHit = max(hitColor, vec3(0.0));
                        vec3 ssrRgb = (uSsrHdrTarget > 0.5)
                            ? safeHit
                            : sqrt(safeHit / (vec3(1.0) + safeHit));
                        ${d.outAssign} = vec4(ssrRgb * hitWeight, hitWeight);
                    }
                } else if (uPassMode == 9) {
                    vec3 rgbM = ${d.texFn}(uSceneTex, vUv).rgb;
                    float lumaM = fxaaLuma(rgbM);
                    vec2 uvN = clamp(vUv + vec2(0.0, uTexelSize.y), vec2(0.001), vec2(0.999));
                    vec2 uvS = clamp(vUv - vec2(0.0, uTexelSize.y), vec2(0.001), vec2(0.999));
                    vec2 uvE = clamp(vUv + vec2(uTexelSize.x, 0.0), vec2(0.001), vec2(0.999));
                    vec2 uvW = clamp(vUv - vec2(uTexelSize.x, 0.0), vec2(0.001), vec2(0.999));
                    float lumaN = fxaaLuma(${d.texFn}(uSceneTex, uvN).rgb);
                    float lumaS = fxaaLuma(${d.texFn}(uSceneTex, uvS).rgb);
                    float lumaE = fxaaLuma(${d.texFn}(uSceneTex, uvE).rgb);
                    float lumaW = fxaaLuma(${d.texFn}(uSceneTex, uvW).rgb);
                    float lumaMin = min(lumaM, min(min(lumaN, lumaS), min(lumaW, lumaE)));
                    float lumaMax = max(lumaM, max(max(lumaN, lumaS), max(lumaW, lumaE)));
                    float lumaRange = lumaMax - lumaMin;
                    if (lumaRange < max(0.0312, lumaMax * 0.125)) {
                        ${d.outAssign} = vec4(rgbM, 1.0);
                    } else {
                        vec2 uvNW = clamp(vUv + vec2(-uTexelSize.x, uTexelSize.y), vec2(0.001), vec2(0.999));
                        vec2 uvNE = clamp(vUv + vec2(uTexelSize.x, uTexelSize.y), vec2(0.001), vec2(0.999));
                        vec2 uvSW = clamp(vUv + vec2(-uTexelSize.x, -uTexelSize.y), vec2(0.001), vec2(0.999));
                        vec2 uvSE = clamp(vUv + vec2(uTexelSize.x, -uTexelSize.y), vec2(0.001), vec2(0.999));
                        float lumaNW = fxaaLuma(${d.texFn}(uSceneTex, uvNW).rgb);
                        float lumaNE = fxaaLuma(${d.texFn}(uSceneTex, uvNE).rgb);
                        float lumaSW = fxaaLuma(${d.texFn}(uSceneTex, uvSW).rgb);
                        float lumaSE = fxaaLuma(${d.texFn}(uSceneTex, uvSE).rgb);

                        float lumaNS = lumaN + lumaS;
                        float lumaWE = lumaW + lumaE;
                        float lumaLeftCorners = lumaNW + lumaSW;
                        float lumaRightCorners = lumaNE + lumaSE;
                        float lumaTopCorners = lumaNW + lumaNE;
                        float lumaBottomCorners = lumaSW + lumaSE;

                        float edgeHorz = abs(-2.0 * lumaW + lumaLeftCorners) + abs(-2.0 * lumaM + lumaNS) * 2.0 + abs(-2.0 * lumaE + lumaRightCorners);
                        float edgeVert = abs(-2.0 * lumaN + lumaTopCorners) + abs(-2.0 * lumaM + lumaWE) * 2.0 + abs(-2.0 * lumaS + lumaBottomCorners);
                        bool isHorizontal = (edgeHorz >= edgeVert);

                        float luma1 = isHorizontal ? lumaS : lumaW;
                        float luma2 = isHorizontal ? lumaN : lumaE;
                        float gradient1 = luma1 - lumaM;
                        float gradient2 = luma2 - lumaM;
                        bool is1Steepest = abs(gradient1) >= abs(gradient2);
                        float gradientScaled = 0.25 * max(abs(gradient1), abs(gradient2));

                        float stepLength = isHorizontal ? uTexelSize.y : uTexelSize.x;
                        float lumaLocalAvg = 0.0;
                        if (is1Steepest) {
                            stepLength = -stepLength;
                            lumaLocalAvg = 0.5 * (luma1 + lumaM);
                        } else {
                            lumaLocalAvg = 0.5 * (luma2 + lumaM);
                        }

                        vec2 currentUv = vUv;
                        if (isHorizontal) {
                            currentUv.y += stepLength * 0.5;
                        } else {
                            currentUv.x += stepLength * 0.5;
                        }

                        vec2 offset = isHorizontal ? vec2(uTexelSize.x, 0.0) : vec2(0.0, uTexelSize.y);
                        vec2 uv1 = currentUv - offset;
                        vec2 uv2 = currentUv + offset;
                        float lumaEnd1 = fxaaLuma(${d.texFn}(uSceneTex, clamp(uv1, vec2(0.001), vec2(0.999))).rgb) - lumaLocalAvg;
                        float lumaEnd2 = fxaaLuma(${d.texFn}(uSceneTex, clamp(uv2, vec2(0.001), vec2(0.999))).rgb) - lumaLocalAvg;
                        bool reached1 = abs(lumaEnd1) >= gradientScaled;
                        bool reached2 = abs(lumaEnd2) >= gradientScaled;
                        bool reachedBoth = reached1 && reached2;

                        if (!reached1) uv1 -= offset;
                        if (!reached2) uv2 += offset;

                        if (!reachedBoth) {
                            for (int i = 0; i < 4; i++) {
                                float stepScale = (i == 0) ? 1.5 : ((i == 1) ? 2.0 : ((i == 2) ? 2.0 : 4.0));
                                if (!reached1) {
                                    lumaEnd1 = fxaaLuma(${d.texFn}(uSceneTex, clamp(uv1, vec2(0.001), vec2(0.999))).rgb) - lumaLocalAvg;
                                    reached1 = abs(lumaEnd1) >= gradientScaled;
                                }
                                if (!reached2) {
                                    lumaEnd2 = fxaaLuma(${d.texFn}(uSceneTex, clamp(uv2, vec2(0.001), vec2(0.999))).rgb) - lumaLocalAvg;
                                    reached2 = abs(lumaEnd2) >= gradientScaled;
                                }
                                reachedBoth = reached1 && reached2;
                                if (!reached1) uv1 -= offset * stepScale;
                                if (!reached2) uv2 += offset * stepScale;
                                if (reachedBoth) break;
                            }
                        }

                        float distance1 = isHorizontal ? (vUv.x - uv1.x) : (vUv.y - uv1.y);
                        float distance2 = isHorizontal ? (uv2.x - vUv.x) : (uv2.y - vUv.y);
                        bool isDirection1 = distance1 < distance2;
                        float distanceFinal = min(distance1, distance2);
                        float edgeThickness = max(distance1 + distance2, 1e-4);
                        float pixelOffset = -distanceFinal / edgeThickness + 0.5;

                        bool isLumaCenterSmaller = lumaM < lumaLocalAvg;
                        bool correctVariation = ((isDirection1 ? lumaEnd1 : lumaEnd2) < 0.0) != isLumaCenterSmaller;
                        float finalOffset = correctVariation ? pixelOffset : 0.0;

                        float lumaAverage = (1.0 / 12.0) * (2.0 * (lumaNS + lumaWE) + lumaLeftCorners + lumaRightCorners);
                        float subPixelOffset1 = clamp(abs(lumaAverage - lumaM) / max(lumaRange, 1e-4), 0.0, 1.0);
                        float subPixelOffset2 = (-2.0 * subPixelOffset1 + 3.0) * subPixelOffset1 * subPixelOffset1;
                        float subPixelOffsetFinal = subPixelOffset2 * subPixelOffset2 * 0.75;
                        finalOffset = max(finalOffset, subPixelOffsetFinal);

                        vec2 finalUv = vUv;
                        if (isHorizontal) {
                            finalUv.y += finalOffset * stepLength;
                        } else {
                            finalUv.x += finalOffset * stepLength;
                        }
                        vec3 finalRgb = ${d.texFn}(uSceneTex, clamp(finalUv, vec2(0.001), vec2(0.999))).rgb;
                        ${d.outAssign} = vec4(finalRgb, 1.0);
                    }
                } else {
                    vec3 sceneCol = sampleShadedScene(vUv);
                    bool useRefLook = (uSplitWipeParams.x > 0.5) && (vUv.x < uSplitWipeParams.y);
                    float effDofEnabled = useRefLook ? uSplitWipeParams.z : uDofEnabled;
                    if (effDofEnabled > 0.5) {
                        float coc = computeCoc(vUv);
                        vec3 dofCol = ${d.texFn}(uDofTex, vUv).rgb;
                        sceneCol = mix(sceneCol, dofCol, smoothstep(0.06, 0.85, coc));
                    }
                    vec3 hdr = sceneCol;
                    if (uBloomStrength > 0.001) {
                        vec3 bloomCol = ${d.texFn}(uBloomTex, vUv).rgb;
                        hdr += bloomCol * (uBloomStrength * 0.55);
                        float effLensFlare = useRefLook ? uSplitWipeParams.w : uBloomLensFlare;
                        if (effLensFlare > 0.5) {
                            hdr += sampleLensFlare(vUv) * (uBloomStrength * 0.35);
                        }
                    }
                    if (useRefLook) {
                        vec3 graded = applyRefCinematicGrade(hdr);
                        vec3 outCol = applyVignetteParams(graded, vUv, uRefVignetteParams);
                        ${d.outAssign} = vec4(applyVisionSphere(outCol, vUv), 1.0);
                    } else {
                        vec3 graded = applyCinematicGrade(hdr);
                        vec3 outCol = applyVignette(graded, vUv);
                        ${d.outAssign} = vec4(applyVisionSphere(outCol, vUv), 1.0);
                    }
                }
            }
        """.trimIndent(),
    )
}
