package app.linkpoint.viewer.world.gles

import app.linkpoint.viewer.world.gles.GlesShaderCatalog.GlslDialect
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_GPU_BONES_ES2
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_GPU_BONES_ES3
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.MAX_POINT_LIGHTS_ES2
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.acesFilmSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.applyWaterFogSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.blinnPhongPointLightsSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.frameUniformsBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.indentBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.instanceUniformsBlock
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.linearToSrgbSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.litFogAndToneMapTailSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.maxPointLights
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.pointLightAttenuationSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.sampleShadowPcfSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.shadowUniformDeclsSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.skinningSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.srgbToLinearSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.tangentFrameSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.transformNormalSnippet
import app.linkpoint.viewer.world.gles.GlesShaderCatalog.uvTransformSnippet
import app.linkpoint.viewer.world.gles.GlesTerrainAndWaterShaders.evalPbrLightF0Snippet

internal object GlesLitShaders {
    fun primLitShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val viewProjDecl = if (isEs3) frameUniformsBlock("                ") else "uniform mat4 uViewProj;"
        val rawUvDecl = if (isEs3) "\n                ${d.vOut} vec2 vRawUv;" else ""
        val rawUvAssign = if (isEs3) "\n                    vRawUv = aUv;" else ""
        val tangentOutDecl = if (isEs3) "\n                ${d.vOut} vec4 vTangent;" else ""
        val tangentAssign =
            if (isEs3) {
                """
                    vec3 worldTan = mat3(uModel) * aTangent.xyz;
                    float worldTanLen = length(worldTan);
                    float tanSign = determinant(mat3(uModel)) < 0.0 ? -1.0 : 1.0;
                    vTangent = vec4(worldTanLen > 1e-5 ? (worldTan / worldTanLen) : vec3(0.0), aTangent.w * tanSign);
                """.trimIndent().prependIndent("                    ").let { "\n$it" }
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
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                ${d.attr} vec4 aTangent;
                $viewProjDecl
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;$rawUvDecl$tangentOutDecl
                ${transformNormalSnippet("                ")}
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(uModel, aNormal);$tangentAssign
                    ${uvTransformSnippet("                    ")}$rawUvAssign
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = isEs3, profile = profile),
        )
    }

    fun primLitInstancedShader(
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3 = true, profile = profile)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                ${d.attr} vec4 aTangent;
                ${frameUniformsBlock("                ")}
                ${instanceUniformsBlock("                ")}
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;
                ${d.vOut} vec2 vRawUv;
                ${d.vOut} vec4 vTangent;
                flat ${d.vOut} vec4 vInstanceColor;
                ${transformNormalSnippet("                ")}
                void main() {
                    highp mat4 model = uInstanceModels[gl_InstanceID];
                    vec4 wp = model * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(model, aNormal);
                    vec3 worldTan = mat3(model) * aTangent.xyz;
                    float worldTanLen = length(worldTan);
                    float tanSign = determinant(mat3(model)) < 0.0 ? -1.0 : 1.0;
                    vTangent = vec4(worldTanLen > 1e-5 ? (worldTan / worldTanLen) : vec3(0.0), aTangent.w * tanSign);
                    ${uvTransformSnippet("                    ")}
                    vRawUv = aUv;
                    vInstanceColor = uInstanceColors[gl_InstanceID];
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = true, profile = profile, instanced = true),
        )
    }

    fun primUnlitInstancedShader(
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3 = true, profile = profile)
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                ${frameUniformsBlock("                ")}
                ${instanceUniformsBlock("                ")}
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec2 vUv;
                flat ${d.vOut} vec4 vInstanceColor;
                void main() {
                    highp mat4 model = uInstanceModels[gl_InstanceID];
                    vec4 wp = model * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    ${uvTransformSnippet("                    ")}
                    vInstanceColor = uInstanceColors[gl_InstanceID];
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = primUnlitFragmentShader(isEs3 = true, profile = profile, instanced = true),
        )
    }

    fun primUnlitShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val vsViewProjDecl = if (isEs3) frameUniformsBlock("                ") else "uniform mat4 uViewProj;"
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                $vsViewProjDecl
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec2 vUv;
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    ${uvTransformSnippet("                    ")}
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = primUnlitFragmentShader(isEs3 = isEs3, profile = profile, instanced = false),
        )
    }

    private fun primUnlitFragmentShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
        instanced: Boolean = false,
    ): String {
        val d = GlslDialect(isEs3, profile)
        val useInstanceColor = isEs3 && instanced
        val colorVar = if (useInstanceColor) "vInstanceColor" else "uColor"
        val instanceColorInDecl = if (useInstanceColor) "\n                flat ${d.vIn} vec4 vInstanceColor;" else ""
        val colorUniformDecl = if (useInstanceColor) "" else "\n                uniform vec4 uColor;"
        val emitFragMaterial = isEs3 && profile == GlesShaderProfile.STANDARD
        val fsFrameDecls =
            if (isEs3) {
                frameUniformsBlock("                ")
            } else {
                indentBlock(
                    """
                    uniform vec3 uFogColor;
                    uniform float uFogDensity;
                    uniform float uFogHeightFalloff;
                    uniform float uBloomStrength;
                    uniform float uToneMapEnabled;
                    uniform ${d.highp} float uWaterHeight;
                    uniform vec3 uWaterFogColor;
                    uniform float uWaterFogDensity;
                    uniform float uWaterFogKS;
                    uniform float uSuppressUnderwaterCamFog;
                    uniform ${d.highp} vec3 uCameraPos;
                    """,
                    "                ",
                )
            }
        val unlitColorHelpers =
            if (isEs3) {
                indentBlock(
                    """
                    ${srgbToLinearSnippet("                    ")}
                    ${linearToSrgbSnippet("                    ")}
                    ${applyWaterFogSnippet(d.highp, "                    ", linearSpace = true)}
                    """,
                    "                ",
                )
            } else {
                applyWaterFogSnippet(d.highp, "                ", linearSpace = false)
            }
        val unlitColorBody =
            if (isEs3) {
                indentBlock(
                    """
                    vec3 col;
                    if (uColorTexLinear.x > 0.5) {
                        vec3 baseLin = srgbToLinear(tex.rgb) * srgbToLinear($colorVar.rgb);
                        col = baseLin * (1.0 + uGlow * (0.65 + uBloomStrength * 0.55));
                    } else {
                        vec3 baseLin = tex.rgb * srgbToLinear($colorVar.rgb);
                        col = baseLin * (1.0 + uGlow * (0.65 + uBloomStrength * 0.55));
                    }
                    if (vWorldPos.z <= uWaterHeight && uSuppressUnderwaterCamFog < 0.5) {
                        col = applyWaterFog(col, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                    } else if (uCameraPos.z > uWaterHeight || uSuppressUnderwaterCamFog > 0.5) {
                        ${d.highp} float dist = length(vWorldPos - uCameraPos);
                        ${d.highp} float fogCamZ = uSuppressUnderwaterCamFog > 0.5 ? max(uCameraPos.z, uWaterHeight) : uCameraPos.z;
                        float heightAtten = exp(-max(vWorldPos.z - fogCamZ, 0.0) * max(uFogHeightFalloff, 0.0));
                        float fogFactor = clamp((1.0 - exp(-max(dist - 44.0, 0.0) * max(uFogDensity * 0.8, 0.0012))) * heightAtten, 0.0, 0.65);
                        col = mix(col, srgbToLinear(uFogColor), clamp(fogFactor, 0.0, 1.0));
                    } else {
                        ${d.highp} float tWater = clamp((uWaterHeight - uCameraPos.z) / max(vWorldPos.z - uCameraPos.z, 1e-5), 0.0, 1.0);
                        ${d.highp} vec3 surfacePos = mix(uCameraPos, vWorldPos, tWater);
                        ${d.highp} float airDist = length(vWorldPos - surfacePos);
                        float heightAtten = exp(-max(vWorldPos.z - uWaterHeight, 0.0) * max(uFogHeightFalloff, 0.0));
                        float fogFactor = clamp((1.0 - exp(-max(airDist - 44.0, 0.0) * max(uFogDensity * 0.8, 0.0012))) * heightAtten, 0.0, 0.65);
                        vec3 aboveCol = mix(col, srgbToLinear(uFogColor), clamp(fogFactor, 0.0, 1.0));
                        col = applyWaterFog(aboveCol, surfacePos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                    }
                    if (uToneMapEnabled > 0.5) col = linearToSrgb(acesFilm(col));
                    if (uPremulAlpha > 0.5) col *= base.a;
                    ${d.outAssign} = vec4(col, base.a);${if (emitFragMaterial) "\n                    fragMaterial = vec2(1.0, 0.0);" else ""}
                    """,
                    "                    ",
                )
            } else {
                indentBlock(
                    """
                    vec3 col = base.rgb * (1.0 + uGlow * (0.65 + uBloomStrength * 0.55));
                    if (vWorldPos.z <= uWaterHeight && uSuppressUnderwaterCamFog < 0.5) {
                        col = applyWaterFog(col, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                    } else if (uCameraPos.z > uWaterHeight || uSuppressUnderwaterCamFog > 0.5) {
                        ${d.highp} float dist = length(vWorldPos - uCameraPos);
                        ${d.highp} float fogCamZ = uSuppressUnderwaterCamFog > 0.5 ? max(uCameraPos.z, uWaterHeight) : uCameraPos.z;
                        float heightAtten = exp(-max(vWorldPos.z - fogCamZ, 0.0) * max(uFogHeightFalloff, 0.0));
                        float fogFactor = clamp((1.0 - exp(-max(dist - 44.0, 0.0) * max(uFogDensity * 0.8, 0.0012))) * heightAtten, 0.0, 0.65);
                        col = mix(col, uFogColor, clamp(fogFactor, 0.0, 1.0));
                    } else {
                        ${d.highp} float tWater = clamp((uWaterHeight - uCameraPos.z) / max(vWorldPos.z - uCameraPos.z, 1e-5), 0.0, 1.0);
                        ${d.highp} vec3 surfacePos = mix(uCameraPos, vWorldPos, tWater);
                        ${d.highp} float airDist = length(vWorldPos - surfacePos);
                        float heightAtten = exp(-max(vWorldPos.z - uWaterHeight, 0.0) * max(uFogHeightFalloff, 0.0));
                        float fogFactor = clamp((1.0 - exp(-max(airDist - 44.0, 0.0) * max(uFogDensity * 0.8, 0.0012))) * heightAtten, 0.0, 0.65);
                        vec3 aboveCol = mix(col, uFogColor, clamp(fogFactor, 0.0, 1.0));
                        col = applyWaterFog(aboveCol, surfacePos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                    }
                    if (uToneMapEnabled > 0.5) col = acesFilm(col);
                    if (uPremulAlpha > 0.5) col *= base.a;
                    ${d.outAssign} = vec4(col, base.a);
                    """,
                    "                    ",
                )
            }
        return """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                ${d.vIn} vec2 vUv;$instanceColorInDecl
                $fsFrameDecls
                uniform sampler2D uTex;
                uniform float uTexFlipY;
                ${if (isEs3) "uniform vec2 uColorTexLinear;" else ""}$colorUniformDecl
                uniform float uAlphaCutoff;
                uniform float uGlow;
                uniform float uPremulAlpha;
                ${
            when {
                emitFragMaterial -> "layout(location = 0) out vec4 fragColor;\n                layout(location = 1) out vec2 fragMaterial;"
                isEs3 -> "layout(location = 0) out vec4 fragColor;"
                else -> d.outDecl
            }
        }
                ${acesFilmSnippet("                ")}
                $unlitColorHelpers
                void main() {
                    vec2 sampleUv = vec2(vUv.x, mix(vUv.y, 1.0 - vUv.y, uTexFlipY));
                    vec4 tex = ${d.texFn}(uTex, sampleUv);
                    ${if (isEs3) "if (vWorldPos.z < uWaterClipZ) discard;" else ""}
                    vec4 base = tex * $colorVar;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    $unlitColorBody
                }
        """.trimIndent()
    }

    fun riggedMeshShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val maxBones = if (isEs3) MAX_GPU_BONES_ES3 else MAX_GPU_BONES_ES2
        val viewProjAndBoneDecls =
            if (isEs3) {
                indentBlock(
                    """
                    ${frameUniformsBlock("                    ")}
                    layout(std140) uniform BoneUniforms {
                        highp mat4 uBones[$maxBones];
                    };
                    """,
                    "                ",
                )
            } else {
                indentBlock(
                    """
                    uniform mat4 uViewProj;
                    uniform mat4 uBones[$maxBones];
                    """,
                    "                ",
                )
            }
        val rawUvDecl = if (isEs3) "\n                ${d.vOut} vec2 vRawUv;" else ""
        val rawUvAssign = if (isEs3) "\n                    vRawUv = aUv;" else ""
        val tangentOutDecl = if (isEs3) "\n                ${d.vOut} vec4 vTangent;" else ""
        val tangentAssign =
            if (isEs3) {
                """
                    vec3 skinnedTan = mat3(skinMat) * aTangent.xyz;
                    vec3 worldTan = mat3(uModel) * skinnedTan;
                    float worldTanLen = length(worldTan);
                    float tanSign = (determinant(mat3(skinMat)) * determinant(mat3(uModel))) < 0.0 ? -1.0 : 1.0;
                    vTangent = vec4(worldTanLen > 1e-5 ? (worldTan / worldTanLen) : vec3(0.0), aTangent.w * tanSign);
                """.trimIndent().prependIndent("                    ").let { "\n$it" }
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
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                ${d.attr} vec4 aJoints;
                ${d.attr} vec4 aWeights;
                ${d.attr} vec4 aTangent;
                $viewProjAndBoneDecls
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;$rawUvDecl$tangentOutDecl
                ${transformNormalSnippet("                ")}
                void main() {
                    ${skinningSnippet(maxBones, "                    ")}
                    vec3 skinnedNrm = transformNormal(skinMat, aNormal);
                    vec4 wp = uModel * vec4(skinnedPos, 1.0);
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(uModel, skinnedNrm);$tangentAssign
                    ${uvTransformSnippet("                    ")}$rawUvAssign
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = isEs3, profile = profile),
        )
    }

    fun avatarSilhouetteShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val maxBones = if (isEs3) MAX_GPU_BONES_ES3 else MAX_GPU_BONES_ES2
        val viewProjAndBoneDecls =
            if (isEs3) {
                indentBlock(
                    """
                    ${frameUniformsBlock("                    ")}
                    layout(std140) uniform BoneUniforms {
                        highp mat4 uBones[$maxBones];
                    };
                    """,
                    "                ",
                )
            } else {
                indentBlock(
                    """
                    uniform mat4 uViewProj;
                    uniform mat4 uBones[$maxBones];
                    """,
                    "                ",
                )
            }
        val fsCameraDecl =
            if (isEs3) {
                frameUniformsBlock("                ")
            } else {
                "uniform ${d.highp} vec3 uCameraPos;"
            }
        val linearDecl = if (isEs3) "uniform float uLinearOutput;" else ""
        val linearHelper = if (isEs3) srgbToLinearSnippet("                ") else ""
        val linearDecode =
            if (isEs3) {
                indentBlock(
                    """
                    vec3 fillRgb = (uLinearOutput > 0.5) ? srgbToLinear(uFillColor.rgb) : uFillColor.rgb;
                    vec3 silRgb = (uLinearOutput > 0.5) ? srgbToLinear(uSilhouetteColor.rgb) : uSilhouetteColor.rgb;
                    """,
                    "                    ",
                )
            } else {
                indentBlock(
                    """
                    vec3 fillRgb = uFillColor.rgb;
                    vec3 silRgb = uSilhouetteColor.rgb;
                    """,
                    "                    ",
                )
            }
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                ${d.vertPrecisionPreamble("                ")}
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                ${d.attr} vec4 aJoints;
                ${d.attr} vec4 aWeights;
                $viewProjAndBoneDecls
                uniform mat4 uModel;
                uniform ${d.highp} vec4 uRevealParams;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${transformNormalSnippet("                ")}
                void main() {
                    vec3 localPos = aPosition;
                    vec3 localNrm = aNormal;
                    if (uRevealParams.w > 0.5) {
                        ${skinningSnippet(maxBones, "                        ")}
                        localPos = skinnedPos;
                        localNrm = transformNormal(skinMat, aNormal);
                    }
                    vec3 worldNrm = transformNormal(uModel, localNrm);
                    vec4 wp = uModel * vec4(localPos, 1.0);
                    if (uRevealParams.z > 0.0) {
                        wp.xyz += worldNrm * uRevealParams.z;
                    }
                    vWorldPos = wp.xyz;
                    vNormal = worldNrm;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                ${d.vIn} vec3 vNormal;
                $fsCameraDecl
                uniform vec4 uSilhouetteColor;
                uniform vec4 uFillColor;
                uniform vec4 uSilhouetteParams;
                uniform ${d.highp} vec4 uRevealParams;
                uniform float uPremulAlpha;
                $linearDecl
                ${d.outDecl}
                $linearHelper
                void main() {
                    $linearDecode
                    bool lightweight = uSilhouetteParams.z > 0.5;
                    if (lightweight) {
                        vec3 flatRgb = mix(fillRgb, silRgb, 0.35);
                        float flatAlpha = clamp(uFillColor.a + 0.14, 0.18, 0.55);
                        if (uPremulAlpha > 0.5) flatRgb *= flatAlpha;
                        ${d.outAssign} = vec4(flatRgb, flatAlpha);
                        return;
                    }
                    ${d.highp} float distAboveSweep = vWorldPos.z - uRevealParams.x;
                    if (distAboveSweep < 0.0) discard;
                    float nLen = length(vNormal);
                    vec3 unitN = nLen > 1e-5 ? (vNormal / nLen) : vec3(0.0, 0.0, 1.0);
                    ${d.highp} vec3 toCam = uCameraPos - vWorldPos;
                    ${d.highp} float camLen = length(toCam);
                    vec3 viewDir = camLen > 1e-5 ? (toCam / camLen) : vec3(0.0, 0.0, 1.0);
                    float ndv = clamp(abs(dot(unitN, viewDir)), 0.0, 1.0);
                    float fresnel = pow(1.0 - ndv, max(uSilhouetteParams.x, 0.5));
                    float pulse = 0.90 + 0.10 * sin(uSilhouetteParams.w);
                    float rim = clamp(fresnel * uSilhouetteParams.y * pulse, 0.0, 1.8);
                    float edgeWidth = max(uRevealParams.y, 0.02);
                    float scanBand = 0.0;
                    if (uRevealParams.x > -100000.0) {
                        scanBand = (1.0 - smoothstep(0.0, edgeWidth, distAboveSweep)) * 1.35;
                    }
                    vec3 scanRgb = mix(silRgb, vec3(1.0, 1.0, 1.0), 0.55);
                    float alpha = clamp(uFillColor.a + rim * uSilhouetteColor.a * 0.72 + scanBand * 0.65, 0.0, 0.96);
                    vec3 rgb = fillRgb + silRgb * rim + scanRgb * scanBand;
                    if (uPremulAlpha > 0.5) rgb *= alpha;
                    ${d.outAssign} = vec4(rgb, alpha);
                }
            """.trimIndent(),
        )
    }

    private fun litFragmentShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
        instanced: Boolean = false,
    ): String {
        val d = GlslDialect(isEs3, profile)
        if (!isEs3) {
            return """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                ${d.vIn} vec3 vNormal;
                ${d.vIn} vec2 vUv;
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
                uniform float uBloomStrength;
                uniform float uToneMapEnabled;
                uniform ${d.highp} float uWaterHeight;
                uniform vec3 uWaterFogColor;
                uniform float uWaterFogDensity;
                uniform float uWaterFogKS;
                uniform float uSuppressUnderwaterCamFog;
                uniform ${d.highp} vec3 uCameraPos;
                uniform sampler2D uTex;
                uniform float uTexFlipY;
                uniform vec4 uKhrBaseXform;
                uniform vec2 uKhrBaseRot;
                uniform vec4 uColor;
                uniform float uAlphaCutoff;
                uniform float uGlow;
                uniform float uFullbright;
                uniform vec3 uEmissiveFactor;
                uniform float uEmissiveMask;
                uniform float uPremulAlpha;
                ${acesFilmSnippet("                ")}
                ${pointLightAttenuationSnippet("                ")}
                ${applyWaterFogSnippet(d.highp, "                ", linearSpace = false)}
                vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
                    vec2 kuv = uv * xform.zw;
                    return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
                }
                void main() {
                    vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);
                    vec2 sampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
                    vec4 tex = ${d.texFn}(uTex, sampleUv);
                    vec4 base = tex * uColor;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    vec3 n = normalize(vNormal);
                    if (!gl_FrontFacing) n = -n;
                    vec3 lDir = normalize(uLightDir);
                    ${d.highp} vec3 toCam = uCameraPos - vWorldPos;
                    ${d.highp} float dist = length(toCam);
                    vec3 viewDir = toCam / max(dist, 0.001);
                    float ndl = max(dot(n, lDir), 0.0);
                    float hemi = 0.5 + 0.5 * n.z;
                    vec3 accum = uAmbientColor * mix(0.74, 1.14, hemi) + uLightColor * ndl;
                    ${blinnPhongPointLightsSnippet(d.highp, MAX_POINT_LIGHTS_ES2, "                    ")}
                    vec3 shaded = base.rgb * accum;
                    vec3 emissive = uEmissiveFactor;
                    if (uEmissiveMask > 0.5) {
                        emissive += base.rgb * tex.a;
                    }
                    vec3 lit = mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0)) + emissive + base.rgb * (uGlow * (0.85 + uBloomStrength * 0.55));
                    ${litFogAndToneMapTailSnippet(d.highp, d.outAssign, "                    ")}
                }
            """.trimIndent()
        }
        val constrained = profile == GlesShaderProfile.CONSTRAINED
        val maxEs3PointLights = maxPointLights(isEs3 = true, profile = profile)
        val clearcoatSheenUniformDecls =
            if (constrained) {
                ""
            } else {
                "\n            uniform vec2 uClearCoatParams;\n            uniform vec4 uSheenParams;"
            }
        val subsurfaceUniformDecls =
            if (constrained) {
                ""
            } else {
                "\n            uniform vec2 uSubsurfaceParams;\n            uniform vec3 uSubsurfaceColor;"
            }
        val transmissionUniformDecls =
            if (constrained) {
                ""
            } else {
                "\n            uniform sampler2D uRefractColorTex;" +
                    "\n            uniform sampler2D uTransmissionThicknessMap;" +
                    "\n            uniform vec4 uTransmissionParams;" +
                    "\n            uniform vec3 uVolumeAbsorption;" +
                    "\n            uniform vec4 uTransmissionMapParams;" +
                    "\n            uniform vec4 uKhrTransmissionXform;" +
                    "\n            uniform vec2 uKhrTransmissionRot;" +
                    "\n            uniform vec4 uKhrThicknessXform;" +
                    "\n            uniform vec2 uKhrThicknessRot;"
            }
        val probeAndMirrorUniformDecls =
            if (constrained) {
                ""
            } else {
                "\n            ${GlesSkyIblShaderSnippets.localProbeUniformsDeclsSnippet("            ")}\n            ${GlesSkyIblShaderSnippets.planarMirrorUniformsDeclsSnippet("            ")}"
            }
        val fragMaterialDecl =
            if (constrained) {
                ""
            } else {
                "\n            layout(location = 1) out vec2 fragMaterial;"
            }
        val clearcoatSheenHelpers =
            if (constrained) {
                ""
            } else {
                "\n\n" +
                    indentBlock(
                        """
            float sheenDirectionalAlbedo(float x, float r) {
                float r2 = r * r;
                return clamp(0.157 + (1.0 - x) * (0.45 + 0.35 * (1.0 - r2)), 0.0, 1.0);
            }

            vec3 evalClearcoatLight(vec3 N, vec3 V, vec3 L, vec3 radiance, float clearcoat, float ccRoughness, out float ccF) {
                ccF = 0.0;
                float NdotL = max(dot(N, L), 0.0);
                if (NdotL <= 0.0) return vec3(0.0);
                vec3 H = normalize(V + L);
                float NdotV = max(dot(N, V), 0.001);
                float NdotH = max(dot(N, H), 0.0);
                float HdotV = max(dot(H, V), 0.0);
                float F = 0.04 + 0.96 * pow(1.0 - HdotV, 5.0);
                ccF = F * clearcoat;
                float a = ccRoughness * ccRoughness;
                float a2 = max(a * a, 0.0001);
                float denomD = NdotH * NdotH * (a2 - 1.0) + 1.0;
                float D = a2 / max(3.14159265 * denomD * denomD, 0.0001);
                float k = (ccRoughness + 1.0) * (ccRoughness + 1.0) * 0.125;
                float gV = NdotV / (NdotV * (1.0 - k) + k);
                float gL = NdotL / (NdotL * (1.0 - k) + k);
                float G = gV * gL;
                float spec = (D * G * ccF) / max(4.0 * NdotV * NdotL, 0.001);
                return vec3(spec) * radiance * NdotL;
            }

            vec3 evalSheenLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 sheenColor, float sheenRoughness, float sheenMax, out float sheenScale) {
                sheenScale = 1.0;
                float NdotL = max(dot(N, L), 0.0);
                if (NdotL <= 0.0) return vec3(0.0);
                vec3 H = normalize(V + L);
                float NdotV = max(dot(N, V), 0.001);
                float NdotH = max(dot(N, H), 0.0);
                float alpha = sheenRoughness * sheenRoughness;
                float invAlpha = 1.0 / max(alpha, 0.0049);
                float cos2h = NdotH * NdotH;
                float sin2h = max(1.0 - cos2h, 0.0078125);
                float D = (2.0 + invAlpha) * pow(sin2h, invAlpha * 0.5) / (2.0 * 3.14159265);
                float Vneubelt = 1.0 / max(4.0 * (NdotL + NdotV - NdotL * NdotV), 0.001);
                float maxE = max(sheenDirectionalAlbedo(NdotV, sheenRoughness), sheenDirectionalAlbedo(NdotL, sheenRoughness));
                sheenScale = clamp(1.0 - sheenMax * maxE, 0.0, 1.0);
                return sheenColor * (D * Vneubelt) * radiance * NdotL;
            }

            vec3 applyClearcoatSheen(
                vec3 baseLight,
                vec3 N,
                vec3 ccN,
                vec3 V,
                vec3 L,
                vec3 radiance,
                float clearcoat,
                float ccRoughness,
                vec3 sheenColor,
                float sheenRoughness,
                float sheenMax
            ) {
                vec3 layer = baseLight;
                if (sheenMax > 0.001) {
                    float sheenScale;
                    vec3 sheenLight = evalSheenLight(N, V, L, radiance, sheenColor, sheenRoughness, sheenMax, sheenScale);
                    layer = layer * sheenScale + sheenLight;
                }
                if (clearcoat > 0.001) {
                    float ccF;
                    vec3 ccLight = evalClearcoatLight(ccN, V, L, radiance, clearcoat, ccRoughness, ccF);
                    layer = layer * (1.0 - ccF) + ccLight;
                }
                return layer;
            }

            vec3 evalPbrLightLayered(
                vec3 N,
                vec3 ccN,
                vec3 V,
                vec3 L,
                vec3 radiance,
                vec3 albedo,
                float metallic,
                float roughness,
                vec3 F0,
                float clearcoat,
                float ccRoughness,
                vec3 sheenColor,
                float sheenRoughness,
                float sheenMax
            ) {
                vec3 layer = evalPbrLightF0(N, V, L, radiance, albedo, metallic, roughness, F0);
                if (sheenMax > 0.001 || clearcoat > 0.001) {
                    layer = applyClearcoatSheen(layer, N, ccN, V, L, radiance, clearcoat, ccRoughness, sheenColor, sheenRoughness, sheenMax);
                }
                return layer;
            }
                        """,
                        "            ",
                    ).let { "            $it" }
            }
        val outMaterialDecls =
            if (constrained) {
                ""
            } else {
                "\n                float outRoughness = 1.0;\n                float outMetallic = 0.0;"
            }
        val clearcoatSheenLocals =
            if (constrained) {
                ""
            } else {
                "\n                    float clearcoat = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uClearCoatParams.x, 0.0, 1.0);" +
                    "\n                    float clearcoatRoughness = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uClearCoatParams.y, 0.04, 1.0);" +
                    "\n                    vec3 sheenColor = (uLegacySpecularMode > 0.5) ? vec3(0.0) : clamp(uSheenParams.rgb, vec3(0.0), vec3(1.0));" +
                    "\n                    float sheenRoughness = (uLegacySpecularMode > 0.5) ? 0.0 : clamp(uSheenParams.a, 0.07, 1.0);" +
                    "\n                    float sheenMax = max(sheenColor.r, max(sheenColor.g, sheenColor.b));"
            }
        val outMaterialAssigns =
            if (constrained) {
                ""
            } else {
                "\n                    outRoughness = roughness;" +
                    "\n                    outMetallic = metallic;" +
                    "\n                    if (clearcoat > 0.001) {" +
                    "\n                        outRoughness = mix(roughness, min(roughness, clearcoatRoughness), clearcoat);" +
                    "\n                        if (clearcoatRoughness < roughness) {" +
                    "\n                            outMetallic *= (1.0 - clearcoat);" +
                    "\n                        }" +
                    "\n                    }"
            }
        val sunClearcoatSheenBlock =
            if (constrained) {
                ""
            } else {
                "\n" +
                    """
                    if (sheenMax > 0.001 || clearcoat > 0.001) {
                        direct = applyClearcoatSheen(
                            direct,
                            n,
                            geomN,
                            viewDir,
                            lDir,
                            sunRadiance,
                            clearcoat,
                            clearcoatRoughness,
                            sheenColor,
                            sheenRoughness,
                            sheenMax
                        );
                    }
                    """.trimIndent().prependIndent("                    ")
            }
        val pointLightPbrEval =
            if (constrained) {
                """
                            direct += evalPbrLightF0(
                                n,
                                viewDir,
                                pDir,
                                uLightColorInt[i].rgb * (att * 2.2),
                                albedoLin,
                                metallic,
                                roughness,
                                F0
                            );
                """.trimIndent().prependIndent("                            ").trimStart()
            } else {
                """
                            direct += evalPbrLightLayered(
                                n,
                                geomN,
                                viewDir,
                                pDir,
                                uLightColorInt[i].rgb * (att * 2.2),
                                directDiffuseAlbedo,
                                metallic,
                                roughness,
                                F0,
                                clearcoat,
                                clearcoatRoughness,
                                sheenColor,
                                sheenRoughness,
                                sheenMax
                            );
                """.trimIndent().prependIndent("                            ").trimStart()
            }
        val spotProjectorExtraArgs =
            if (constrained) {
                ""
            } else {
                ",\n                        geomN,\n                        clearcoat,\n                        clearcoatRoughness,\n                        sheenColor,\n                        sheenRoughness,\n                        sheenMax"
            }
        val probeAndMirrorHelpers =
            if (constrained) {
                ""
            } else {
                "\n\n" +
                    GlesSkyIblShaderSnippets.localProbeBoxProjectionSnippet("            ") +
                    "\n\n" +
                    GlesSkyIblShaderSnippets.planarMirrorRadianceHelperSnippet("            ")
            }
        val probeMirrorAndLayeredEnvBlock =
            if (constrained) {
                "vec3 envCombined = envDiff + envSpec;"
            } else {
                indentBlock(
                    """
                    float baseProbeBlend;
                    vec3 baseProbeRad = sampleLocalProbeRadiance(reflDir, roughness, baseProbeBlend);
                    if (baseProbeBlend > 0.001) {
                        envSpec = mix(envSpec, baseProbeRad * (F0 * brdf.x + brdf.y) * ao, baseProbeBlend);
                    }
                    ${GlesSkyIblShaderSnippets.planarMirrorCompositeSnippet("                    ")}
                    vec3 envCombined = envDiff + envSpec;
                    if (sheenMax > 0.001) {
                        float sheenEnvE = sheenDirectionalAlbedo(ndv, sheenRoughness);
                        float sheenEnvScale = clamp(1.0 - sheenMax * sheenEnvE, 0.0, 1.0);
                        float sheenSampleRoughness = mix(0.5, 1.0, sheenRoughness);
                        vec3 sheenIrr = (uIblParams.x > 0.5)
                            ? (textureLod(uIblEnvMap, reflDir, sheenSampleRoughness * uIblMaxMip).rgb * iblScale * ao)
                            : ambEnv;
                        float sheenProbeBlend;
                        vec3 sheenProbeRad = sampleLocalProbeRadiance(reflDir, sheenSampleRoughness, sheenProbeBlend);
                        if (sheenProbeBlend > 0.001) {
                            sheenIrr = mix(sheenIrr, sheenProbeRad * ao, sheenProbeBlend);
                        }
                        envCombined = envCombined * sheenEnvScale + sheenColor * sheenEnvE * sheenIrr;
                    }
                    if (clearcoat > 0.001) {
                        float ccNdv = max(dot(geomN, viewDir), 0.0);
                        float ccFenv = (0.04 + 0.96 * pow(1.0 - ccNdv, 5.0)) * clearcoat;
                        vec3 ccReflDir = reflect(-viewDir, geomN);
                        vec2 ccBrdf = texture(uBrdfLut, vec2(clamp(ccNdv, 0.0, 1.0), clearcoatRoughness)).rg;
                        vec3 ccPrefiltered = textureLod(uIblEnvMap, ccReflDir, clearcoatRoughness * uIblMaxMip).rgb;
                        vec3 ccEnvRad = (uIblParams.x > 0.5) ? (ccPrefiltered * iblScale) : vec3(0.0);
                        float ccProbeBlend;
                        vec3 ccProbeRad = sampleLocalProbeRadiance(ccReflDir, clearcoatRoughness, ccProbeBlend);
                        if (ccProbeBlend > 0.001) {
                            ccEnvRad = mix(ccEnvRad, ccProbeRad, ccProbeBlend);
                        }
                        if (envMirrorBlend > 0.001) {
                            vec3 ccMirrorRad = samplePlanarMirrorRadiance(envMirrorBaseUv, clearcoatRoughness, envMirrorStrength);
                            ccEnvRad = mix(ccEnvRad, ccMirrorRad, envMirrorBlend);
                        }
                        vec3 ccEnvSpec = ccEnvRad * (0.04 * ccBrdf.x + ccBrdf.y) * clearcoat * ao;
                        envCombined = envCombined * (1.0 - ccFenv) + ccEnvSpec;
                    }
                    """,
                    "                    ",
                )
            }
        val legacyMirrorBlock =
            if (constrained) {
                ""
            } else {
                "\n                    ${GlesSkyIblShaderSnippets.legacyPlanarMirrorCompositeSnippet("                    ")}"
            }
        val subsurfaceHelpers =
            if (constrained) {
                ""
            } else {
                "\n\n" +
                    indentBlock(
                        """
            vec3 evalSkinSubsurface(
                vec3 N,
                vec3 V,
                vec3 L,
                vec3 lightColor,
                vec3 albedo,
                vec3 sssColor,
                float thickness,
                float power
            ) {
                float rawNdotL = dot(N, L);
                float wrap = 0.5 * thickness;
                float wrappedNdotL = clamp((rawNdotL + wrap) / (1.0 + wrap), 0.0, 1.0);
                float standardNdotL = max(rawNdotL, 0.0);
                float wrapDelta = max(wrappedNdotL - standardNdotL, 0.0);
                vec3 wrapTerm = sssColor * albedo * (wrapDelta * thickness);
                float backScatter = pow(clamp(dot(V, -L), 0.0, 1.0), max(power, 1.0)) * (1.0 - thickness);
                float rimScatter = pow(1.0 - max(dot(N, V), 0.0), 2.0) * wrappedNdotL * thickness * 0.25;
                float backlitScale = max(thickness, 0.25);
                vec3 backlitTerm = sssColor * ((backScatter + rimScatter) * backlitScale * 0.65);
                return lightColor * (wrapTerm + backlitTerm);
            }
                        """,
                        "            ",
                    ).let { "            $it" }
            }
        val pbrSunSubsurfaceBlock =
            if (constrained) {
                ""
            } else {
                "\n" +
                    """
                    if (uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001) {
                        float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);
                        float sssPower = max(uSubsurfaceParams.y, 1.0);
                        vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));
                        direct += evalSkinSubsurface(
                            n,
                            viewDir,
                            lDir,
                            sunRadiance,
                            albedoLin,
                            sssColor,
                            sssThickness,
                            sssPower
                        ) * (1.0 - metallic);
                    }
                    """.trimIndent().prependIndent("                    ")
            }
        val pbrPointLightSubsurfaceBlock =
            if (constrained) {
                ""
            } else {
                "\n" +
                    """
                            if (uSubsurfaceParams.x > 0.001 || uSubsurfaceParams.y > 0.001) {
                                direct += evalSkinSubsurface(
                                    n,
                                    viewDir,
                                    pDir,
                                    uLightColorInt[i].rgb * (att * 2.2),
                                    albedoLin,
                                    max(uSubsurfaceColor, vec3(0.0)),
                                    clamp(uSubsurfaceParams.x, 0.0, 1.0),
                                    max(uSubsurfaceParams.y, 1.0)
                                ) * (1.0 - metallic);
                            }
                    """.trimIndent().prependIndent("                            ")
            }
        val spotProjectorDiffuseExtraArgs =
            if (constrained) {
                ""
            } else {
                ", viewDir"
            }
        val transmissionHelpers =
            if (constrained) {
                ""
            } else {
                "\n\n" +
                    indentBlock(
                        """
            vec3 sampleRefractColorLinear(highp vec2 uv) {
                vec3 raw = texture(uRefractColorTex, uv).rgb;
                return (uToneMapEnabled > 0.5) ? srgbToLinear(clamp(raw, 0.0, 1.0)) : max(raw, vec3(0.0));
            }
                        """,
                        "            ",
                    ).let { "            $it" }
            }
        val directDiffuseAlbedoExpr =
            if (constrained) {
                "albedoLin"
            } else {
                "directDiffuseAlbedo"
            }
        val pbrTransmissionSampleBlock =
            if (constrained) {
                ""
            } else {
                "\n" +
                    """
                    float transmission = 0.0;
                    float volumeThickness = 0.0;
                    float transmissionFallbackAlpha = 1.0;
                    if (uLegacySpecularMode <= 0.5 && uTransmissionParams.x > 0.001) {
                        transmission = clamp(uTransmissionParams.x, 0.0, 1.0);
                        volumeThickness = max(uTransmissionParams.y, 0.0);
                        if (uTransmissionMapParams.x > 0.5 && uTransmissionMapParams.z > 0.5) {
                            float ttMask = floor(uTransmissionMapParams.z + 0.5);
                            if (mod(ttMask, 2.0) > 0.5) {
                                vec2 trUv = khrUv(vUv, uKhrTransmissionXform, uKhrTransmissionRot);
                                vec2 trSampleUv = vec2(trUv.x, mix(trUv.y, 1.0 - trUv.y, uTransmissionMapParams.y));
                                transmission *= texture(uTransmissionThicknessMap, trSampleUv).r;
                            }
                            if (ttMask >= 1.5) {
                                vec2 thUv = khrUv(vUv, uKhrThicknessXform, uKhrThicknessRot);
                                vec2 thSampleUv = vec2(thUv.x, mix(thUv.y, 1.0 - thUv.y, uTransmissionMapParams.y));
                                volumeThickness *= texture(uTransmissionThicknessMap, thSampleUv).g;
                            }
                        }
                        transmission *= (1.0 - metallic);
                        if (transmission > 0.001 && uTransmissionParams.z <= 0.5) {
                            transmissionFallbackAlpha = clamp(base.a * (1.0 - transmission * 0.85), 0.12, 1.0);
                            base.a = transmissionFallbackAlpha;
                            gFogInscatterAlpha *= transmissionFallbackAlpha;
                        }
                    }
                    vec3 directDiffuseAlbedo = albedoLin * ((1.0 - transmission) * transmissionFallbackAlpha);
                    """.trimIndent().prependIndent("                    ")
            }
        val pbrTransmissionBlock =
            if (constrained) {
                ""
            } else {
                "\n" +
                    """
                    if (transmission > 0.001) {
                        float eta = 1.0 / clampedIor;
                        vec3 refractDir = refract(-viewDir, n, eta);
                        if (dot(refractDir, refractDir) < 0.0001) {
                            refractDir = -viewDir;
                        } else {
                            refractDir = normalize(refractDir);
                        }
                        float effectiveThickness = max(volumeThickness, 0.01);
                        vec3 transmittance = exp(-max(uVolumeAbsorption, vec3(0.0)) * effectiveThickness);
                        vec3 transmissionTint = albedoLin * transmittance;
                        vec3 transmittedColor;
                        if (uTransmissionParams.z > 0.5) {
                            float rayDist = (volumeThickness > 0.001)
                                ? min(volumeThickness, 2.0)
                                : (0.12 * clamp(clampedIor - 1.0, 0.0, 1.5));
                            highp vec4 refractClip = uViewProj * vec4(vWorldPos + refractDir * rayDist, 1.0);
                            highp vec2 refractUv = clamp(
                                refractClip.xy / max(refractClip.w, 1e-4) * 0.5 + 0.5,
                                vec2(0.002),
                                vec2(0.998)
                            );
                            vec3 refractedScene = sampleRefractColorLinear(refractUv);
                            if (roughness > 0.08) {
                                float blurStep = roughness * roughness * 0.012;
                                vec3 blurAccum = refractedScene * 0.4;
                                blurAccum += sampleRefractColorLinear(clamp(refractUv + vec2(blurStep, 0.0), vec2(0.002), vec2(0.998))) * 0.15;
                                blurAccum += sampleRefractColorLinear(clamp(refractUv - vec2(blurStep, 0.0), vec2(0.002), vec2(0.998))) * 0.15;
                                blurAccum += sampleRefractColorLinear(clamp(refractUv + vec2(0.0, blurStep), vec2(0.002), vec2(0.998))) * 0.15;
                                blurAccum += sampleRefractColorLinear(clamp(refractUv - vec2(0.0, blurStep), vec2(0.002), vec2(0.998))) * 0.15;
                                refractedScene = blurAccum;
                            }
                            transmittedColor = refractedScene * transmissionTint;
                        } else {
                            vec3 iblRefract = (uIblParams.x > 0.5)
                                ? (textureLod(uIblEnvMap, refractDir, roughness * uIblMaxMip).rgb * iblScale * ao)
                                : ambEnv;
                            transmittedColor = iblRefract * transmissionTint;
                        }
                        envCombined = max(
                            envCombined - envDiff * (1.0 - (1.0 - transmission) * transmissionFallbackAlpha),
                            vec3(0.0)
                        ) + transmittedColor * (transmission * transmissionFallbackAlpha) * (vec3(1.0) - Fenv);
                    }
                    """.trimIndent().prependIndent("                    ")
            }
        val nonPbrSunSubsurfaceBlock =
            if (constrained) {
                ""
            } else {
                "\n" +
                    """
                    if (uSubsurfaceParams.x > 0.001) {
                        float sssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);
                        float sssPower = max(uSubsurfaceParams.y, 1.0);
                        vec3 sssColor = max(uSubsurfaceColor, vec3(0.0));
                        shaded += evalSkinSubsurface(
                            n,
                            viewDir,
                            lDir,
                            uLightColor * shadow,
                            base.rgb,
                            sssColor,
                            sssThickness,
                            sssPower
                        ) + pointLightSss;
                    }
                    """.trimIndent().prependIndent("                    ")
            }
        val fragMaterialWrite =
            if (constrained) {
                ""
            } else {
                "\n                fragMaterial = vec2(outRoughness, outMetallic);"
            }
        val colorVar = if (instanced) "vInstanceColor" else "uColor"
        val instanceColorInDecl = if (instanced) "\n            flat ${d.vIn} vec4 vInstanceColor;" else ""
        val colorUniformDecl = if (instanced) "" else "\n            uniform vec4 uColor;"
        return """
            ${d.header}
            ${d.fragPrecisionPreamble("            ")}
            precision mediump samplerCube;
            ${d.vIn} ${d.highp} vec3 vWorldPos;
            ${d.vIn} vec3 vNormal;
            ${d.vIn} vec2 vUv;
            ${d.vIn} vec2 vRawUv;
            ${d.vIn} vec4 vTangent;$instanceColorInDecl
            ${frameUniformsBlock("            ")}
            uniform sampler2D uTex;
            uniform float uTexFlipY;
            uniform vec2 uColorTexLinear;
            uniform sampler2D uNormalMap;
            uniform sampler2D uMetallicRoughnessMap;
            uniform sampler2D uEmissiveMap;
            uniform sampler2D uOcclusionMap;
            uniform sampler2D uSpecularMap;
            ${shadowUniformDeclsSnippet("            ")}$colorUniformDecl
            uniform float uAlphaCutoff;
            uniform float uGlow;
            uniform float uFullbright;
            uniform float uPremulAlpha;
            uniform vec4 uPbrParams;
            uniform vec4 uPbrMapFlags;
            uniform vec4 uPbrMapFlipY;
            uniform vec4 uSpecularMapParams;
            uniform float uNormalScale;
            uniform float uOcclusionStrength;
            uniform float uIor;
            uniform vec4 uGltfSpecular;$clearcoatSheenUniformDecls$subsurfaceUniformDecls$transmissionUniformDecls
            uniform vec3 uEmissiveFactor;
            uniform float uEmissiveMask;
            uniform float uLegacyNormalUv;
            uniform float uLegacySpecularMode;
            uniform vec3 uSpecColor;
            uniform float uSpecExp;
            uniform float uEnvIntensity;
            uniform highp vec4 uUvTransform;
            uniform highp vec2 uUvRot;
            uniform vec4 uKhrBaseXform;
            uniform vec2 uKhrBaseRot;
            uniform vec4 uKhrNormalXform;
            uniform vec2 uKhrNormalRot;
            uniform vec4 uKhrMrXform;
            uniform vec2 uKhrMrRot;
            uniform vec4 uKhrEmissiveXform;
            uniform vec2 uKhrEmissiveRot;
            uniform vec4 uKhrOcclusionXform;
            uniform vec2 uKhrOcclusionRot;
            uniform vec4 uKhrSpecularXform;
            uniform vec2 uKhrSpecularRot;
            ${spotProjectorDeclsSnippet("            ")}
            ${GlesSkyIblShaderSnippets.iblUniformsDeclsSnippet("            ")}$probeAndMirrorUniformDecls
            layout(location = 0) out vec4 fragColor;$fragMaterialDecl

            ${acesFilmSnippet("            ")}

            vec2 teUv(vec2 uv, vec2 repeat, vec2 offset, vec2 rot) {
                vec2 centered = uv - vec2(0.5);
                return vec2(centered.x * rot.x - centered.y * rot.y, centered.x * rot.y + centered.y * rot.x) * repeat + vec2(0.5) + offset;
            }

            vec2 khrUv(vec2 uv, vec4 xform, vec2 rot) {
                vec2 kuv = uv * xform.zw;
                return vec2(kuv.x * rot.x + kuv.y * rot.y, -kuv.x * rot.y + kuv.y * rot.x) + xform.xy;
            }

            ${srgbToLinearSnippet("            ")}

            ${linearToSrgbSnippet("            ")}

            float gFogInscatterAlpha;

            ${applyWaterFogSnippet(d.highp, "            ", linearSpace = true, useFogInscatterAlpha = true)}

            ${tangentFrameSnippet("            ")}

            ${sampleShadowPcfSnippet("            ")}

            ${evalPbrLightF0Snippet("            ")}

            ${pointLightAttenuationSnippet("            ")}

            ${GlesSkyIblShaderSnippets.evalShIrradianceSnippet("            ")}

            vec3 evalPbrLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float metallic, float roughness) {
                return evalPbrLightF0(N, V, L, radiance, albedo, metallic, roughness, mix(vec3(0.04), albedo, metallic));
            }$clearcoatSheenHelpers$subsurfaceHelpers$probeAndMirrorHelpers$transmissionHelpers

            ${spotProjectorCommonHelpersSnippet("            ")}

            ${spotProjectorDiffuseHelperSnippet("            ", includeSubsurface = !constrained)}

            ${spotProjectorPbrHelperSnippet("            ", includeClearcoatSheen = !constrained, includeSubsurface = !constrained)}

            void main() {
                vec2 baseUv = khrUv(vUv, uKhrBaseXform, uKhrBaseRot);
                vec2 baseSampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
                vec4 tex = ${d.texFn}(uTex, baseSampleUv);
                vec4 base = tex * $colorVar;
                vec3 geomN = normalize(vNormal);
                if (!gl_FrontFacing) geomN = -geomN;
                vec4 geomT = vec4(vTangent.xyz, gl_FrontFacing ? vTangent.w : -vTangent.w);
                vec3 n = geomN;
                vec3 tangentNormal = vec3(0.0, 0.0, 1.0);
                float normalAlpha = 1.0;
                if (uPbrMapFlags.x > 0.5) {
                    vec2 normUv = (uLegacyNormalUv > 0.5)
                        ? teUv(vRawUv, uKhrNormalXform.zw, uKhrNormalXform.xy, uKhrNormalRot)
                        : khrUv(vUv, uKhrNormalXform, uKhrNormalRot);
                    vec2 normSampleUv = vec2(normUv.x, mix(normUv.y, 1.0 - normUv.y, uPbrMapFlipY.x));
                    vec4 normalSample = ${d.texFn}(uNormalMap, normSampleUv);
                    normalAlpha = normalSample.a;
                    vec2 mapXY = normalSample.xy * 2.0 - 1.0;
                    vec3 mapN = vec3(mapXY, sqrt(max(0.0, 1.0 - dot(mapXY, mapXY))));
                    mapN.xy *= uNormalScale;
                    tangentNormal = normalize(mapN);
                    highp mat2 normUvJ = (uLegacyNormalUv > 0.5)
                        ? teUvJacobian(uKhrNormalXform.zw, uKhrNormalRot)
                        : (khrUvJacobian(uKhrNormalXform.zw, uKhrNormalRot) * teUvJacobian(uUvTransform.xy, uUvRot));
                    mat3 tbn = tangentFrame(geomN, geomT, normUvJ);
                    n = normalize(tbn * mapN);
                }

                vec3 emissive = uEmissiveFactor;
                if (uPbrMapFlags.z > 0.5) {
                    vec2 emUv = khrUv(vUv, uKhrEmissiveXform, uKhrEmissiveRot);
                    vec2 emSampleUv = vec2(emUv.x, mix(emUv.y, 1.0 - emUv.y, uPbrMapFlipY.z));
                    vec3 emTex = ${d.texFn}(uEmissiveMap, emSampleUv).rgb;
                    emissive *= (uColorTexLinear.y > 0.5) ? srgbToLinear(emTex) : emTex;
                }
                vec4 mr = vec4(1.0);
                if (uPbrParams.z > 0.5 && uPbrMapFlags.y > 0.5) {
                    vec2 mrUv = (uLegacySpecularMode > 0.5)
                        ? teUv(vRawUv, uKhrMrXform.zw, uKhrMrXform.xy, uKhrMrRot)
                        : khrUv(vUv, uKhrMrXform, uKhrMrRot);
                    vec2 mrSampleUv = vec2(mrUv.x, mix(mrUv.y, 1.0 - mrUv.y, uPbrMapFlipY.y));
                    mr = ${d.texFn}(uMetallicRoughnessMap, mrSampleUv);
                }
                float occSample = 1.0;
                if (uPbrParams.z > 0.5 && uLegacySpecularMode <= 0.5 && uPbrMapFlags.w > 1.5) {
                    vec2 occUv = khrUv(vUv, uKhrOcclusionXform, uKhrOcclusionRot);
                    vec2 occSampleUv = vec2(occUv.x, mix(occUv.y, 1.0 - occUv.y, uPbrMapFlipY.w));
                    occSample = ${d.texFn}(uOcclusionMap, occSampleUv).r;
                }
                vec4 specTex = vec4(1.0);
                if (uPbrParams.z > 0.5 && uLegacySpecularMode <= 0.5 && uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5) {
                    vec2 specUv = khrUv(vUv, uKhrSpecularXform, uKhrSpecularRot);
                    vec2 specSampleUv = vec2(specUv.x, mix(specUv.y, 1.0 - specUv.y, uSpecularMapParams.y));
                    specTex = ${d.texFn}(uSpecularMap, specSampleUv);
                    if (uSpecularMapParams.z > 0.5 && floor(uSpecularMapParams.w + 0.5) >= 1.5) {
                        specTex.rgb = srgbToLinear(clamp(specTex.rgb, 0.0, 1.0));
                    }
                }
                if (vWorldPos.z < uWaterClipZ) discard;
                if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                vec3 lDir = normalize(uLightDir);
                highp vec3 toCam = uCameraPos - vWorldPos;
                highp float dist = length(toCam);
                vec3 viewDir = toCam / max(dist, 0.001);
                float ndl = max(dot(n, lDir), 0.0);
                float shadow = sampleShadowPcf(vWorldPos, geomN, ndl);
                float hemi = 0.5 + 0.5 * n.z;

                vec3 fogLin = srgbToLinear(uFogColor);
                vec3 fogInscatterLin = srgbToLinear(uFogInscatterColor);

                vec3 lit;$outMaterialDecls
                if (uPbrParams.z > 0.5) {
                    float ao = 1.0;
                    float packedOcc = 1.0;
                    float roughness = clamp(uPbrParams.y, 0.04, 1.0);
                    float metallic = clamp(uPbrParams.x, 0.0, 1.0);
                    vec3 texLin = (uColorTexLinear.x > 0.5) ? srgbToLinear(clamp(tex.rgb, 0.0, 1.0)) : clamp(tex.rgb, 0.0, 1.0);
                    vec3 albedoLin = texLin * $colorVar.rgb;
                    float clampedIor = max(uIor, 1.0);
                    float iorRatio = (clampedIor - 1.0) / (clampedIor + 1.0);
                    vec3 specularColorFactor = max(uGltfSpecular.rgb, vec3(0.0));
                    float specularFactor = clamp(uGltfSpecular.a, 0.0, 1.0);
                    if (uLegacySpecularMode <= 0.5 && uSpecularMapParams.x > 0.5 && uSpecularMapParams.w > 0.5) {
                        float specMask = floor(uSpecularMapParams.w + 0.5);
                        if (specMask >= 1.5) {
                            specularColorFactor *= specTex.rgb;
                        }
                        if (mod(specMask, 2.0) > 0.5) {
                            specularFactor *= specTex.a;
                        }
                    }
                    vec3 dielectricF0 = min(vec3(iorRatio * iorRatio) * specularColorFactor, vec3(1.0)) * specularFactor;
                    vec3 F0 = mix(dielectricF0, albedoLin, metallic);
                    if (uLegacySpecularMode > 0.5) {
                        vec3 specTint = mr.rgb * uSpecColor;
                        float specPeak = clamp(max(specTint.r, max(specTint.g, specTint.b)), 0.0, 1.0);
                        float gloss = clamp(uSpecExp * normalAlpha, 0.0, 1.0);
                        float env = clamp(uEnvIntensity * mr.a, 0.0, 1.0);
                        roughness = clamp((1.0 - gloss) * (1.0 - 0.5 * env), 0.08, 1.0);
                        metallic = 0.0;
                        float reflectance = clamp(0.5 * specPeak + 0.5 * env, 0.0, 1.0);
                        float f0Scalar = 0.16 * reflectance * reflectance;
                        vec3 specChroma = (specPeak > 0.001) ? (specTint / specPeak) : vec3(1.0);
                        F0 = vec3(f0Scalar) * srgbToLinear(clamp(specChroma, 0.0, 1.0));
                    } else {
                        if (uPbrMapFlags.y > 0.5) {
                            packedOcc = mr.r;
                            roughness = clamp(mr.g * uPbrParams.y, 0.04, 1.0);
                            metallic = clamp(mr.b * uPbrParams.x, 0.0, 1.0);
                            F0 = mix(dielectricF0, albedoLin, metallic);
                        }
                        if (uPbrMapFlags.w > 1.5) {
                            ao = mix(1.0, occSample, uOcclusionStrength);
                        } else if (uPbrMapFlags.w > 0.5 && uPbrMapFlags.y > 0.5) {
                            ao = mix(1.0, packedOcc, uOcclusionStrength);
                        }
                    }$clearcoatSheenLocals
                    float pbrPremulScale = (uPremulAlpha > 0.5 && uToneMapEnabled <= 0.5) ? base.a : 1.0;$outMaterialAssigns
                    albedoLin *= pbrPremulScale;
                    emissive *= pbrPremulScale;
                    gFogInscatterAlpha = pbrPremulScale;
                    if (uEmissiveMask > 0.5) {
                        emissive += albedoLin * tex.a;
                    }$pbrTransmissionSampleBlock
                    vec3 sunRadiance = uLightColor * (2.2 * shadow);
                    vec3 direct = evalPbrLightF0(n, viewDir, lDir, sunRadiance, $directDiffuseAlbedoExpr, metallic, roughness, F0);$sunClearcoatSheenBlock$pbrSunSubsurfaceBlock
                    for (int i = 0; i < $maxEs3PointLights; i++) {
                        if (i >= uLightCount) break;
                        highp vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                        highp float radius = max(uLightPosRange[i].w, 0.1);
                        highp float d = length(toLight);
                        if (d < radius) {
                            float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);
                            vec3 pDir = toLight / max(d, 0.001);
                            $pointLightPbrEval$pbrPointLightSubsurfaceBlock
                        }
                    }
                    direct += evalSpotProjectorsPbr(
                        vWorldPos,
                        n,
                        viewDir,
                        $directDiffuseAlbedoExpr,
                        metallic,
                        roughness,
                        F0,
                        ao$spotProjectorExtraArgs
                    );
                    vec3 ambEnv = uAmbientColor * mix(0.68, 1.18, hemi) * ao;
                    float ndv = max(dot(n, viewDir), 0.0);
                    vec3 Fenv = F0 + (max(vec3(1.0 - roughness), F0) - F0) * pow(1.0 - ndv, 5.0);
                    ${GlesSkyIblShaderSnippets.iblEnvDiffuseSpecSnippet("                    ")}
                    $probeMirrorAndLayeredEnvBlock$pbrTransmissionBlock
                    vec3 pbrLin = envCombined + direct;
                    lit = mix(pbrLin, albedoLin, clamp(uFullbright, 0.0, 1.0)) + emissive + albedoLin * (uGlow * (0.85 + uBloomStrength * 0.55));
                } else {
                    gFogInscatterAlpha = 1.0;
                    if (uColorTexLinear.x > 0.5) {
                        base.rgb = srgbToLinear(tex.rgb) * srgbToLinear($colorVar.rgb);
                    } else {
                        base.rgb = tex.rgb * srgbToLinear($colorVar.rgb);
                    }
                    if (uEmissiveMask > 0.5) {
                        emissive += base.rgb * tex.a;
                    }
                    ${GlesSkyIblShaderSnippets.iblDiffuseAmbientSnippet("                    ")}
                    vec3 accum = legacyAmb + uLightColor * (ndl * shadow);
                    ${blinnPhongPointLightsSnippet(d.highp, maxEs3PointLights, "                    ", includeSubsurface = !constrained)}
                    vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb$spotProjectorDiffuseExtraArgs);$nonPbrSunSubsurfaceBlock$legacyMirrorBlock
                    lit = mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0)) + emissive + base.rgb * (uGlow * (0.85 + uBloomStrength * 0.55));
                }
                ${litFogAndToneMapTailSnippet(d.highp, d.outAssign, "                ", linearSpace = true)}$fragMaterialWrite
            }
        """.trimIndent()
    }
}
