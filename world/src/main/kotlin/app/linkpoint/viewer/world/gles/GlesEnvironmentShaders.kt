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
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.uvTransformSnippet

internal object GlesEnvironmentShaders {
    fun skyShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val skyLinearDecl = if (isEs3) "uniform float uLinearOutput;" else ""
        val starHashHelper =
            if (isEs3) {
                indentBlock(
                    """
                    ${srgbToLinearSnippet("                    ")}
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
        val skyAtmosphereBody =
            if (isEs3) {
                indentBlock(
                    """
                    float sunHalo = (pow(sunDot, 28.0) * 0.45 + pow(sunDot, 6.0) * 0.14) * horizonMask;
                    col += uSunColor * (sunDisc * 1.45 + sunHalo);

                    float moonDot = max(dot(d, normalize(uMoonDir)), 0.0);
                    float moonDisc = smoothstep(0.9986, 0.9996, moonDot) * horizonMask;
                    vec3 moonTint = (uLinearOutput > 0.5) ? srgbToLinear(vec3(0.75, 0.82, 0.95)) : vec3(0.75, 0.82, 0.95);
                    col += moonTint * (moonDisc * 0.90 + pow(moonDot, 48.0) * 0.18 * horizonMask);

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
                        vec3 auroraCol = mix(uAuroraPrimary, uAuroraSecondary, smoothstep(0.14, 0.62, elev));
                        if (uLinearOutput > 0.5) auroraCol = srgbToLinear(auroraCol);
                        col += auroraCol * (auroraAmt * uAuroraStrength * 0.82);
                    }

                    if (elev > 0.04 && uCloudTint.a > 0.01) {
                        ${d.highp} vec2 cuv = d.xy / (elev + 0.25) * 1.8 + vec2(uTime * 0.008, uTime * 0.004);
                        float c1 = sin(cuv.x * 2.1 + sin(cuv.y * 1.7)) * 0.5 + 0.5;
                        float c2 = cos(cuv.y * 3.3 - sin(cuv.x * 2.5)) * 0.5 + 0.5;
                        float cloud = smoothstep(0.42, 0.85, c1 * 0.6 + c2 * 0.4) * smoothstep(0.04, 0.28, elev);
                        vec3 cloudCol = (uLinearOutput > 0.5) ? srgbToLinear(uCloudTint.rgb) : uCloudTint.rgb;
                        col = mix(col, cloudCol, cloud * uCloudTint.a * 0.65);
                    }
                    if (elev > 0.06 && uStarIntensity > 0.01) {
                        ${d.highp} vec2 grid = floor(d.xy / (elev + 0.35) * 140.0);
                        ${d.highp} float h = hash21(grid);
                        if (h > 0.994) {
                            float twinkle = 0.65 + 0.35 * sin(uTime * 2.5 + h * 100.0);
                            vec3 starTint = (uLinearOutput > 0.5) ? srgbToLinear(vec3(0.9, 0.94, 1.0)) : vec3(0.9, 0.94, 1.0);
                            col += starTint * uStarIntensity * twinkle * smoothstep(0.06, 0.35, elev);
                        }
                    }
                    ${d.outAssign} = vec4(col, 1.0);
                    """,
                    "                    ",
                )
            } else {
                indentBlock(
                    """
                    float sunHalo = (pow(sunDot, 24.0) * 0.42 + pow(sunDot, 6.0) * 0.12) * horizonMask;
                    col += uSunColor * (sunDisc * 1.45 + sunHalo);
                    float moonDot = max(dot(d, normalize(uMoonDir)), 0.0);
                    float moonDisc = smoothstep(0.9986, 0.9996, moonDot) * horizonMask;
                    col += vec3(0.75, 0.82, 0.95) * (moonDisc * 0.85 + pow(moonDot, 40.0) * 0.16 * horizonMask);
                    if (elev > 0.05 && uAuroraStrength > 0.005) {
                        vec2 auv = d.xy / (elev + 0.32);
                        float wave1 = sin(auv.x * 2.4 + uAuroraPhase + sin(auv.y * 1.8 - uAuroraPhase * 0.6));
                        float curtain = exp(-abs(auv.y * 1.15 - 0.35 * wave1) * 3.5);
                        float bandMask = smoothstep(0.06, 0.28, elev) * (1.0 - smoothstep(0.55, 0.96, elev));
                        vec3 auroraCol = mix(uAuroraPrimary, uAuroraSecondary, smoothstep(0.14, 0.62, elev));
                        col += auroraCol * (curtain * bandMask * uAuroraStrength * 0.78);
                    }
                    if (elev > 0.04 && uCloudTint.a > 0.01) {
                        ${d.highp} vec2 cuv = d.xy / (elev + 0.25) * 1.8 + vec2(uTime * 0.008, uTime * 0.004);
                        float c = (sin(cuv.x * 2.1) * cos(cuv.y * 2.3)) * 0.5 + 0.5;
                        col = mix(col, uCloudTint.rgb, smoothstep(0.48, 0.86, c) * uCloudTint.a * 0.6);
                    }
                    ${d.outAssign} = vec4(col + vec3(uStarIntensity * 0.02 * elev), 1.0);
                    """,
                    "                    ",
                )
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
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
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} vec3 vDir;
                uniform vec3 uHorizonColor;
                uniform vec3 uZenithColor;
                uniform vec3 uSunDir;
                uniform vec3 uSunColor;
                uniform vec3 uMoonDir;
                uniform vec4 uCloudTint;
                uniform float uStarIntensity;
                uniform ${d.highp} float uTime;
                uniform float uAuroraStrength;
                uniform ${d.highp} float uAuroraPhase;
                uniform vec3 uAuroraPrimary;
                uniform vec3 uAuroraSecondary;
                $skyLinearDecl
                ${d.outDecl}
                $starHashHelper
                void main() {
                    vec3 d = normalize(vDir);
                    float elev = clamp(d.z, 0.0, 1.0);
                    vec3 col = mix(uHorizonColor, uZenithColor, pow(elev, 0.55));
                    float horizonMask = smoothstep(0.0, 0.04, d.z);
                    float sunDot = max(dot(d, normalize(uSunDir)), 0.0);
                    float sunDisc = smoothstep(0.9982, 0.9994, sunDot) * horizonMask;
                    $skyAtmosphereBody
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
                    ${d.outAssign} = vec4(linearToSrgb(finalLinear), uAlphaCutoff > 0.0 ? alpha : 1.0);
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

    private fun shadowMaskedFragmentShader(
        d: GlslDialect,
        isEs3: Boolean,
    ): String {
        val khrDeclsAndHelper =
            if (isEs3) {
                indentBlock(
                    """
                    uniform vec4 uKhrBaseXform;
                    uniform vec2 uKhrBaseRot;
                    vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
                        vec2 kuv = uv * xform.zw;
                        return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
                    }
                    """,
                    "            ",
                )
            } else {
                ""
            }
        val baseUvExpr = if (isEs3) "khrUv(vUv, uKhrBaseXform, uKhrBaseRot)" else "vUv"
        return """
            ${d.header}
            precision mediump float;
            ${d.vIn} vec2 vUv;
            uniform sampler2D uTex;
            uniform vec4 uColor;
            uniform float uTexFlipY;
            uniform float uAlphaCutoff;
            $khrDeclsAndHelper
            ${d.outDecl}
            void main() {
                vec2 baseUv = $baseUvExpr;
                vec2 sampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
                vec4 tex = ${d.texFn}(uTex, sampleUv);
                if (tex.a * uColor.a < uAlphaCutoff) discard;
                ${d.outAssign} = vec4(1.0);
            }
        """.trimIndent()
    }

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
            fragmentSource = shadowMaskedFragmentShader(d, isEs3),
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
            fragmentSource = shadowMaskedFragmentShader(d, isEs3 = true),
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
            fragmentSource = shadowMaskedFragmentShader(d, isEs3),
        )
    }

    fun godRaysShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val linearDecl = if (isEs3) "uniform float uLinearOutput;" else ""
        val linearHelper = if (isEs3) srgbToLinearSnippet("                ") else ""
        val rayColorExpr =
            if (isEs3) {
                "vec3 rayCol = (uLinearOutput > 0.5) ? srgbToLinear(uRayColor) : uRayColor;"
            } else {
                "vec3 rayCol = uRayColor;"
            }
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
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} vec2 vUv;
                uniform vec2 uSunScreenPos;
                uniform vec3 uRayColor;
                uniform float uRayStrength;
                uniform ${d.highp} float uTime;
                uniform float uAspect;
                $linearDecl
                ${d.outDecl}
                $linearHelper
                void main() {
                    vec2 delta = vUv - uSunScreenPos;
                    vec2 aspectDelta = vec2(delta.x * uAspect, delta.y);
                    float dist = length(aspectDelta);
                    float angle = atan(aspectDelta.y, aspectDelta.x);
                    // Layered crepuscular light shafts rotating gently with atmospheric drift
                    ${d.highp} float phase1 = angle * 11.0 + uTime * 0.22;
                    ${d.highp} float phase2 = angle * 23.0 - uTime * 0.15 + 1.3;
                    ${d.highp} float phase3 = angle * 7.0 + uTime * 0.09;
                    float shafts1 = sin(phase1) * 0.5 + 0.5;
                    float shafts2 = sin(phase2) * 0.5 + 0.5;
                    float shafts3 = cos(phase3) * 0.5 + 0.5;
                    float rayPattern = pow(shafts1 * 0.45 + shafts2 * 0.35 + shafts3 * 0.20, 2.2);
                    float radialDecay = exp(-dist * 2.15) * (0.45 + 0.95 * rayPattern);
                    float coreGlow = exp(-dist * 7.5) * 0.42;
                    float verticalMask = smoothstep(0.0, 0.28, vUv.y + 0.15);
                    float intensity = clamp((radialDecay + coreGlow) * verticalMask * uRayStrength * 0.52, 0.0, 0.85);
                    $rayColorExpr
                    ${d.outAssign} = vec4(rayCol * intensity, intensity);
                }
            """.trimIndent(),
        )
    }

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
                    vec3 offset = rightAxis * (aUv.x * uDropSize.x * sizeScale)
                                + upAxis * (aUv.y * uDropSize.y * sizeScale);
                    vec3 finalWorld = dropWorld + offset * nearKeep;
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
