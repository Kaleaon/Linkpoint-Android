package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.gles.GlesShaderCatalog.GlslDialect
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_GPU_BONES_ES2
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_GPU_BONES_ES3
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.applyWaterFogSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.frameUniformsBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.indentBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.instanceUniformsBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.linearToSrgbSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.maxPointLights
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.pointLightAttenuationSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.skinningSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.srgbToLinearSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.toneMapSkySnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.uvTransformSnippet

internal object GlesEnvironmentShaders {
    private fun skyDomeVertexShader(d: GlslDialect): String =
        """
            ${d.header}
            precision highp float;
            ${d.attr} vec3 aPosition;
            uniform mat4 uViewProj;
            ${d.vOut} vec3 vDir;
            void main() {
                vDir = normalize(aPosition);
                vec4 clip = uViewProj * vec4(aPosition, 1.0);
                gl_Position = clip.xyww;
            }
        """.trimIndent()

    fun skyShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val skyLinearDecl = if (isEs3) "uniform float uLinearOutput;" else ""
        val rainbowUvExpr = if (isEs3) "vec2(rad + 0.5, rcoord)" else "vec2(fract(rad + 0.5), rcoord)"
        val starHashHelper =
            if (isEs3) {
                indentBlock(
                    """
                    ${d.highp} float hash21(${d.highp} vec2 p) {
                        p = fract(p * vec2(123.34, 456.21));
                        p += dot(p, p + 45.32);
                        return fract(p.x * p.y);
                    }
                    """,
                    "                ",
                )
            } else {
                ""
            }
        val auroraAndStarsBody =
            if (isEs3) {
                indentBlock(
                    """
                    // Aurora-Viewer inspired flowing northern lights curtains
                    if (elev > 0.05 && uAuroraStrength > 0.005) {
                        vec2 auv = d.xy / (elev + 0.32);
                        float wave1 = sin(auv.x * 2.4 + uAuroraPhase + sin(auv.y * 1.8 - uAuroraPhase * 0.6));
                        float wave2 = cos(auv.y * 3.1 - uAuroraPhase * 0.85 + sin(auv.x * 2.1 + uAuroraPhase * 0.4));
                        float curtainA = exp(-abs(auv.y * 1.15 - 0.35 * wave1 - 0.18 * wave2) * 3.4);
                        float curtainB = exp(-abs(auv.x * 0.95 + 0.42 * wave2 - 0.25 * wave1) * 3.8);
                        float shimmer = 0.68 + 0.32 * sin(auv.x * 11.0 + auv.y * 7.0 + uTime * 0.9);
                        float bandMask = smoothstep(0.06, 0.28, elev) * (1.0 - smoothstep(0.55, 0.96, elev));
                        float auroraAmt = clamp((curtainA * 0.72 + curtainB * 0.55) * shimmer * bandMask, 0.0, 1.0);
                        vec3 auroraCol = srgbToLinear(mix(uAuroraPrimary, uAuroraSecondary, smoothstep(0.14, 0.62, elev)));
                        col += auroraCol * (auroraAmt * uAuroraStrength * 0.82);
                    }
                    if (elev > 0.06 && uStarIntensity > 0.01) {
                        ${d.highp} vec2 grid = floor(d.xy / (elev + 0.35) * 140.0);
                        ${d.highp} float h = hash21(grid);
                        if (h > 0.994) {
                            float twinkle = 0.65 + 0.35 * sin(uTime * 2.5 + h * 100.0);
                            vec3 starTint = srgbToLinear(vec3(0.9, 0.94, 1.0));
                            col += starTint * uStarIntensity * twinkle * smoothstep(0.06, 0.35, elev);
                        }
                    }
                    col = clamp(col, vec3(0.0), vec3(6.0));
                    if (uLinearOutput < 0.5) {
                        col = toneMapSky(col);
                    }
                    ${d.outAssign} = vec4(col, 1.0);
                    """,
                    "                    ",
                )
            } else {
                indentBlock(
                    """
                    if (elev > 0.05 && uAuroraStrength > 0.005) {
                        vec2 auv = d.xy / (elev + 0.32);
                        float wave1 = sin(auv.x * 2.4 + uAuroraPhase + sin(auv.y * 1.8 - uAuroraPhase * 0.6));
                        float curtain = exp(-abs(auv.y * 1.15 - 0.35 * wave1) * 3.5);
                        float bandMask = smoothstep(0.06, 0.28, elev) * (1.0 - smoothstep(0.55, 0.96, elev));
                        vec3 auroraCol = srgbToLinear(mix(uAuroraPrimary, uAuroraSecondary, smoothstep(0.14, 0.62, elev)));
                        col += auroraCol * (curtain * bandMask * uAuroraStrength * 0.78);
                    }
                    col += vec3(uStarIntensity * 0.02 * elev);
                    col = toneMapSky(clamp(col, vec3(0.0), vec3(6.0)));
                    ${d.outAssign} = vec4(col, 1.0);
                    """,
                    "                    ",
                )
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource = skyDomeVertexShader(d),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} vec3 vDir;
                uniform vec3 uBlueHorizon;
                uniform vec3 uBlueDensity;
                uniform vec3 uAmbient;
                uniform vec3 uSunlight;
                uniform vec3 uGlow;
                uniform vec3 uLightNorm;
                uniform float uHazeHorizon;
                uniform float uHazeDensity;
                uniform ${d.highp} float uDensityMultiplier;
                uniform ${d.highp} float uMaxY;
                uniform float uCloudShadow;
                uniform float uSunUp;
                uniform float uSunMoonGlow;
                uniform vec3 uSunDir;
                uniform vec3 uMoonDir;
                uniform float uSunScale;
                uniform float uMoonScale;
                uniform float uMoonBrightness;
                uniform float uMoonUp;
                uniform sampler2D uSunTexture;
                uniform sampler2D uSunTextureNext;
                uniform sampler2D uMoonTexture;
                uniform float uSunBlend;
                uniform float uUseSunTexture;
                uniform float uUseSunTextureNext;
                uniform float uUseMoonTexture;
                uniform float uSunFlipY;
                uniform float uSunNextFlipY;
                uniform float uMoonFlipY;
                uniform sampler2D uRainbowTexture;
                uniform sampler2D uHaloTexture;
                uniform float uMoistureLevel;
                uniform float uDropletRadius;
                uniform float uIceLevel;
                uniform float uUseRainbowTexture;
                uniform float uUseHaloTexture;
                uniform float uRainbowFlipY;
                uniform float uHaloFlipY;
                uniform float uStarIntensity;
                uniform ${d.highp} float uTime;
                uniform float uAuroraStrength;
                uniform ${d.highp} float uAuroraPhase;
                uniform vec3 uAuroraPrimary;
                uniform vec3 uAuroraSecondary;
                $skyLinearDecl
                ${d.outDecl}
                ${srgbToLinearSnippet("                ")}
                ${toneMapSkySnippet("                ")}
                $starHashHelper
                vec3 atmosphereColor(vec3 dir) {
                    ${d.highp} vec3 rel = dir * 15000.0 + vec3(0.0, 0.0, 50.0);
                    if (rel.z > 0.0) rel *= uMaxY / rel.z;
                    if (rel.z < 0.0) rel *= -32000.0 / rel.z;
                    ${d.highp} vec3 relNorm = normalize(rel);
                    ${d.highp} float relLen = length(rel);
                    float lightDot = dot(relNorm, uLightNorm);
                    vec3 sunlight = uSunUp > 0.5 ? uSunlight : uSunlight * 0.7;
                    vec3 lightAtten = (uBlueDensity + vec3(uHazeDensity * 0.25)) * (uDensityMultiplier * uMaxY);
                    vec3 combinedHaze = max(abs(uBlueDensity) + vec3(abs(uHazeDensity)), vec3(1e-6));
                    vec3 blueWeight = uBlueDensity / combinedHaze;
                    vec3 hazeWeight = vec3(uHazeDensity) / combinedHaze;
                    float offAxis = 1.0 / max(1e-6, max(0.0, relNorm.z) + uLightNorm.z);
                    sunlight *= exp(-lightAtten * offAxis);
                    ${d.highp} float densityDist = relLen * uDensityMultiplier;
                    combinedHaze = exp(-combinedHaze * densityDist);
                    float hazeGlow = max(1.0 - lightDot, 0.001) * uGlow.x;
                    hazeGlow = pow(hazeGlow, uGlow.z);
                    hazeGlow = (uSunMoonGlow < 1.0) ? 0.0 : (uSunMoonGlow * (hazeGlow + 0.25));
                    vec3 color = (uBlueHorizon * blueWeight * (sunlight + uAmbient)
                        + (uHazeHorizon * hazeWeight) * (sunlight * hazeGlow + uAmbient));
                    color *= (1.0 - combinedHaze);
                    vec3 amb = uAmbient + max(vec3(0.0), (1.0 - uAmbient)) * uCloudShadow * 0.5;
                    sunlight *= max(0.0, 1.0 - uCloudShadow);
                    vec3 belowCloud = (uBlueHorizon * blueWeight * (sunlight + amb)
                        + (uHazeHorizon * hazeWeight) * (sunlight * hazeGlow + amb));
                    combinedHaze = sqrt(combinedHaze);
                    color += (belowCloud - color) * (1.0 - sqrt(combinedHaze));
                    color *= 2.0;
                    return clamp(color, vec3(0.0), vec3(5.0));
                }
                vec2 discUV(vec3 dir, vec3 bodyDir, float halfTanX, float halfTanY) {
                    vec3 right = cross(bodyDir, vec3(0.0, 0.0, 1.0));
                    if (bodyDir.z > 0.99) right = cross(bodyDir, vec3(0.0, 1.0, 0.0));
                    right = normalize(right);
                    vec3 up = cross(right, bodyDir);
                    float dDot = dot(dir, bodyDir);
                    if (dDot < 0.000001) return vec2(2.0);
                    vec3 p = (dir - bodyDir * dDot) / dDot;
                    return vec2(0.5 + dot(p, right) / (2.0 * halfTanX), 0.5 + dot(p, up) / (2.0 * halfTanY));
                }
                void main() {
                    vec3 d = normalize(vDir);
                    float elev = clamp(d.z, 0.0, 1.0);
                    vec3 col = atmosphereColor(d);
                    vec3 sunDir = normalize(uSunDir);
                    vec3 moonDir = normalize(uMoonDir);
                    if (uUseSunTexture > 0.5 && uSunUp > 0.5) {
                        float sunHalf = 0.05 * uSunScale;
                        float sunHoriz = 1.0 + (1.0 - sunDir.z) * 0.3;
                        float sunVert = 1.0 + (1.0 - sunDir.z) * 0.2;
                        vec2 sunUV = discUV(d, sunDir, sunHalf * sunHoriz, sunHalf * sunVert);
                        float sunMask = step(0.0, sunUV.x) * step(sunUV.x, 1.0) * step(0.0, sunUV.y) * step(sunUV.y, 1.0);
                        if (sunMask > 0.0) {
                            vec2 sunSampleUV = vec2(sunUV.x, mix(sunUV.y, 1.0 - sunUV.y, uSunFlipY));
                            vec4 sunTex = ${d.texFn}(uSunTexture, sunSampleUV);
                            if (uUseSunTexture > 1.5) {
                                sunTex.rgb = srgbToLinear(sunTex.rgb);
                            }
                            if (uSunBlend > 0.001) {
                                vec2 sunNextSampleUV = vec2(sunUV.x, mix(sunUV.y, 1.0 - sunUV.y, uSunNextFlipY));
                                vec4 sunTexNext = ${d.texFn}(uSunTextureNext, sunNextSampleUV);
                                if (uUseSunTextureNext > 1.5) {
                                    sunTexNext.rgb = srgbToLinear(sunTexNext.rgb);
                                }
                                sunTex = mix(sunTex, sunTexNext, uSunBlend);
                            }
                            col += sunTex.rgb * sunTex.a * sunMask;
                        }
                    }
                    if (uUseMoonTexture > 0.5 && uMoonUp > 0.5) {
                        float moonHalf = 0.045 * uMoonScale;
                        float moonHoriz = 1.0 + (1.0 - moonDir.z) * 0.3;
                        float moonVert = 1.0 + (1.0 - moonDir.z) * 0.2;
                        vec2 moonUV = discUV(d, moonDir, moonHalf * moonHoriz, moonHalf * moonVert);
                        float moonMask = step(0.0, moonUV.x) * step(moonUV.x, 1.0) * step(0.0, moonUV.y) * step(moonUV.y, 1.0);
                        if (moonMask > 0.0) {
                            float fade = 1.0;
                            if (moonDir.z > 0.0) fade = clamp(moonDir.z * moonDir.z * 4.0, 0.0, 1.0);
                            vec2 moonSampleUV = vec2(moonUV.x, mix(moonUV.y, 1.0 - moonUV.y, uMoonFlipY));
                            vec4 moonTex = ${d.texFn}(uMoonTexture, moonSampleUV);
                            if (uUseMoonTexture > 1.5) {
                                moonTex.rgb = srgbToLinear(moonTex.rgb);
                            }
                            col += moonTex.rgb * uMoonBrightness * moonTex.a * fade * moonMask;
                        }
                    }
                    if (uUseRainbowTexture > 0.5 || uUseHaloTexture > 0.5) {
                        float opticD = dot(d, normalize(uLightNorm));
                        if (uUseRainbowTexture > 0.5) {
                            float rd = clamp(-0.575 - opticD, 0.0, 1.0);
                            float interior = max(0.0, rd - 0.25) * 4.2857;
                            float rcoord = clamp(rd, 0.0, 0.25) + interior;
                            rcoord = mix(rcoord, 1.0 - rcoord, uRainbowFlipY);
                            float rad = (uDropletRadius - 5.0) / 1024.0;
                            vec3 rainbowTex = ${d.texFn}(uRainbowTexture, $rainbowUvExpr).rgb;
                            if (uUseRainbowTexture > 1.5) {
                                rainbowTex = srgbToLinear(rainbowTex);
                            }
                            col += pow(max(rainbowTex, vec3(0.0)), vec3(1.8)) * uMoistureLevel;
                        }
                        if (uUseHaloTexture > 0.5) {
                            float hd = clamp(opticD, 0.1, 1.0);
                            float hv = sqrt(clamp(1.0 - hd * hd, 0.0, 1.0));
                            hv = mix(hv, 1.0 - hv, uHaloFlipY);
                            vec3 haloTex = ${d.texFn}(uHaloTexture, vec2(0.0, hv)).rgb;
                            if (uUseHaloTexture > 1.5) {
                                haloTex = srgbToLinear(haloTex);
                            }
                            col += haloTex * uIceLevel;
                        }
                    }
                    $auroraAndStarsBody
                }
            """.trimIndent(),
        )
    }

    fun skyCloudsShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val useVolumetricCloudBranch = isEs3 && profile != GlesShaderProfile.CONSTRAINED
        val cloudLinearDecl =
            when {
                useVolumetricCloudBranch ->
                    indentBlock(
                        """
                        uniform float uLinearOutput;
                        uniform float uCloudQuality;
                        """,
                        "                ",
                    )

                isEs3 -> "uniform float uLinearOutput;"

                else -> ""
            }
        val cloudSampleHelper =
            if (isEs3) {
                indentBlock(
                    """
                    vec4 cloudNoise(${d.highp} vec2 uv) {
                        ${d.highp} vec2 uvA = vec2(uv.x, mix(uv.y, 1.0 - uv.y, uCloudNoiseFlipY));
                        vec4 a = ${d.texFn}(uCloudNoise, uvA);
                        if (uBlendFactor <= 0.001) {
                            return a;
                        }
                        ${d.highp} vec2 uvB = vec2(uv.x, mix(uv.y, 1.0 - uv.y, uCloudNoiseNextFlipY));
                        vec4 b = ${d.texFn}(uCloudNoiseNext, uvB);
                        return mix(a, b, uBlendFactor);
                    }
                    """,
                    "                ",
                )
            } else {
                indentBlock(
                    """
                    vec4 cloudNoise(${d.highp} vec2 uv) {
                        ${d.highp} vec2 wuv = fract(uv);
                        ${d.highp} vec2 uvA = vec2(wuv.x, mix(wuv.y, 1.0 - wuv.y, uCloudNoiseFlipY));
                        vec4 a = ${d.texFn}(uCloudNoise, uvA);
                        if (uBlendFactor <= 0.001) {
                            return a;
                        }
                        ${d.highp} vec2 uvB = vec2(wuv.x, mix(wuv.y, 1.0 - wuv.y, uCloudNoiseNextFlipY));
                        vec4 b = ${d.texFn}(uCloudNoiseNext, uvB);
                        return mix(a, b, uBlendFactor);
                    }
                    """,
                    "                ",
                )
            }
        val hgPhaseHelper =
            indentBlock(
                """
                ${d.highp} float hgPhase(${d.highp} float cosTheta, ${d.highp} float g) {
                    ${d.highp} float g2 = g * g;
                    ${d.highp} float denom = max(1.0 + g2 - 2.0 * g * cosTheta, 1e-4);
                    return (1.0 - g2) / (4.0 * 3.14159265 * denom * sqrt(denom));
                }
                """,
                "                ",
            )
        val densityAndShadowBody =
            if (useVolumetricCloudBranch) {
                indentBlock(
                    """
                    float cloudDensity;
                    float alpha1;
                    float cirrusAlpha = 0.0;
                    if (uCloudQuality > 0.5) {
                        ${d.highp} vec2 uv2 = uv1 + vec2(-uLightNorm.x, uLightNorm.y) * 0.0125;
                        ${d.highp} vec2 uv3 = uv1 * 16.0;
                        ${d.highp} vec2 uv4 = uv2 * 16.0;
                        vec2 disturbance = vec2(cloudNoise(uv1 / 8.0).x, cloudNoise((uv3 + uv1) / 16.0).x)
                            * uCloudVariance * (1.0 - uCloudScale * 0.25);
                        vec2 disturbance2 = vec2(cloudNoise((uv1 + uv3) / 4.0).x, cloudNoise((uv4 + uv2) / 8.0).x)
                            * uCloudVariance * (1.0 - uCloudScale * 0.25);
                        uv1 += uCloudPosDensity1.xy + disturbance * 0.2;
                        uv2 += uCloudPosDensity1.xy;
                        uv3 += uCloudPosDensity2.xy;
                        uv4 += uCloudPosDensity2.xy;
                        float densityVariance = min(1.0, (disturbance.x * 2.0 + disturbance.y * 2.0 + disturbance2.x + disturbance2.y) * 4.0);
                        cloudDensity = 2.0 * (uCloudShadow - 0.25);
                        cloudDensity *= 1.0 - densityVariance * densityVariance;
                        alpha1 = (cloudNoise(uv1).x - 0.5) + (cloudNoise(uv3).x - 0.5) * uCloudPosDensity2.z;
                        ${d.highp} vec2 cirrusPlane = dir.xy / (dir.z + 0.14);
                        ${d.highp} vec2 cirrusUv = vec2(-cirrusPlane.x, cirrusPlane.y) * 0.5 + 0.5;
                        cirrusUv = (cirrusUv - 0.5) / max(uCloudScale * 1.35, 0.05) + 0.5;
                        cirrusUv += uCloudPosDensity1.xy * 0.35 + uCloudPosDensity2.xy * 0.15;
                        float cirrusNoise = cloudNoise(cirrusUv * 1.8).x * 0.65 + cloudNoise(cirrusUv * 5.2).x * 0.35;
                        float cirrusMask = smoothstep(0.54, 0.86, cirrusNoise);
                        cirrusAlpha = clamp(cirrusMask * clamp(uCloudPosDensity1.z, 0.0, 1.0) * 0.38 * altitudeBlend * horizonFade, 0.0, 1.0);
                    } else {
                        uv1 += uCloudPosDensity1.xy;
                        cloudDensity = 2.0 * (uCloudShadow - 0.25) * (1.0 - clamp(uCloudVariance * 0.15, 0.0, 0.45));
                        float baseNoise = cloudNoise(uv1).x - 0.5;
                        alpha1 = baseNoise * (1.0 + clamp(uCloudPosDensity2.z, 0.0, 1.0) * 0.35);
                    }
                    alpha1 = min(max(alpha1 + cloudDensity, 0.0) * 10.0 * uCloudPosDensity1.z, 1.0);
                    alpha1 = 1.0 - alpha1 * alpha1;
                    alpha1 = 1.0 - alpha1 * alpha1;
                    alpha1 = clamp(alpha1 * altitudeBlend * horizonFade, 0.0, 1.0);
                    if (alpha1 <= 0.001 && cirrusAlpha <= 0.001) {
                        discard;
                    }
                    """,
                    "                    ",
                )
            } else {
                indentBlock(
                    """
                    uv1 += uCloudPosDensity1.xy;
                    float cloudDensity = 2.0 * (uCloudShadow - 0.25) * (1.0 - clamp(uCloudVariance * 0.15, 0.0, 0.45));
                    float baseNoise = cloudNoise(uv1).x - 0.5;
                    float alpha1 = baseNoise * (1.0 + clamp(uCloudPosDensity2.z, 0.0, 1.0) * 0.35);
                    alpha1 = min(max(alpha1 + cloudDensity, 0.0) * 10.0 * uCloudPosDensity1.z, 1.0);
                    alpha1 = 1.0 - alpha1 * alpha1;
                    alpha1 = 1.0 - alpha1 * alpha1;
                    alpha1 = clamp(alpha1 * altitudeBlend * horizonFade, 0.0, 1.0);
                    if (alpha1 <= 0.001) {
                        discard;
                    }
                    """,
                    "                    ",
                )
            }
        val selfShadowAndOutputBody =
            when {
                useVolumetricCloudBranch ->
                    indentBlock(
                        """
                        vec3 color;
                        float outAlpha = alpha1;
                        if (uCloudQuality > 0.5) {
                            vec3 volColor = vec3(0.0);
                            if (alpha1 > 0.001) {
                                ${d.highp} vec2 sunStep = vec2(-uLightNorm.x, uLightNorm.y);
                                float dScale = 2.5 * uCloudPosDensity1.z;
                                float tap1 = clamp(max(cloudNoise(uv1 + sunStep * 0.0125).x - 0.5 + cloudDensity, 0.0) * dScale, 0.0, 1.0);
                                float tap2 = clamp(max(cloudNoise(uv1 + sunStep * 0.0300).x - 0.5 + cloudDensity, 0.0) * dScale, 0.0, 1.0);
                                float tap3 = clamp(max(cloudNoise(uv1 + sunStep * 0.0600).x - 0.5 + cloudDensity, 0.0) * dScale, 0.0, 1.0);
                                float opticalDepth = tap1 * 0.50 + tap2 * 0.35 + tap3 * 0.25;
                                float beer = exp(-opticalDepth * 2.2);
                                float powder = 1.0 - exp(-opticalDepth * 4.0);
                                float beerPowder = mix(beer * 2.0 * powder, beer, clamp(cosTheta * 0.5 + 0.5, 0.0, 1.0));
                                float transmittance = clamp(beerPowder, 0.08, 1.0);
                                float coreShade = mix(1.0, 0.65, clamp(opticalDepth, 0.0, 1.0));
                                volColor = cloudColorSun * transmittance + cloudColorAmbient * coreShade;
                                volColor = clamp(volColor, vec3(0.0), vec3(4.0)) * 2.0;
                            }
                            if (cirrusAlpha > 0.001) {
                                vec3 cirrusColor = clamp(cloudColorSun * 0.85 + cloudColorAmbient * 1.15, vec3(0.0), vec3(4.0)) * 2.0;
                                float combinedAlpha = alpha1 + cirrusAlpha * (1.0 - alpha1);
                                volColor = (volColor * alpha1 + cirrusColor * cirrusAlpha * (1.0 - alpha1)) / max(combinedAlpha, 1e-4);
                                outAlpha = clamp(combinedAlpha, 0.0, 1.0);
                            }
                            color = clamp(volColor, vec3(0.0), vec3(8.0));
                        } else {
                            float alpha2 = clamp(alpha1 * 0.6, 0.0, 1.0);
                            color = cloudColorSun * (1.0 - alpha2) + cloudColorAmbient;
                            color = clamp(color, vec3(0.0), vec3(1.0)) * 2.0;
                        }
                        if (uLinearOutput < 0.5) {
                            color = toneMapSky(color);
                        }
                        ${d.outAssign} = vec4(color * outAlpha, outAlpha);
                        """,
                        "                    ",
                    )

                isEs3 ->
                    indentBlock(
                        """
                        float alpha2 = clamp(alpha1 * 0.6, 0.0, 1.0);
                        vec3 color = cloudColorSun * (1.0 - alpha2) + cloudColorAmbient;
                        color = clamp(color, vec3(0.0), vec3(1.0)) * 2.0;
                        if (uLinearOutput < 0.5) {
                            color = toneMapSky(color);
                        }
                        ${d.outAssign} = vec4(color * alpha1, alpha1);
                        """,
                        "                    ",
                    )

                else ->
                    indentBlock(
                        """
                        float alpha2 = clamp(alpha1 * 0.6, 0.0, 1.0);
                        vec3 color = cloudColorSun * (1.0 - alpha2) + cloudColorAmbient;
                        color = toneMapSky(clamp(color, vec3(0.0), vec3(1.0)) * 2.0);
                        ${d.outAssign} = vec4(color * alpha1, alpha1);
                        """,
                        "                    ",
                    )
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource = skyDomeVertexShader(d),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} vec3 vDir;
                uniform vec3 uBlueHorizon;
                uniform vec3 uBlueDensity;
                uniform vec3 uAmbient;
                uniform vec3 uSunlight;
                uniform vec3 uGlow;
                uniform vec3 uLightNorm;
                uniform float uHazeHorizon;
                uniform float uHazeDensity;
                uniform ${d.highp} float uDensityMultiplier;
                uniform float uCloudShadow;
                uniform float uSunMoonGlow;
                uniform vec3 uCloudColor;
                uniform ${d.highp} vec3 uCloudPosDensity1;
                uniform ${d.highp} vec3 uCloudPosDensity2;
                uniform float uCloudScale;
                uniform float uCloudVariance;
                uniform float uBlendFactor;
                uniform float uCloudNoiseFlipY;
                uniform float uCloudNoiseNextFlipY;
                uniform sampler2D uCloudNoise;
                uniform sampler2D uCloudNoiseNext;
                $cloudLinearDecl
                ${d.outDecl}
                ${toneMapSkySnippet("                ")}
                $cloudSampleHelper
                $hgPhaseHelper
                void main() {
                    if (uCloudScale < 0.001) {
                        discard;
                    }
                    ${d.highp} vec3 dir = normalize(vDir);
                    if (dir.z <= 0.02) {
                        discard;
                    }
                    float horizonFade = smoothstep(0.02, 0.18, dir.z);
                    ${d.highp} vec2 domePlane = dir.xy / (dir.z + 0.35);
                    ${d.highp} vec2 uv = domePlane * 0.5 + 0.5;
                    ${d.highp} vec2 uv1 = vec2(-uv.x, uv.y);
                    uv1 = (uv1 - 0.5) / max(uCloudScale, 0.05) + 0.5;
                    ${d.highp} vec3 relPos = dir * 15000.0 + vec3(0.0, 0.0, 50.0);
                    float altitudeBlend = clamp(relPos.z / 14400.0, 0.0, 1.0);
                    $densityAndShadowBody
                    relPos *= 14400.0 / max(relPos.z, 1.0);
                    ${d.highp} vec3 relNorm = normalize(relPos);
                    ${d.highp} float relLen = length(relPos);
                    vec3 sunlight = uSunlight;
                    vec3 lightAtten = (uBlueDensity + vec3(uHazeDensity * 0.25)) * (uDensityMultiplier * 14400.0);
                    vec3 combinedHaze = max(abs(uBlueDensity) + vec3(abs(uHazeDensity)), vec3(1e-6));
                    vec3 blueWeight = uBlueDensity / combinedHaze;
                    vec3 hazeWeight = vec3(uHazeDensity) / combinedHaze;
                    ${d.highp} float offAxis = 1.0 / max(1e-4, max(0.0, relNorm.z) + uLightNorm.z);
                    sunlight *= exp(-lightAtten * offAxis);
                    ${d.highp} float densityDist = relLen * uDensityMultiplier;
                    combinedHaze = exp(-combinedHaze * densityDist);
                    ${d.highp} float cosTheta = clamp(dot(relNorm, uLightNorm), -1.0, 1.0);
                    ${d.highp} float hgForward = hgPhase(cosTheta, 0.72);
                    ${d.highp} float hgBroad = hgPhase(cosTheta, -0.20);
                    ${d.highp} float phaseScatter = mix(hgBroad, hgForward, 0.70) * 4.0 * uSunMoonGlow;
                    float hazeGlow = (uSunMoonGlow < 1.0) ? 0.0 : (phaseScatter + 0.25);
                    vec3 tmpAmbient = uAmbient + (1.0 - uAmbient) * uCloudShadow * 0.5;
                    sunlight *= (1.0 - uCloudShadow);
                    vec3 additiveBelowCloud = (uBlueHorizon * blueWeight * (sunlight + tmpAmbient)
                        + (uHazeHorizon * hazeWeight) * (sunlight * hazeGlow + tmpAmbient));
                    sunlight = uSunlight;
                    offAxis = 1.0 / max(1e-4, uLightNorm.z * 2.0);
                    sunlight *= exp(-lightAtten * offAxis);
                    vec3 cloudColorSun = (sunlight * hazeGlow) * uCloudColor;
                    vec3 cloudColorAmbient = tmpAmbient * uCloudColor;
                    combinedHaze = sqrt(combinedHaze);
                    cloudColorSun *= combinedHaze;
                    cloudColorAmbient *= combinedHaze;
                    cloudColorAmbient += additiveBelowCloud * (1.0 - combinedHaze);
                    $selfShadowAndOutputBody
                }
            """.trimIndent(),
        )
    }

    fun particleShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val maxParticlePointLights = maxPointLights(isEs3 = true, profile = profile)
        val vsFrameDecl = if (isEs3) frameUniformsBlock("                ") else "uniform mat4 uViewProj;"
        val fsFrameDecls =
            if (isEs3) {
                frameUniformsBlock("                ")
            } else {
                indentBlock(
                    """
                    uniform vec3 uLightDir;
                    uniform vec3 uLightColor;
                    uniform vec3 uAmbientColor;
                    uniform float uBloomStrength;
                    uniform vec3 uFogColor;
                    uniform float uFogDensity;
                    uniform float uFogHeightFalloff;
                    uniform vec3 uFogInscatterColor;
                    uniform ${d.highp} float uWaterHeight;
                    uniform vec3 uWaterFogColor;
                    uniform float uWaterFogDensity;
                    uniform float uWaterFogKS;
                    uniform ${d.highp} vec3 uCameraPos;
                    """,
                    "                ",
                )
            }
        val es3ExtraDecls =
            if (isEs3) {
                indentBlock(
                    """
                    uniform float uLinearOutput;
                    uniform highp sampler2D uSceneDepthMap;
                    uniform float uUseSceneDepth;
                    uniform highp vec4 uViewportNearFar;
                    uniform float uSoftFadeDistance;
                    """,
                    "                ",
                )
            } else {
                ""
            }
        val extraHelpers =
            if (isEs3) {
                indentBlock(
                    """
                    ${srgbToLinearSnippet("                    ")}
                    ${applyWaterFogSnippet(d.highp, "                    ", linearSpace = false)}
                    highp float linearizeSceneDepth(highp float depthSample) {
                        highp float nearP = max(uViewportNearFar.z, 0.01);
                        highp float farP = max(uViewportNearFar.w, nearP + 1.0);
                        highp float zNdc = depthSample * 2.0 - 1.0;
                        return (2.0 * nearP * farP) / max(farP + nearP - zNdc * (farP - nearP), 1e-4);
                    }
                    """,
                    "                ",
                )
            } else {
                applyWaterFogSnippet(d.highp, "                ", linearSpace = false)
            }
        val pointLightAttenHelper = if (isEs3) pointLightAttenuationSnippet("                ") else ""
        val linearDecode =
            if (isEs3) {
                "if (uLinearOutput > 0.5) outCol.rgb = srgbToLinear(tex.rgb) * srgbToLinear(vColor.rgb);"
            } else {
                ""
            }
        val fogColorSpaceDecls =
            if (isEs3) {
                indentBlock(
                    """
                    vec3 fogColorSpace = (uLinearOutput > 0.5) ? srgbToLinear(uFogColor) : uFogColor;
                    vec3 fogInscatterSpace = (uLinearOutput > 0.5) ? srgbToLinear(uFogInscatterColor) : uFogInscatterColor;
                    vec3 waterFogColorSpace = (uLinearOutput > 0.5) ? srgbToLinear(uWaterFogColor) : uWaterFogColor;
                    """,
                    "                        ",
                )
            } else {
                indentBlock(
                    """
                    vec3 fogColorSpace = uFogColor;
                    vec3 fogInscatterSpace = uFogInscatterColor;
                    vec3 waterFogColorSpace = uWaterFogColor;
                    """,
                    "                        ",
                )
            }
        val softDepthFadeBlock =
            if (isEs3) {
                indentBlock(
                    """
                    if (uUseSceneDepth > 0.5) {
                        highp vec2 depthUv = clamp(gl_FragCoord.xy * uViewportNearFar.xy, vec2(0.002), vec2(0.998));
                        highp float sceneDepth = texture(uSceneDepthMap, depthUv).r;
                        highp float sceneViewZ = linearizeSceneDepth(sceneDepth);
                        highp float fragViewZ = linearizeSceneDepth(gl_FragCoord.z);
                        float fadeDist = max(uSoftFadeDistance, 0.05);
                        float softFade = smoothstep(0.0, fadeDist, max(sceneViewZ - fragViewZ, 0.0));
                        outCol.a *= softFade;
                        if (uUseSceneDepth > 1.5) {
                            outCol.rgb *= softFade;
                        }
                    }
                    """,
                    "                    ",
                )
            } else {
                ""
            }
        val pointLightsBlock =
            if (isEs3) {
                indentBlock(
                    """
                    for (int i = 0; i < $maxParticlePointLights; i++) {
                        if (i >= uLightCount) break;
                        ${d.highp} vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                        ${d.highp} float radius = max(uLightPosRange[i].w, 0.1);
                        ${d.highp} float dist = length(toLight);
                        if (dist < radius) {
                            float att = evalPointLightAttenuation(dist / radius, uLightColorInt[i].a);
                            sceneLight += uLightColorInt[i].rgb * (att * 0.65);
                        }
                    }
                    """,
                    "                        ",
                )
            } else {
                ""
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec4 aColor;
                ${d.attr} vec2 aUv;
                ${d.attr} vec2 aParticleParams;
                $vsFrameDecl
                ${d.vOut} vec4 vColor;
                ${d.vOut} vec2 vUv;
                ${d.vOut} vec2 vParticleParams;
                ${d.vOut} vec3 vWorldPos;
                void main() {
                    vColor = aColor;
                    vUv = aUv;
                    vParticleParams = aParticleParams;
                    vWorldPos = aPosition;
                    gl_Position = uViewProj * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} vec4 vColor;
                ${d.vIn} vec2 vUv;
                ${d.vIn} vec2 vParticleParams;
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                uniform sampler2D uTex;
                uniform float uTexFlipY;
                uniform float uParticleFogMode;
                $fsFrameDecls
                $es3ExtraDecls
                ${d.outDecl}
                $extraHelpers
                $pointLightAttenHelper
                void main() {
                    vec2 sampleUv = vec2(vUv.x, mix(vUv.y, 1.0 - vUv.y, uTexFlipY));
                    vec4 tex = ${d.texFn}(uTex, sampleUv);
                    vec4 outCol = tex * vColor;
                    if (outCol.a < 0.02) discard;
                    $linearDecode
                    float lightLen = length(uLightDir);
                    vec3 lDir = lightLen > 1e-5 ? (uLightDir / lightLen) : vec3(0.0, 0.0, 1.0);
                    float emissive = clamp(vParticleParams.y, 0.0, 1.0);
                    vec3 litRgb = outCol.rgb;
                    if (emissive < 0.999) {
                        float dirFactor = 0.35 + 0.35 * clamp(lDir.z, 0.0, 1.0);
                        vec3 sceneLight = max(uAmbientColor + uLightColor * dirFactor, vec3(0.08));
                        $pointLightsBlock
                        litRgb = mix(outCol.rgb * sceneLight, outCol.rgb, emissive);
                    }
                    float glow = clamp(vParticleParams.x, 0.0, 1.0);
                    outCol.rgb = litRgb * (1.0 + glow * (0.85 + max(uBloomStrength, 0.0) * 0.55));
                    if (uParticleFogMode > 0.5) {
                        $fogColorSpaceDecls
                        float addFogColor = (uParticleFogMode < 1.5) ? 1.0 : 0.0;
                        vec3 effectiveFogColor = fogColorSpace * addFogColor;
                        vec3 effectiveFogInscatter = fogInscatterSpace * addFogColor;
                        vec3 effectiveWaterFogColor = waterFogColorSpace * addFogColor;
                        ${d.highp} vec3 deltaToCam = uCameraPos - vWorldPos;
                        ${d.highp} float camDist = length(deltaToCam);
                        vec3 viewDir = deltaToCam / max(camDist, 1e-5);
                        if (vWorldPos.z <= uWaterHeight) {
                            outCol.rgb = applyWaterFog(outCol.rgb, vWorldPos, uCameraPos, uWaterHeight, effectiveWaterFogColor, uWaterFogDensity, uWaterFogKS);
                        } else if (uCameraPos.z > uWaterHeight) {
                            float heightAtten = exp(-max(vWorldPos.z - uCameraPos.z, 0.0) * max(uFogHeightFalloff, 0.0));
                            float fogFactor = clamp((1.0 - exp(-max(camDist - 36.0, 0.0) * max(uFogDensity, 0.0014))) * heightAtten, 0.0, 0.78);
                            float sunScatter = pow(max(dot(-viewDir, lDir), 0.0), 6.0) * 0.32;
                            vec3 fogTint = mix(effectiveFogColor, effectiveFogInscatter, sunScatter);
                            outCol.rgb = mix(outCol.rgb, fogTint, clamp(fogFactor, 0.0, 1.0));
                        } else {
                            ${d.highp} float tWater = clamp((uWaterHeight - uCameraPos.z) / max(vWorldPos.z - uCameraPos.z, 1e-5), 0.0, 1.0);
                            ${d.highp} vec3 surfacePos = mix(uCameraPos, vWorldPos, tWater);
                            ${d.highp} float airDist = length(vWorldPos - surfacePos);
                            float heightAtten = exp(-max(vWorldPos.z - uWaterHeight, 0.0) * max(uFogHeightFalloff, 0.0));
                            float fogFactor = clamp((1.0 - exp(-max(airDist - 36.0, 0.0) * max(uFogDensity, 0.0014))) * heightAtten, 0.0, 0.78);
                            float sunScatter = pow(max(dot(-viewDir, lDir), 0.0), 6.0) * 0.32;
                            vec3 fogTint = mix(effectiveFogColor, effectiveFogInscatter, sunScatter);
                            vec3 aboveCol = mix(outCol.rgb, fogTint, clamp(fogFactor, 0.0, 1.0));
                            outCol.rgb = applyWaterFog(aboveCol, surfacePos, uCameraPos, uWaterHeight, effectiveWaterFogColor, uWaterFogDensity, uWaterFogKS);
                        }
                    }
                    $softDepthFadeBlock
                    ${d.outAssign} = outCol;
                }
            """.trimIndent(),
        )
    }

    fun hudShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                uniform mat4 uOrthoProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec2 vUv;
                void main() {
                    ${uvTransformSnippet("                    ")}
                    gl_Position = uOrthoProj * uModel * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                precision mediump float;
                ${d.vIn} vec2 vUv;
                uniform sampler2D uTex;
                uniform float uTexFlipY;
                uniform sampler2D uEmissiveMap;
                uniform vec4 uPbrMapFlipY;
                uniform vec4 uColor;
                uniform float uAlphaCutoff;
                uniform float uBlendAlpha;
                uniform vec4 uKhrBaseXform;
                uniform vec2 uKhrBaseRot;
                uniform vec3 uEmissiveFactor;
                uniform vec4 uKhrEmissiveXform;
                uniform vec2 uKhrEmissiveRot;
                uniform float uGlow;
                ${d.outDecl}
                ${srgbToLinearSnippet("                ")}
                ${linearToSrgbSnippet("                ")}
                vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
                    vec2 kuv = uv * xform.zw;
                    return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
                }
                void main() {
                    vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);
                    vec2 sampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
                    vec4 tex = ${d.texFn}(uTex, sampleUv);
                    float alpha = tex.a * uColor.a;
                    if (uAlphaCutoff > 0.0 && alpha < uAlphaCutoff) discard;
                    vec3 baseLinear = srgbToLinear(clamp(tex.rgb, 0.0, 1.0)) * srgbToLinear(clamp(uColor.rgb, 0.0, 1.0));
                    vec2 emUv = khrUv(vUv, uKhrEmissiveXform, uKhrEmissiveRot);
                    vec2 emSampleUv = vec2(emUv.x, mix(emUv.y, 1.0 - emUv.y, uPbrMapFlipY.z));
                    vec3 emissiveLinear = uEmissiveFactor * srgbToLinear(clamp(${d.texFn}(uEmissiveMap, emSampleUv).rgb, 0.0, 1.0));
                    vec3 finalLinear = baseLinear + baseLinear * uGlow + emissiveLinear;
                    ${d.outAssign} = vec4(linearToSrgb(finalLinear), uBlendAlpha > 0.5 ? alpha : 1.0);
                }
            """.trimIndent(),
        )
    }

    fun shadowDepthShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                uniform mat4 uLightViewProj;
                uniform mat4 uModel;
                void main() {
                    gl_Position = uLightViewProj * (uModel * vec4(aPosition, 1.0));
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                precision mediump float;
                ${d.outDecl}
                void main() {
                    ${d.outAssign} = vec4(1.0);
                }
            """.trimIndent(),
        )
    }

    fun shadowDepthInstancedShader(): GlesShaderPair {
        val d = GlslDialect(isEs3 = true)
        val base = shadowDepthShader(isEs3 = true)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${instanceUniformsBlock("                ")}
                uniform mat4 uLightViewProj;
                void main() {
                    highp mat4 model = uInstanceModels[gl_InstanceID];
                    gl_Position = uLightViewProj * (model * vec4(aPosition, 1.0));
                }
            """.trimIndent(),
            fragmentSource = base.fragmentSource,
        )
    }

    fun shadowRiggedShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val maxBones = if (isEs3) MAX_GPU_BONES_ES3 else MAX_GPU_BONES_ES2
        val boneDecl =
            if (isEs3) {
                "layout(std140) uniform BoneUniforms { highp mat4 uBones[$maxBones]; };"
            } else {
                "uniform mat4 uBones[$maxBones];"
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec4 aJoints;
                ${d.attr} vec4 aWeights;
                $boneDecl
                uniform mat4 uLightViewProj;
                uniform mat4 uModel;
                void main() {
                    ${skinningSnippet(maxBones, "                    ")}
                    gl_Position = uLightViewProj * (uModel * vec4(skinnedPos, 1.0));
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                precision mediump float;
                ${d.outDecl}
                void main() {
                    ${d.outAssign} = vec4(1.0);
                }
            """.trimIndent(),
        )
    }

    private fun shadowMaskedFragmentShader(d: GlslDialect): String = """
        ${d.header}
        precision mediump float;
        ${d.vIn} vec2 vUv;
        uniform sampler2D uTex;
        uniform vec4 uColor;
        uniform float uTexFlipY;
        uniform float uAlphaCutoff;
        uniform vec4 uKhrBaseXform;
        uniform vec2 uKhrBaseRot;
        vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
            vec2 kuv = uv * xform.zw;
            return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
        }
        ${d.outDecl}
        void main() {
            vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);
            vec2 sampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
            vec4 tex = ${d.texFn}(uTex, sampleUv);
            if (tex.a * uColor.a < uAlphaCutoff) discard;
            ${d.outAssign} = vec4(1.0);
        }
    """.trimIndent()

    fun shadowDepthMaskedShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec2 aUv;
                uniform mat4 uLightViewProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec2 vUv;
                void main() {
                    ${uvTransformSnippet("                    ")}
                    gl_Position = uLightViewProj * (uModel * vec4(aPosition, 1.0));
                }
            """.trimIndent(),
            fragmentSource = shadowMaskedFragmentShader(d),
        )
    }

    fun shadowDepthMaskedInstancedShader(): GlesShaderPair {
        val d = GlslDialect(isEs3 = true)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec2 aUv;
                ${instanceUniformsBlock("                ")}
                uniform mat4 uLightViewProj;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec2 vUv;
                void main() {
                    highp mat4 model = uInstanceModels[gl_InstanceID];
                    ${uvTransformSnippet("                    ")}
                    gl_Position = uLightViewProj * (model * vec4(aPosition, 1.0));
                }
            """.trimIndent(),
            fragmentSource = shadowMaskedFragmentShader(d),
        )
    }

    fun shadowRiggedMaskedShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val maxBones = if (isEs3) MAX_GPU_BONES_ES3 else MAX_GPU_BONES_ES2
        val boneDecl =
            if (isEs3) {
                "layout(std140) uniform BoneUniforms { highp mat4 uBones[$maxBones]; };"
            } else {
                "uniform mat4 uBones[$maxBones];"
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec2 aUv;
                ${d.attr} vec4 aJoints;
                ${d.attr} vec4 aWeights;
                $boneDecl
                uniform mat4 uLightViewProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec2 vUv;
                void main() {
                    ${skinningSnippet(maxBones, "                    ")}
                    ${uvTransformSnippet("                    ")}
                    gl_Position = uLightViewProj * (uModel * vec4(skinnedPos, 1.0));
                }
            """.trimIndent(),
            fragmentSource = shadowMaskedFragmentShader(d),
        )
    }

    fun godRaysShader(isEs3: Boolean): GlesShaderPair = buildGlesGodRaysShader(isEs3)

    fun weatherPrecipShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val linearDecl = if (isEs3) "uniform float uLinearOutput;" else ""
        val linearHelper = if (isEs3) srgbToLinearSnippet("                ") else ""
        val tintExpr =
            if (isEs3) {
                "vec3 baseTint = (uLinearOutput > 0.5) ? srgbToLinear(uTint) : uTint;"
            } else {
                "vec3 baseTint = uTint;"
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                ${d.vertPrecisionPreamble("                ")}
                ${d.attr} vec3 aPosition;
                ${d.attr} vec2 aUv;
                ${d.attr} vec2 aSeed;
                uniform mat4 uViewProj;
                uniform ${d.highp} vec3 uCameraPos;
                uniform vec3 uVolumeSize;
                uniform float uTime;
                uniform ${d.highp} float uDensity;
                uniform float uFallSpeed;
                uniform vec2 uWindDrift;
                uniform vec2 uDropSize;
                uniform float uSwayAmp;
                uniform ${d.highp} float uWaterHeight;
                ${d.vOut} vec2 vUv;
                ${d.vOut} vec2 vSeed;
                ${d.vOut} vec3 vWorldPos;
                void main() {
                    vUv = aUv;
                    vSeed = aSeed;
                    float dropActive = step(aSeed.x, clamp(uDensity, 0.0, 1.0));
                    vec3 vol = max(uVolumeSize, vec3(4.0));
                    float speedVar = 0.80 + 0.40 * aSeed.y;
                    vec3 baseWorld = aPosition * vol;
                    baseWorld.x += uWindDrift.x * uTime * speedVar;
                    baseWorld.y += uWindDrift.y * uTime * speedVar;
                    baseWorld.z -= uFallSpeed * uTime * speedVar;

                    vec3 rel = mod(baseWorld - uCameraPos + vol * 0.5, vol) - vol * 0.5;
                    float swayPhase = uTime * (1.8 + aSeed.y * 1.4) + aSeed.x * 6.283185;
                    rel.x += sin(swayPhase) * uSwayAmp;
                    rel.y += cos(swayPhase * 0.83) * uSwayAmp;

                    vec3 dropWorld = uCameraPos + rel;
                    vec3 toCam = uCameraPos - dropWorld;
                    float dist = length(toCam);
                    vec3 horizDir = vec3(-toCam.y, toCam.x, 0.0);
                    float hLen = length(horizDir);
                    vec3 rightAxis = (hLen > 0.0001) ? (horizDir / hLen) : vec3(1.0, 0.0, 0.0);
                    vec3 fallVec = vec3(-uWindDrift.x * 0.16, -uWindDrift.y * 0.16, max(uFallSpeed, 1.5));
                    vec3 upAxis = normalize(fallVec);

                    float sizeScale = (0.75 + 0.55 * aSeed.y) * dropActive;
                    float nearKeep = smoothstep(0.65, 1.45, dist);
                    float halfDropZ = abs(upAxis.z) * (0.5 * uDropSize.y * sizeScale);
                    float aboveWater = step(uWaterHeight, dropWorld.z + halfDropZ);
                    vec3 offset = rightAxis * (aUv.x * uDropSize.x * sizeScale)
                                + upAxis * (aUv.y * uDropSize.y * sizeScale);
                    vec3 finalWorld = dropWorld + offset * nearKeep * aboveWater;
                    vWorldPos = finalWorld;
                    gl_Position = uViewProj * vec4(finalWorld, 1.0);
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} vec2 vUv;
                ${d.vIn} vec2 vSeed;
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                uniform ${d.highp} vec3 uCameraPos;
                uniform ${d.highp} float uDensity;
                uniform float uKind;
                uniform vec3 uTint;
                uniform float uLightningBoost;
                uniform ${d.highp} float uWaterHeight;
                $linearDecl
                ${d.outDecl}
                $linearHelper
                void main() {
                    vec2 c = vUv * 2.0;
                    float dropActive = step(vSeed.x, clamp(uDensity, 0.0, 1.0));
                    float alpha = 0.0;
                    if (uKind < 1.5) {
                        float core = 1.0 - smoothstep(0.15, 0.95, abs(c.x));
                        float tail = 1.0 - smoothstep(0.25, 1.0, abs(c.y));
                        alpha = core * tail * 0.42;
                    } else if (uKind < 2.5) {
                        float r = length(c);
                        alpha = (1.0 - smoothstep(0.15, 0.95, r)) * 0.76;
                    } else {
                        float r = length(vec2(c.x * 1.25, c.y * 0.85));
                        alpha = (1.0 - smoothstep(0.15, 0.95, r)) * 0.52;
                    }
                    if (vWorldPos.z < uWaterHeight) discard;
                    ${d.highp} float dist = length(vWorldPos - uCameraPos);
                    float nearFade = smoothstep(0.85, 2.1, dist);
                    float farFade = 1.0 - smoothstep(10.0, 16.5, dist);
                    float finalAlpha = clamp(alpha * dropActive * nearFade * farFade * (0.45 + 0.55 * uDensity), 0.0, 0.85);
                    if (finalAlpha < 0.004) discard;
                    $tintExpr
                    vec3 litTint = baseTint * (1.0 + uLightningBoost * 0.65);
                    ${d.outAssign} = vec4(litTint * finalAlpha, finalAlpha);
                }
            """.trimIndent(),
        )
    }
}
