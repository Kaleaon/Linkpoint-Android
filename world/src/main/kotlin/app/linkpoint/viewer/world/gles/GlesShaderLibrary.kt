package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import android.os.SystemClock
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.diagnostics.MaterialCompileRecord
import app.linkpoint.core.scene.RenderTierPolicy

/** Identifier for each shader program in Linkpoint's Lumiya-inspired OpenGL ES pipeline. */
enum class GlesShaderProgramId(
    val programName: String,
) {
    SKY("gles_sky"),
    SKY_CLOUDS("gles_sky_clouds"),
    TERRAIN("gles_terrain"),
    PRIM_LIT("gles_prim_lit"),
    PRIM_LIT_EXT("gles_prim_lit_ext"),
    PRIM_UNLIT("gles_prim_unlit"),
    RIGGED_MESH("gles_rigged_mesh"),
    RIGGED_MESH_EXT("gles_rigged_mesh_ext"),
    WATER("gles_water"),
    PARTICLE("gles_particle"),
    HUD("gles_hud"),
    GOD_RAYS("gles_god_rays"),
    POST_BLOOM("gles_post_bloom"),
    SHADOW_DEPTH("gles_shadow_depth"),
    SHADOW_RIGGED("gles_shadow_rigged"),
    SHADOW_DEPTH_MASKED("gles_shadow_depth_masked"),
    SHADOW_RIGGED_MASKED("gles_shadow_rigged_masked"),
    WEATHER_PRECIP("gles_weather_precip"),
    AVATAR_SILHOUETTE("gles_avatar_silhouette"),
}

/** Shader complexity profile for OpenGL ES 3.0 shader compilation. */
enum class GlesShaderProfile {
    STANDARD,
    CONSTRAINED,
    ;

    companion object {
        fun forDeviceTier(deviceTier: DeviceTier): GlesShaderProfile = if (deviceTier == DeviceTier.CONSTRAINED) CONSTRAINED else STANDARD
    }
}

/** One compiled shader source pair targeting either OpenGL ES 3.0 or OpenGL ES 2.0. */
data class GlesShaderPair(
    val glslVersionLabel: String,
    val vertexSource: String,
    val fragmentSource: String,
)

/**
 * Pure-Kotlin catalog of all paired GLSL ES 3.0 (`#version 300 es`) and GLSL ES 2.0 (`#version 100`)
 * shaders used by Linkpoint's OpenGL ES viewer engine.
 *
 * Kept pure-JVM (no Android GL calls) so shader source invariants can be validated in unit tests.
 */
object GlesShaderCatalog {
    const val MAX_POINT_LIGHTS_ES3: Int = 24
    const val MAX_POINT_LIGHTS_ES3_CONSTRAINED: Int = 8
    const val MAX_POINT_LIGHTS_ES2: Int = 8
    const val MAX_SPOT_PROJECTORS: Int = 2
    const val MAX_GPU_BONES_ES3: Int = 255
    const val MAX_GPU_BONES_ES2: Int = 24
    const val BONE_UBO_BYTES: Int = MAX_GPU_BONES_ES3 * 64 // 16,320 bytes (<= 16,384 min ES 3.0 UBO size)

    /** ES 3.0 shader programs whose generated GLSL varies between [GlesShaderProfile.STANDARD] and [GlesShaderProfile.CONSTRAINED]. */
    val PROFILE_SENSITIVE_PROGRAM_IDS: Set<GlesShaderProgramId> =
        setOf(
            GlesShaderProgramId.SKY_CLOUDS,
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_LIT_EXT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.RIGGED_MESH,
            GlesShaderProgramId.RIGGED_MESH_EXT,
            GlesShaderProgramId.PARTICLE,
        )

    fun maxPointLights(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): Int = when {
        !isEs3 -> MAX_POINT_LIGHTS_ES2
        profile == GlesShaderProfile.CONSTRAINED -> MAX_POINT_LIGHTS_ES3_CONSTRAINED
        else -> MAX_POINT_LIGHTS_ES3
    }

    /** Returns `true` when [label] identifies a GLSL ES 3.0 dialect (`"gles30"` or `"gles30_*"`). */
    fun isEs3VersionLabel(label: String): Boolean = label == "gles30" || label.startsWith("gles30_")

    // Canonical vertex attribute locations bound prior to linking so a single VAO works across programs.
    const val ATTR_POSITION: Int = 0
    const val ATTR_NORMAL: Int = 1
    const val ATTR_COLOR: Int = 1
    const val ATTR_SEED: Int = 1
    const val ATTR_UV: Int = 2
    const val ATTR_JOINTS: Int = 3
    const val ATTR_PARTICLE_PARAMS: Int = 3
    const val ATTR_WEIGHTS: Int = 4
    const val ATTR_TANGENT: Int = 5

    // Uniform Buffer Object binding points for ES 3.0.
    const val UBO_FRAME_BINDING: Int = 0
    const val UBO_BONE_BINDING: Int = 1
    const val UBO_INSTANCE_BINDING: Int = 2
    const val FRAME_UBO_FLOATS: Int = 48 + MAX_POINT_LIGHTS_ES3 * 8 // 240 floats (960 bytes, std140 mat4/vec4 aligned)
    const val MAX_INSTANCES_PER_BATCH: Int = 64
    const val INSTANCE_MODEL_FLOATS: Int = MAX_INSTANCES_PER_BATCH * 16 // 64 mat4 = 1,024 floats
    const val INSTANCE_COLOR_FLOATS: Int = MAX_INSTANCES_PER_BATCH * 4 // 64 vec4 = 256 floats
    const val INSTANCE_UBO_FLOATS: Int = INSTANCE_MODEL_FLOATS + INSTANCE_COLOR_FLOATS // 1,280 floats
    const val INSTANCE_UBO_BYTES: Int = INSTANCE_UBO_FLOATS * 4 // 5,120 bytes (<= 16,384 min ES 3.0 UBO size)

    /** Shader programs that provide an ES 3.0 `InstanceUniforms` hardware-instanced vertex variant. */
    val INSTANCED_PROGRAM_IDS: List<GlesShaderProgramId> =
        listOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_LIT_EXT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesShaderProgramId.SHADOW_DEPTH_MASKED,
        )

    fun supportsInstancing(id: GlesShaderProgramId): Boolean = when (id) {
        GlesShaderProgramId.PRIM_LIT,
        GlesShaderProgramId.PRIM_LIT_EXT,
        GlesShaderProgramId.PRIM_UNLIT,
        GlesShaderProgramId.SHADOW_DEPTH,
        GlesShaderProgramId.SHADOW_DEPTH_MASKED,
        -> true

        else -> false
    }

    fun canonicalAttribLocation(name: String): Int = when (name) {
        "aPosition" -> ATTR_POSITION
        "aNormal" -> ATTR_NORMAL
        "aColor" -> ATTR_COLOR
        "aSeed" -> ATTR_SEED
        "aUv" -> ATTR_UV
        "aJoints" -> ATTR_JOINTS
        "aParticleParams" -> ATTR_PARTICLE_PARAMS
        "aWeights" -> ATTR_WEIGHTS
        "aTangent" -> ATTR_TANGENT
        else -> -1
    }

    internal class GlslDialect(
        private val isEs3: Boolean,
        private val profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ) {
        val label: String =
            when {
                !isEs3 -> "gles20"
                profile == GlesShaderProfile.CONSTRAINED -> "gles30_low"
                else -> "gles30"
            }
        val header: String = if (isEs3) "#version 300 es" else "#version 100"
        val attr: String = if (isEs3) "in" else "attribute"
        val vOut: String = if (isEs3) "out" else "varying"
        val vIn: String = if (isEs3) "in" else "varying"
        val texFn: String = if (isEs3) "texture" else "texture2D"
        val outDecl: String = if (isEs3) "out vec4 fragColor;" else ""
        val outAssign: String = if (isEs3) "fragColor" else "gl_FragColor"
        val highp: String = if (isEs3) "highp" else "HIGHP"

        fun vertPrecisionPreamble(indent: String): String = if (isEs3) {
            "precision highp float;"
        } else {
            indentBlock(
                """
                #ifdef GL_FRAGMENT_PRECISION_HIGH
                #define HIGHP highp
                #else
                #define HIGHP mediump
                #endif
                precision highp float;
                """,
                indent,
            )
        }

        fun fragPrecisionPreamble(indent: String): String = if (isEs3) {
            "precision mediump float;"
        } else {
            indentBlock(
                """
                #ifdef GL_FRAGMENT_PRECISION_HIGH
                #define HIGHP highp
                #else
                #define HIGHP mediump
                #endif
                precision mediump float;
                """,
                indent,
            )
        }
    }

    internal fun indentBlock(
        block: String,
        indent: String,
    ): String = block.trimIndent().prependIndent(indent).trimStart()

    internal fun frameUniformsBlock(indent: String): String = indentBlock(
        """
            layout(std140) uniform FrameUniforms {
                highp mat4 uViewProj;
                highp vec4 uFogColorWater;
                highp vec4 uFogParams;
                highp vec4 uFogInscatterWaterKS;
                highp vec4 uWaterFogColorDensity;
                highp vec4 uCameraPosCount;
                highp vec4 uLightDirPad;
                highp vec4 uLightColorPad;
                highp vec4 uAmbientColorPad;
                highp vec4 uLightPosRange[$MAX_POINT_LIGHTS_ES3];
                highp vec4 uLightColorInt[$MAX_POINT_LIGHTS_ES3];
            };
            #define uFogColor uFogColorWater.xyz
            #define uWaterHeight uFogColorWater.w
            #define uFogDensity uFogParams.x
            #define uFogHeightFalloff uFogParams.y
            #define uBloomStrength uFogParams.z
            #define uToneMapEnabled uFogParams.w
            #define uFogInscatterColor uFogInscatterWaterKS.xyz
            #define uWaterFogKS uFogInscatterWaterKS.w
            #define uWaterFogColor uWaterFogColorDensity.xyz
            #define uWaterFogDensity uWaterFogColorDensity.w
            #define uCameraPos uCameraPosCount.xyz
            #define uLightCount int(uCameraPosCount.w + 0.5)
            #define uLightDir uLightDirPad.xyz
            #define uWaterClipZ uLightDirPad.w
            #define uLightColor uLightColorPad.xyz
            #define uSuppressUnderwaterCamFog uLightColorPad.w
            #define uAmbientColor uAmbientColorPad.xyz
            """,
        indent,
    )

    internal fun instanceUniformsBlock(indent: String): String = indentBlock(
        """
            layout(std140) uniform InstanceUniforms {
                highp mat4 uInstanceModels[$MAX_INSTANCES_PER_BATCH];
                highp vec4 uInstanceColors[$MAX_INSTANCES_PER_BATCH];
            };
            """,
        indent,
    )

    internal fun uvTransformSnippet(indent: String): String = indentBlock(
        """
            vec2 centered = aUv - vec2(0.5);
            vec2 rotated = vec2(
                centered.x * uUvRot.x - centered.y * uUvRot.y,
                centered.x * uUvRot.y + centered.y * uUvRot.x
            );
            vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
            """,
        indent,
    )

    internal fun acesFilmSnippet(indent: String): String = indentBlock(
        """
            vec3 acesFilm(vec3 x) {
                return clamp((x * (2.51 * x + 0.03)) / (x * (2.43 * x + 0.59) + 0.14), 0.0, 1.0);
            }
            """,
        indent,
    )

    internal fun srgbToLinearSnippet(indent: String): String = indentBlock(
        """
            vec3 srgbToLinear(vec3 c) {
                vec3 safeC = max(c, vec3(0.0));
                vec3 low = safeC / vec3(12.92);
                vec3 high = pow((safeC + vec3(0.055)) / vec3(1.055), vec3(2.4));
                return mix(high, low, step(safeC, vec3(0.04045)));
            }
            """,
        indent,
    )

    internal fun linearToSrgbSnippet(indent: String): String = indentBlock(
        """
            vec3 linearToSrgb(vec3 c) {
                vec3 clamped = max(c, vec3(0.0));
                vec3 low = clamped * vec3(12.92);
                vec3 high = vec3(1.055) * pow(max(clamped, vec3(1e-6)), vec3(1.0 / 2.4)) - vec3(0.055);
                return mix(high, low, step(clamped, vec3(0.0031308)));
            }
            """,
        indent,
    )

    internal fun toneMapSkySnippet(indent: String): String = indentBlock(
        """
            vec3 toneMapSky(vec3 c) {
                vec3 mapped = vec3(1.0) - exp(-max(c, vec3(0.0)) * 1.2);
                return pow(max(mapped, vec3(0.0)), vec3(1.0 / 2.2));
            }
            """,
        indent,
    )

    internal fun transformNormalSnippet(indent: String): String = indentBlock(
        """
            vec3 transformNormal(mat4 m, vec3 normal) {
                vec3 x = m[0].xyz;
                vec3 y = m[1].xyz;
                vec3 z = m[2].xyz;
                vec3 rawNrm = cross(y, z) * normal.x + cross(z, x) * normal.y + cross(x, y) * normal.z;
                float transformedLength = length(rawNrm);
                return transformedLength > 1e-5 ? (rawNrm / transformedLength) : vec3(0.0, 0.0, 1.0);
            }
            """,
        indent,
    )

    internal fun tangentFrameSnippet(indent: String): String = indentBlock(
        """
            highp mat2 teUvJacobian(highp vec2 repeat, highp vec2 rot) {
                return mat2(
                    repeat.x * rot.x, repeat.y * rot.y,
                    -repeat.x * rot.y, repeat.y * rot.x
                );
            }

            highp mat2 khrUvJacobian(highp vec2 scale, highp vec2 rot) {
                return mat2(
                    scale.x * rot.x, -scale.x * rot.y,
                    scale.y * rot.y, scale.y * rot.x
                );
            }

            mat3 tangentFrame(vec3 N, vec4 tangent, highp mat2 uvJacobian) {
                vec3 T = tangent.xyz - N * dot(tangent.xyz, N);
                float tLenSq = dot(T, T);
                float handedness = (tangent.w < 0.0) ? -1.0 : 1.0;
                if (tLenSq > 1e-8) {
                    T *= inversesqrt(tLenSq);
                } else {
                    vec3 up = abs(N.z) < 0.999 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0);
                    T = normalize(cross(up, N));
                    handedness = 1.0;
                }
                vec3 B = cross(N, T) * handedness;
                highp float det = uvJacobian[0][0] * uvJacobian[1][1] - uvJacobian[1][0] * uvJacobian[0][1];
                if (abs(det) > 1e-8) {
                    highp float invDet = 1.0 / det;
                    highp vec2 invCol0 = vec2(uvJacobian[1][1], -uvJacobian[0][1]) * invDet;
                    highp vec2 invCol1 = vec2(-uvJacobian[1][0], uvJacobian[0][0]) * invDet;
                    highp vec3 mappedT = T * invCol0.x + B * invCol0.y;
                    highp vec3 mappedB = T * invCol1.x + B * invCol1.y;
                    highp float mtLenSq = dot(mappedT, mappedT);
                    highp float mbLenSq = dot(mappedB, mappedB);
                    if (mtLenSq > 1e-12 && mbLenSq > 1e-12) {
                        T = vec3(mappedT * inversesqrt(mtLenSq));
                        B = vec3(mappedB * inversesqrt(mbLenSq));
                    }
                }
                return mat3(T, B, N);
            }
            """,
        indent,
    )

    internal fun skinningSnippet(
        maxBones: Int,
        indent: String,
    ): String = indentBlock(
        """
            int j0 = int(clamp(aJoints.x + 0.5, 0.0, ${maxBones - 1}.0));
            int j1 = int(clamp(aJoints.y + 0.5, 0.0, ${maxBones - 1}.0));
            int j2 = int(clamp(aJoints.z + 0.5, 0.0, ${maxBones - 1}.0));
            int j3 = int(clamp(aJoints.w + 0.5, 0.0, ${maxBones - 1}.0));
            float wSum = aWeights.x + aWeights.y + aWeights.z + aWeights.w;
            mat4 skinMat = wSum > 1e-5
                ? (uBones[j0] * aWeights.x +
                   uBones[j1] * aWeights.y +
                   uBones[j2] * aWeights.z +
                   uBones[j3] * aWeights.w) / wSum
                : mat4(1.0);
            vec3 skinnedPos = (skinMat * vec4(aPosition, 1.0)).xyz;
            """,
        indent,
    )

    internal fun shadowUniformDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform highp mat4 uLightViewProj;
            uniform highp mat4 uLightViewProjFar;
            uniform highp sampler2DShadow uShadowMap;
            uniform highp vec4 uShadowParams;
            uniform highp vec4 uShadowCascadeBounds;
            uniform highp vec4 uShadowBiasParams;
            """,
        indent,
    )

    internal fun sampleShadowPcfSnippet(indent: String): String = indentBlock(
        """
            float sampleShadowCascade(
                highp vec3 worldPos,
                vec3 worldNormal,
                float ndl,
                highp mat4 lightViewProj,
                highp vec2 tileU,
                highp float texelWorld,
                out highp float edgeDist
            ) {
                highp float normalOffset = texelWorld * (1.5 - 0.75 * ndl);
                highp vec3 biasedPos = worldPos + worldNormal * normalOffset;
                highp vec4 lightClip = lightViewProj * vec4(biasedPos, 1.0);
                highp vec3 proj = (lightClip.xyz / max(lightClip.w, 1e-5)) * 0.5 + 0.5;
                if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) {
                    edgeDist = 1.0;
                    return 1.0;
                }
                edgeDist = max(abs(proj.x - 0.5), abs(proj.y - 0.5)) * 2.0;
                highp float invW = uShadowParams.y;
                highp float invH = uShadowParams.z;
                highp float minU = tileU.x + 1.5 * invW;
                highp float maxU = tileU.y - 1.5 * invW;
                highp float minV = 1.5 * invH;
                highp float maxV = 1.0 - 1.5 * invH;
                highp float u = mix(tileU.x, tileU.y, proj.x);
                highp float v = proj.y;
                highp float bias = max(uShadowBiasParams.w * (1.0 - ndl), uShadowBiasParams.w * 0.35);
                highp float refZ = clamp(proj.z - bias, 0.0, 1.0);
                highp vec2 tap0 = vec2(clamp(u - 0.5 * invW, minU, maxU), clamp(v - 0.5 * invH, minV, maxV));
                highp vec2 tap1 = vec2(clamp(u + 0.5 * invW, minU, maxU), clamp(v - 0.5 * invH, minV, maxV));
                highp vec2 tap2 = vec2(clamp(u - 0.5 * invW, minU, maxU), clamp(v + 0.5 * invH, minV, maxV));
                highp vec2 tap3 = vec2(clamp(u + 0.5 * invW, minU, maxU), clamp(v + 0.5 * invH, minV, maxV));
                float lit = 0.0;
                lit += texture(uShadowMap, vec3(tap0, refZ));
                lit += texture(uShadowMap, vec3(tap1, refZ));
                lit += texture(uShadowMap, vec3(tap2, refZ));
                lit += texture(uShadowMap, vec3(tap3, refZ));
                return lit * 0.25;
            }

            float sampleShadowPcf(highp vec3 worldPos, vec3 worldNormal, float ndl) {
                if (uShadowParams.x < 0.5) return 1.0;
                highp float nearEdge = 1.0;
                float nearLit = sampleShadowCascade(
                    worldPos,
                    worldNormal,
                    ndl,
                    uLightViewProj,
                    uShadowCascadeBounds.xy,
                    uShadowBiasParams.x,
                    nearEdge
                );
                if (uShadowBiasParams.z < 1.5) {
                    float fade = 1.0 - smoothstep(0.85, 1.0, nearEdge);
                    return mix(1.0, nearLit, uShadowParams.w * fade);
                }
                if (nearEdge < 0.8) {
                    return mix(1.0, nearLit, uShadowParams.w);
                }
                highp float farEdge = 1.0;
                float farLit = sampleShadowCascade(
                    worldPos,
                    worldNormal,
                    ndl,
                    uLightViewProjFar,
                    uShadowCascadeBounds.zw,
                    uShadowBiasParams.y,
                    farEdge
                );
                float farFade = 1.0 - smoothstep(0.85, 1.0, farEdge);
                float farResult = mix(1.0, farLit, uShadowParams.w * farFade);
                if (nearEdge >= 1.0) {
                    return farResult;
                }
                float blend = smoothstep(0.8, 1.0, nearEdge);
                float nearResult = mix(1.0, nearLit, uShadowParams.w);
                return mix(nearResult, farResult, blend);
            }
            """,
        indent,
    )

    internal fun pointLightAttenuationSnippet(indent: String): String = indentBlock(
        """
            float evalPointLightAttenuation(float distN, float falloff) {
                float safeFalloff = max(falloff, 0.0);
                float atten = 1.0 - clamp((distN + safeFalloff) / (1.0 + safeFalloff), 0.0, 1.0);
                return atten * atten * 2.0;
            }
            """,
        indent,
    )

    internal fun blinnPhongPointLightsSnippet(
        highpQualifier: String,
        maxLights: Int,
        indent: String,
        includeSubsurface: Boolean = false,
    ): String {
        if (!includeSubsurface) {
            return indentBlock(
                """
            for (int i = 0; i < $maxLights; i++) {
                if (i >= uLightCount) break;
                $highpQualifier vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                $highpQualifier float radius = max(uLightPosRange[i].w, 0.1);
                $highpQualifier float d = length(toLight);
                if (d < radius) {
                    float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);
                    float pNdl = max(dot(n, toLight / max(d, 0.001)), 0.0);
                    accum += uLightColorInt[i].rgb * (att * (0.25 + 0.75 * pNdl));
                }
            }
            """,
                indent,
            )
        }
        return indentBlock(
            """
            vec3 pointLightSss = vec3(0.0);
            bool hasPointLightSss = uSubsurfaceParams.x > 0.001;
            float pointSssThickness = clamp(uSubsurfaceParams.x, 0.0, 1.0);
            float pointSssPower = max(uSubsurfaceParams.y, 1.0);
            vec3 pointSssColor = max(uSubsurfaceColor, vec3(0.0));
            for (int i = 0; i < $maxLights; i++) {
                if (i >= uLightCount) break;
                $highpQualifier vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                $highpQualifier float radius = max(uLightPosRange[i].w, 0.1);
                $highpQualifier float d = length(toLight);
                if (d < radius) {
                    float att = evalPointLightAttenuation(d / radius, uLightColorInt[i].a);
                    vec3 pDir = toLight / max(d, 0.001);
                    float pNdl = max(dot(n, pDir), 0.0);
                    accum += uLightColorInt[i].rgb * (att * (0.25 + 0.75 * pNdl));
                    if (hasPointLightSss) {
                        pointLightSss += evalSkinSubsurface(
                            n,
                            viewDir,
                            pDir,
                            uLightColorInt[i].rgb * att,
                            base.rgb,
                            pointSssColor,
                            pointSssThickness,
                            pointSssPower
                        );
                    }
                }
            }
            """,
            indent,
        )
    }

    internal fun applyWaterFogSnippet(
        highpQualifier: String,
        indent: String,
        linearSpace: Boolean = false,
        useFogInscatterAlpha: Boolean = false,
    ): String {
        val waterFogRgbExpr = if (linearSpace) "srgbToLinear(fogColor)" else "fogColor"
        val inscatterExpr = if (useFogInscatterAlpha) "waterFogRgb * (L * gFogInscatterAlpha)" else "waterFogRgb * L"
        return indentBlock(
            """
            vec3 applyWaterFog(
                vec3 color,
                $highpQualifier vec3 fragPos,
                $highpQualifier vec3 eyePos,
                $highpQualifier float waterHeight,
                vec3 fogColor,
                float kd,
                float ks
            ) {
                $highpQualifier vec3 delta = fragPos - eyePos;
                $highpQualifier float rayLen = length(delta);
                $highpQualifier vec3 view = delta / max(rayLen, 1e-5);
                $highpQualifier float es = -view.z;
                $highpQualifier float e0 = max(waterHeight - eyePos.z, 0.0);
                $highpQualifier float t = (waterHeight - eyePos.z) / min(view.z, -1e-6);
                $highpQualifier vec3 int_v = mix(eyePos + view * t, eyePos, step(eyePos.z, waterHeight));
                $highpQualifier float depth = length(fragPos - int_v);
                $highpQualifier float l = max(depth, 0.1);
                float t1 = -kd * pow(0.98, ks * e0);
                float t2 = kd + ks * es;
                float t3 = pow(0.98, t2 * l) - 1.0;
                float inscatter = abs(t2) < 1e-4 ? t1 * l * log(0.98) : t1 / t2 * t3;
                float L = pow(clamp(inscatter, 0.0, 1.0), 1.0 / 1.7);
                float D = pow(0.98, l * kd);
                vec3 waterFogRgb = $waterFogRgbExpr;
                return color * D + $inscatterExpr;
            }
            """,
            indent,
        )
    }

    internal fun litFogAndToneMapTailSnippet(
        highpQualifier: String,
        outAssign: String,
        indent: String,
        linearSpace: Boolean = false,
    ): String {
        val fogExpr =
            if (linearSpace) {
                "vec3 fogTint = mix(fogLin, fogInscatterLin, sunScatter) * gFogInscatterAlpha;"
            } else {
                "vec3 fogTint = mix(uFogColor, uFogInscatterColor, sunScatter);"
            }
        val toneMapExpr =
            if (linearSpace) {
                "outCol = max(outCol, vec3(0.0));\n            if (uToneMapEnabled > 0.5) outCol = linearToSrgb(acesFilm(outCol));"
            } else {
                "if (uToneMapEnabled > 0.5) outCol = acesFilm(outCol);"
            }
        val premulExpr =
            if (linearSpace) {
                "if (uPremulAlpha > 0.5 && (uPbrParams.z <= 0.5 || uToneMapEnabled > 0.5)) outCol *= base.a;"
            } else {
                "if (uPremulAlpha > 0.5) outCol *= base.a;"
            }
        return indentBlock(
            """
            vec3 outCol;
            if (vWorldPos.z <= uWaterHeight && uSuppressUnderwaterCamFog < 0.5) {
                outCol = applyWaterFog(lit, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
            } else if (uCameraPos.z > uWaterHeight || uSuppressUnderwaterCamFog > 0.5) {
                $highpQualifier float fogCamZ = uSuppressUnderwaterCamFog > 0.5 ? max(uCameraPos.z, uWaterHeight) : uCameraPos.z;
                float heightAtten = exp(-max(vWorldPos.z - fogCamZ, 0.0) * max(uFogHeightFalloff, 0.0));
                float fogFactor = clamp((1.0 - exp(-max(dist - 36.0, 0.0) * max(uFogDensity, 0.0014))) * heightAtten, 0.0, 0.78);
                float sunScatter = pow(max(dot(-viewDir, lDir), 0.0), 6.0) * 0.32;
                $fogExpr
                outCol = mix(lit, fogTint, clamp(fogFactor, 0.0, 1.0));
            } else {
                $highpQualifier float tWater = clamp((uWaterHeight - uCameraPos.z) / max(vWorldPos.z - uCameraPos.z, 1e-5), 0.0, 1.0);
                $highpQualifier vec3 surfacePos = mix(uCameraPos, vWorldPos, tWater);
                $highpQualifier float airDist = length(vWorldPos - surfacePos);
                float heightAtten = exp(-max(vWorldPos.z - uWaterHeight, 0.0) * max(uFogHeightFalloff, 0.0));
                float fogFactor = clamp((1.0 - exp(-max(airDist - 36.0, 0.0) * max(uFogDensity, 0.0014))) * heightAtten, 0.0, 0.78);
                float sunScatter = pow(max(dot(-viewDir, lDir), 0.0), 6.0) * 0.32;
                $fogExpr
                vec3 aboveCol = mix(lit, fogTint, clamp(fogFactor, 0.0, 1.0));
                outCol = applyWaterFog(aboveCol, surfacePos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
            }
            $toneMapExpr
            $premulExpr
            $outAssign = vec4(outCol, base.a);
            """,
            indent,
        )
    }

    fun shaderPair(
        id: GlesShaderProgramId,
        useEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair = when (id) {
        GlesShaderProgramId.SKY -> GlesEnvironmentShaders.skyShader(useEs3)
        GlesShaderProgramId.SKY_CLOUDS -> GlesEnvironmentShaders.skyCloudsShader(useEs3, profile)
        GlesShaderProgramId.TERRAIN -> GlesTerrainAndWaterShaders.terrainShader(useEs3)
        GlesShaderProgramId.PRIM_LIT -> GlesLitShaders.primLitShader(useEs3, profile)
        GlesShaderProgramId.PRIM_LIT_EXT -> GlesLitExtShaders.primLitExtShader(useEs3, profile)
        GlesShaderProgramId.PRIM_UNLIT -> GlesLitShaders.primUnlitShader(useEs3, profile)
        GlesShaderProgramId.RIGGED_MESH -> GlesLitShaders.riggedMeshShader(useEs3, profile)
        GlesShaderProgramId.RIGGED_MESH_EXT -> GlesLitExtShaders.riggedMeshExtShader(useEs3, profile)
        GlesShaderProgramId.WATER -> GlesTerrainAndWaterShaders.waterShader(useEs3)
        GlesShaderProgramId.PARTICLE -> GlesEnvironmentShaders.particleShader(useEs3, profile)
        GlesShaderProgramId.HUD -> GlesEnvironmentShaders.hudShader(useEs3)
        GlesShaderProgramId.GOD_RAYS -> GlesEnvironmentShaders.godRaysShader(useEs3)
        GlesShaderProgramId.POST_BLOOM -> buildGlesPostBloomShader(useEs3)
        GlesShaderProgramId.SHADOW_DEPTH -> GlesEnvironmentShaders.shadowDepthShader(useEs3)
        GlesShaderProgramId.SHADOW_RIGGED -> GlesEnvironmentShaders.shadowRiggedShader(useEs3)
        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> GlesEnvironmentShaders.shadowDepthMaskedShader(useEs3)
        GlesShaderProgramId.SHADOW_RIGGED_MASKED -> GlesEnvironmentShaders.shadowRiggedMaskedShader(useEs3)
        GlesShaderProgramId.WEATHER_PRECIP -> GlesEnvironmentShaders.weatherPrecipShader(useEs3)
        GlesShaderProgramId.AVATAR_SILHOUETTE -> GlesLitShaders.avatarSilhouetteShader(useEs3)
    }

    /**
     * Returns the OpenGL ES 3.0 (`#version 300 es`) hardware-instanced shader pair for [id] using
     * `InstanceUniforms.uInstanceModels[gl_InstanceID]` and `uInstanceColors[gl_InstanceID]`, or
     * `null` for programs that do not support static instancing.
     */
    fun instancedShaderPair(
        id: GlesShaderProgramId,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair? = when (id) {
        GlesShaderProgramId.PRIM_LIT -> GlesLitShaders.primLitInstancedShader(profile)
        GlesShaderProgramId.PRIM_LIT_EXT -> GlesLitExtShaders.primLitExtInstancedShader(profile)
        GlesShaderProgramId.PRIM_UNLIT -> GlesLitShaders.primUnlitInstancedShader(profile)
        GlesShaderProgramId.SHADOW_DEPTH -> GlesEnvironmentShaders.shadowDepthInstancedShader()
        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> GlesEnvironmentShaders.shadowDepthMaskedInstancedShader()
        else -> null
    }

    fun requiredAttributes(id: GlesShaderProgramId): List<String> = when (id) {
        GlesShaderProgramId.SKY,
        GlesShaderProgramId.SKY_CLOUDS,
        -> {
            listOf("aPosition")
        }

        GlesShaderProgramId.TERRAIN -> {
            listOf("aPosition", "aNormal", "aUv")
        }

        GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.PRIM_LIT_EXT -> {
            listOf("aPosition", "aNormal", "aUv", "aTangent")
        }

        GlesShaderProgramId.PRIM_UNLIT, GlesShaderProgramId.HUD -> {
            listOf("aPosition", "aNormal", "aUv")
        }

        GlesShaderProgramId.RIGGED_MESH,
        GlesShaderProgramId.RIGGED_MESH_EXT,
        -> {
            listOf("aPosition", "aNormal", "aUv", "aJoints", "aWeights", "aTangent")
        }

        GlesShaderProgramId.AVATAR_SILHOUETTE -> {
            listOf("aPosition", "aNormal", "aUv", "aJoints", "aWeights")
        }

        GlesShaderProgramId.WATER -> {
            listOf("aPosition", "aUv")
        }

        GlesShaderProgramId.PARTICLE -> {
            listOf("aPosition", "aColor", "aUv", "aParticleParams")
        }

        GlesShaderProgramId.GOD_RAYS, GlesShaderProgramId.POST_BLOOM -> {
            listOf("aPosition", "aUv")
        }

        GlesShaderProgramId.SHADOW_DEPTH -> {
            listOf("aPosition")
        }

        GlesShaderProgramId.SHADOW_RIGGED -> {
            listOf("aPosition", "aJoints", "aWeights")
        }

        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> {
            listOf("aPosition", "aUv")
        }

        GlesShaderProgramId.SHADOW_RIGGED_MASKED -> {
            listOf("aPosition", "aUv", "aJoints", "aWeights")
        }

        GlesShaderProgramId.WEATHER_PRECIP -> {
            listOf("aPosition", "aUv", "aSeed")
        }
    }
}

/** One linked GLES program with cached attribute, uniform, and ES 3.0 UBO binding metadata. */
class GlesProgram(
    val id: GlesShaderProgramId,
    val handle: Int,
    val glslVersionLabel: String,
    val maxBones: Int,
    val usesFrameUbo: Boolean = false,
    val usesBoneUbo: Boolean = false,
    val usesInstanceUbo: Boolean = false,
    val isEs3Shader: Boolean = GlesShaderCatalog.isEs3VersionLabel(glslVersionLabel),
) {
    private val uniformCache = HashMap<String, Int>()
    private val attribCache = HashMap<String, Int>()

    // Cached per-draw uniform locations (populated once after linking via resolveDrawLocations()).
    var uBonesLoc: Int = -1
        private set
    var uPbrParamsLoc: Int = -1
        private set
    var uPbrMapFlagsLoc: Int = -1
        private set
    var uPbrMapFlipYLoc: Int = -1
        private set
    var uSpecularMapParamsLoc: Int = -1
        private set
    var uNormalScaleLoc: Int = -1
        private set
    var uOcclusionStrengthLoc: Int = -1
        private set
    var uIorLoc: Int = -1
        private set
    var uGltfSpecularLoc: Int = -1
        private set
    var uClearCoatParamsLoc: Int = -1
        private set
    var uSheenParamsLoc: Int = -1
        private set
    var uExtMapFlagsLoc: Int = -1
        private set
    var uExtMapFlipYLoc: Int = -1
        private set
    var uExtChannelParamsLoc: Int = -1
        private set
    var uAnisotropyParamsLoc: Int = -1
        private set
    var uIridescenceParamsLoc: Int = -1
        private set
    var uSubsurfaceParamsLoc: Int = -1
        private set
    var uSubsurfaceColorLoc: Int = -1
        private set
    var uTransmissionParamsLoc: Int = -1
        private set
    var uVolumeAbsorptionLoc: Int = -1
        private set
    var uTransmissionMapParamsLoc: Int = -1
        private set
    var uKhrBaseXformLoc: Int = -1
        private set
    var uKhrBaseRotLoc: Int = -1
        private set
    var uKhrNormalXformLoc: Int = -1
        private set
    var uKhrNormalRotLoc: Int = -1
        private set
    var uKhrMrXformLoc: Int = -1
        private set
    var uKhrMrRotLoc: Int = -1
        private set
    var uKhrEmissiveXformLoc: Int = -1
        private set
    var uKhrEmissiveRotLoc: Int = -1
        private set
    var uKhrOcclusionXformLoc: Int = -1
        private set
    var uKhrOcclusionRotLoc: Int = -1
        private set
    var uKhrSpecularXformLoc: Int = -1
        private set
    var uKhrSpecularRotLoc: Int = -1
        private set
    var uKhrTransmissionXformLoc: Int = -1
        private set
    var uKhrTransmissionRotLoc: Int = -1
        private set
    var uKhrThicknessXformLoc: Int = -1
        private set
    var uKhrThicknessRotLoc: Int = -1
        private set
    var uKhrClearcoatXformLoc: Int = -1
        private set
    var uKhrClearcoatRotLoc: Int = -1
        private set
    var uKhrClearcoatNormalXformLoc: Int = -1
        private set
    var uKhrClearcoatNormalRotLoc: Int = -1
        private set
    var uKhrSheenXformLoc: Int = -1
        private set
    var uKhrSheenRotLoc: Int = -1
        private set
    var uKhrAnisotropyXformLoc: Int = -1
        private set
    var uKhrAnisotropyRotLoc: Int = -1
        private set
    var uEmissiveFactorLoc: Int = -1
        private set
    var uEmissiveMaskLoc: Int = -1
        private set
    var uLegacyNormalUvLoc: Int = -1
        private set
    var uLegacySpecularModeLoc: Int = -1
        private set
    var uSpecColorLoc: Int = -1
        private set
    var uSpecExpLoc: Int = -1
        private set
    var uEnvIntensityLoc: Int = -1
        private set
    var uModelLoc: Int = -1
        private set
    var uColorLoc: Int = -1
        private set
    var uUvTransformLoc: Int = -1
        private set
    var uUvRotLoc: Int = -1
        private set
    var uTexFlipYLoc: Int = -1
        private set
    var uColorTexLinearLoc: Int = -1
        private set
    var uAlphaCutoffLoc: Int = -1
        private set
    var uGlowLoc: Int = -1
        private set
    var uFullbrightLoc: Int = -1
        private set
    var uPremulAlphaLoc: Int = -1
        private set
    var uOrthoProjLoc: Int = -1
        private set
    var uTexLoc: Int = -1
        private set
    var uSilhouetteColorLoc: Int = -1
        private set
    var uFillColorLoc: Int = -1
        private set
    var uSilhouetteParamsLoc: Int = -1
        private set
    var uRevealParamsLoc: Int = -1
        private set
    var uMirrorParamsLoc: Int = -1
        private set
    var uMirrorViewProjLoc: Int = -1
        private set
    var uBlendAlphaLoc: Int = -1
        private set

    // Cached vertex attribute locations for the ES 2.0 VBO fallback path.
    var aPositionLoc: Int = -1
        private set
    var aNormalLoc: Int = -1
        private set
    var aUvLoc: Int = -1
        private set
    var aJointsLoc: Int = -1
        private set
    var aWeightsLoc: Int = -1
        private set
    var aTangentLoc: Int = -1
        private set

    /**
     * Resolve and cache all per-draw uniform and vertex attribute locations once after linking.
     * Kept out of the constructor so JVM unit tests can construct [GlesProgram] without an EGL context.
     */
    fun resolveDrawLocations(
        uniformLookup: (String) -> Int = ::uniform,
        attribLookup: (String) -> Int = ::attrib,
    ) {
        uBonesLoc = uniformLookup("uBones")
        uPbrParamsLoc = uniformLookup("uPbrParams")
        uPbrMapFlagsLoc = uniformLookup("uPbrMapFlags")
        uPbrMapFlipYLoc = uniformLookup("uPbrMapFlipY")
        uSpecularMapParamsLoc = uniformLookup("uSpecularMapParams")
        uNormalScaleLoc = uniformLookup("uNormalScale")
        uOcclusionStrengthLoc = uniformLookup("uOcclusionStrength")
        uIorLoc = uniformLookup("uIor")
        uGltfSpecularLoc = uniformLookup("uGltfSpecular")
        uClearCoatParamsLoc = uniformLookup("uClearCoatParams")
        uSheenParamsLoc = uniformLookup("uSheenParams")
        uExtMapFlagsLoc = uniformLookup("uExtMapFlags")
        uExtMapFlipYLoc = uniformLookup("uExtMapFlipY")
        uExtChannelParamsLoc = uniformLookup("uExtChannelParams")
        uAnisotropyParamsLoc = uniformLookup("uAnisotropyParams")
        uIridescenceParamsLoc = uniformLookup("uIridescenceParams")
        uSubsurfaceParamsLoc = uniformLookup("uSubsurfaceParams")
        uSubsurfaceColorLoc = uniformLookup("uSubsurfaceColor")
        uTransmissionParamsLoc = uniformLookup("uTransmissionParams")
        uVolumeAbsorptionLoc = uniformLookup("uVolumeAbsorption")
        uTransmissionMapParamsLoc = uniformLookup("uTransmissionMapParams")
        uKhrBaseXformLoc = uniformLookup("uKhrBaseXform")
        uKhrBaseRotLoc = uniformLookup("uKhrBaseRot")
        uKhrNormalXformLoc = uniformLookup("uKhrNormalXform")
        uKhrNormalRotLoc = uniformLookup("uKhrNormalRot")
        uKhrMrXformLoc = uniformLookup("uKhrMrXform")
        uKhrMrRotLoc = uniformLookup("uKhrMrRot")
        uKhrEmissiveXformLoc = uniformLookup("uKhrEmissiveXform")
        uKhrEmissiveRotLoc = uniformLookup("uKhrEmissiveRot")
        uKhrOcclusionXformLoc = uniformLookup("uKhrOcclusionXform")
        uKhrOcclusionRotLoc = uniformLookup("uKhrOcclusionRot")
        uKhrSpecularXformLoc = uniformLookup("uKhrSpecularXform")
        uKhrSpecularRotLoc = uniformLookup("uKhrSpecularRot")
        uKhrTransmissionXformLoc = uniformLookup("uKhrTransmissionXform")
        uKhrTransmissionRotLoc = uniformLookup("uKhrTransmissionRot")
        uKhrThicknessXformLoc = uniformLookup("uKhrThicknessXform")
        uKhrThicknessRotLoc = uniformLookup("uKhrThicknessRot")
        uKhrClearcoatXformLoc = uniformLookup("uKhrClearcoatXform")
        uKhrClearcoatRotLoc = uniformLookup("uKhrClearcoatRot")
        uKhrClearcoatNormalXformLoc = uniformLookup("uKhrClearcoatNormalXform")
        uKhrClearcoatNormalRotLoc = uniformLookup("uKhrClearcoatNormalRot")
        uKhrSheenXformLoc = uniformLookup("uKhrSheenXform")
        uKhrSheenRotLoc = uniformLookup("uKhrSheenRot")
        uKhrAnisotropyXformLoc = uniformLookup("uKhrAnisotropyXform")
        uKhrAnisotropyRotLoc = uniformLookup("uKhrAnisotropyRot")
        uEmissiveFactorLoc = uniformLookup("uEmissiveFactor")
        uEmissiveMaskLoc = uniformLookup("uEmissiveMask")
        uLegacyNormalUvLoc = uniformLookup("uLegacyNormalUv")
        uLegacySpecularModeLoc = uniformLookup("uLegacySpecularMode")
        uSpecColorLoc = uniformLookup("uSpecColor")
        uSpecExpLoc = uniformLookup("uSpecExp")
        uEnvIntensityLoc = uniformLookup("uEnvIntensity")
        uModelLoc = uniformLookup("uModel")
        uColorLoc = uniformLookup("uColor")
        uUvTransformLoc = uniformLookup("uUvTransform")
        uUvRotLoc = uniformLookup("uUvRot")
        uTexFlipYLoc = uniformLookup("uTexFlipY")
        uColorTexLinearLoc = uniformLookup("uColorTexLinear")
        uAlphaCutoffLoc = uniformLookup("uAlphaCutoff")
        uGlowLoc = uniformLookup("uGlow")
        uFullbrightLoc = uniformLookup("uFullbright")
        uPremulAlphaLoc = uniformLookup("uPremulAlpha")
        uOrthoProjLoc = uniformLookup("uOrthoProj")
        uTexLoc = uniformLookup("uTex")
        uSilhouetteColorLoc = uniformLookup("uSilhouetteColor")
        uFillColorLoc = uniformLookup("uFillColor")
        uSilhouetteParamsLoc = uniformLookup("uSilhouetteParams")
        uRevealParamsLoc = uniformLookup("uRevealParams")
        uMirrorParamsLoc = uniformLookup("uMirrorParams")
        uMirrorViewProjLoc = uniformLookup("uMirrorViewProj")
        uBlendAlphaLoc = uniformLookup("uBlendAlpha")

        aPositionLoc = attribLookup("aPosition")
        aNormalLoc = attribLookup("aNormal")
        aUvLoc = attribLookup("aUv")
        aJointsLoc = attribLookup("aJoints")
        aWeightsLoc = attribLookup("aWeights")
        aTangentLoc = attribLookup("aTangent")
    }

    fun use() {
        GLES20.glUseProgram(handle)
    }

    fun uniform(name: String): Int = uniformCache.getOrPut(name) {
        val direct = GLES20.glGetUniformLocation(handle, name)
        if (direct >= 0) direct else GLES20.glGetUniformLocation(handle, "$name[0]")
    }

    fun attrib(name: String): Int = attribCache.getOrPut(name) { GLES20.glGetAttribLocation(handle, name) }

    fun destroy() {
        if (handle != 0) GLES20.glDeleteProgram(handle)
        uniformCache.clear()
        attribCache.clear()
        uBonesLoc = -1
        uPbrParamsLoc = -1
        uPbrMapFlagsLoc = -1
        uPbrMapFlipYLoc = -1
        uSpecularMapParamsLoc = -1
        uNormalScaleLoc = -1
        uOcclusionStrengthLoc = -1
        uIorLoc = -1
        uGltfSpecularLoc = -1
        uClearCoatParamsLoc = -1
        uSheenParamsLoc = -1
        uExtMapFlagsLoc = -1
        uExtMapFlipYLoc = -1
        uExtChannelParamsLoc = -1
        uAnisotropyParamsLoc = -1
        uIridescenceParamsLoc = -1
        uSubsurfaceParamsLoc = -1
        uSubsurfaceColorLoc = -1
        uTransmissionParamsLoc = -1
        uVolumeAbsorptionLoc = -1
        uTransmissionMapParamsLoc = -1
        uKhrBaseXformLoc = -1
        uKhrBaseRotLoc = -1
        uKhrNormalXformLoc = -1
        uKhrNormalRotLoc = -1
        uKhrMrXformLoc = -1
        uKhrMrRotLoc = -1
        uKhrEmissiveXformLoc = -1
        uKhrEmissiveRotLoc = -1
        uKhrOcclusionXformLoc = -1
        uKhrOcclusionRotLoc = -1
        uKhrSpecularXformLoc = -1
        uKhrSpecularRotLoc = -1
        uKhrTransmissionXformLoc = -1
        uKhrTransmissionRotLoc = -1
        uKhrThicknessXformLoc = -1
        uKhrThicknessRotLoc = -1
        uKhrClearcoatXformLoc = -1
        uKhrClearcoatRotLoc = -1
        uKhrClearcoatNormalXformLoc = -1
        uKhrClearcoatNormalRotLoc = -1
        uKhrSheenXformLoc = -1
        uKhrSheenRotLoc = -1
        uKhrAnisotropyXformLoc = -1
        uKhrAnisotropyRotLoc = -1
        uEmissiveFactorLoc = -1
        uEmissiveMaskLoc = -1
        uLegacyNormalUvLoc = -1
        uLegacySpecularModeLoc = -1
        uSpecColorLoc = -1
        uSpecExpLoc = -1
        uEnvIntensityLoc = -1
        uModelLoc = -1
        uColorLoc = -1
        uUvTransformLoc = -1
        uUvRotLoc = -1
        uTexFlipYLoc = -1
        uColorTexLinearLoc = -1
        uAlphaCutoffLoc = -1
        uGlowLoc = -1
        uFullbrightLoc = -1
        uPremulAlphaLoc = -1
        uOrthoProjLoc = -1
        uTexLoc = -1
        uSilhouetteColorLoc = -1
        uFillColorLoc = -1
        uSilhouetteParamsLoc = -1
        uRevealParamsLoc = -1
        uMirrorParamsLoc = -1
        uMirrorViewProjLoc = -1
        uBlendAlphaLoc = -1
        aPositionLoc = -1
        aNormalLoc = -1
        aUvLoc = -1
        aJointsLoc = -1
        aWeightsLoc = -1
        aTangentLoc = -1
    }
}

/**
 * Compiles, links, and caches all OpenGL ES shader programs with automatic ES 3.0 -> ES 2.0
 * per-program fallback, canonical attribute slot binding, ES 3.0 UBO binding, staged core vs.
 * deferred compilation, and [MaterialCompileRecord] diagnostics tracking.
 */
class GlesShaderLibrary(
    private val preferEs3: Boolean,
    deviceTier: DeviceTier = DeviceTier.STANDARD,
    shadowDetail: Int = 1,
    private val compilerDelegate: ((GlesShaderProgramId) -> Pair<GlesProgram?, MaterialCompileRecord>)? = null,
    private val allowTerrainPbrArrays: Boolean = true,
    private val instancedCompilerDelegate: ((GlesShaderProgramId) -> Pair<GlesProgram?, MaterialCompileRecord>)? = null,
    private val programDestroyer: ((GlesProgram) -> Unit)? = null,
) {
    private val programs = HashMap<GlesShaderProgramId, GlesProgram>()
    private val attempted = HashSet<GlesShaderProgramId>()
    private val records = LinkedHashMap<GlesShaderProgramId, MaterialCompileRecord>()
    private val instancedPrograms = HashMap<GlesShaderProgramId, GlesProgram>()
    private val attemptedInstanced = HashSet<GlesShaderProgramId>()
    private val instancedRecords = LinkedHashMap<GlesShaderProgramId, MaterialCompileRecord>()
    private var frameCompileBudget: Int = Int.MAX_VALUE
    private var compilesThisFrame: Int = 0

    /** Active ES 3.0 shader complexity profile derived from [DeviceTier]. */
    var shaderProfile: GlesShaderProfile = GlesShaderProfile.forDeviceTier(deviceTier)
        private set

    /** True when the ES 3.0 4-array PBR terrain shader should be compiled for the active profile. */
    internal val useEs3TerrainShader: Boolean
        get() = shouldUseGlesEs3TerrainShader(
            isEs3 = preferEs3,
            allowTerrainPbrArrays = allowTerrainPbrArrays,
            deviceTier = if (shaderProfile == GlesShaderProfile.CONSTRAINED) DeviceTier.CONSTRAINED else DeviceTier.STANDARD,
        )

    /** Current deferred shader warmup eligibility policy for this GL context. */
    var warmupPolicy: GlesShaderWarmupPolicy =
        GlesShaderWarmupPolicy.resolve(
            preferEs3 = preferEs3,
            deviceTier = deviceTier,
            shadowDetail = shadowDetail,
        )
        private set

    /** True while any currently eligible deferred shader program has not yet been compiled or attempted. */
    val hasPendingDeferredPrograms: Boolean
        get() = DEFERRED_PROGRAMS.any { it !in attempted && warmupPolicy.isEligibleForWarmup(it) }

    /** True while any eligible ES 3.0 hardware-instanced shader variant has not yet been attempted. */
    val hasPendingInstancedPrograms: Boolean
        get() = preferEs3 &&
            GlesShaderCatalog.INSTANCED_PROGRAM_IDS.any { id ->
                id !in attemptedInstanced && warmupPolicy.isEligibleForWarmup(id)
            }

    /** Number of GLES shader programs successfully compiled and ready for rendering. */
    val warmedVariantCount: Int
        get() = programs.size

    /** Total number of core plus eligible deferred shader programs scheduled for warmup under the active policy. */
    val scheduledWarmupCount: Int
        get() = CORE_PROGRAMS.size + warmupPolicy.selectDeferredWarmupPrograms().size

    /**
     * Re-evaluate deferred warmup eligibility when [deviceTier] or [shadowDetail] changes at runtime.
     * Avoids heap allocation when the effective policy is unchanged.
     */
    fun updateWarmupPolicy(
        deviceTier: DeviceTier,
        shadowDetail: Int,
    ) {
        val tierPolicy = RenderTierPolicy.forTier(deviceTier)
        if (warmupPolicy.tierPolicy == tierPolicy && warmupPolicy.shadowDetail == shadowDetail) {
            return
        }
        warmupPolicy = GlesShaderWarmupPolicy(
            preferEs3 = preferEs3,
            tierPolicy = tierPolicy,
            shadowDetail = shadowDetail,
        )
    }

    /** Re-evaluate deferred warmup eligibility using an explicit [GlesShaderWarmupPolicy]. */
    fun updateWarmupPolicy(policy: GlesShaderWarmupPolicy) {
        val normalized = if (policy.preferEs3 == preferEs3) policy else policy.copy(preferEs3 = preferEs3)
        if (normalized != warmupPolicy) {
            warmupPolicy = normalized
        }
    }

    /**
     * Switch the active ES 3.0 [shaderProfile] when [deviceTier] transitions into or out of
     * [DeviceTier.CONSTRAINED]. Must be invoked on the GL thread with a current EGL context so
     * evicted profile-sensitive programs are deleted cleanly; returns `true` when the profile
     * changed.
     */
    fun updateShaderProfile(deviceTier: DeviceTier): Boolean = updateShaderProfile(GlesShaderProfile.forDeviceTier(deviceTier))

    /**
     * Switch the active ES 3.0 [shaderProfile] to [nextProfile], destroying and evicting any
     * compiled profile-sensitive programs (`TERRAIN`, `PRIM_LIT`, `PRIM_UNLIT`, `RIGGED_MESH`,
     * `PARTICLE`, and their instanced variants) so subsequent draws or warmups compile the new
     * profile cleanly.
     */
    fun updateShaderProfile(nextProfile: GlesShaderProfile): Boolean {
        if (nextProfile == shaderProfile) return false
        shaderProfile = nextProfile
        if (!preferEs3) return true
        for (id in GlesShaderCatalog.PROFILE_SENSITIVE_PROGRAM_IDS) {
            programs.remove(id)?.let(::destroyStandardProgram)
            attempted.remove(id)
            records.remove(id)
            instancedPrograms.remove(id)?.let(::destroyInstancedProgram)
            attemptedInstanced.remove(id)
            instancedRecords.remove(id)
        }
        return true
    }

    /** Resolve the shader source pair that [compileProgram] will compile for [id] under the active profile. */
    internal fun resolvedShaderPair(id: GlesShaderProgramId): GlesShaderPair = GlesShaderCatalog.shaderPair(id, useEs3 = shouldUseEs3Program(id), profile = shaderProfile)

    /** Resolve the instanced ES 3.0 shader source pair that [compileInstancedProgram] will compile for [id]. */
    internal fun resolvedInstancedShaderPair(id: GlesShaderProgramId): GlesShaderPair? = if (preferEs3) GlesShaderCatalog.instancedShaderPair(id, profile = shaderProfile) else null

    /**
     * Compile only the 4 core first-frame shaders (`SKY`, `TERRAIN`, `PRIM_LIT`, `PRIM_UNLIT`)
     * during `surfaceCreated` so GL initialization completes without multi-shader frame stalls.
     */
    fun compileCore() {
        for (id in CORE_PROGRAMS) {
            if (id !in attempted) {
                compileProgram(id)
            }
        }
    }

    /** Eagerly compile any remaining unattempted shader programs. */
    fun compileAll() {
        for (id in GlesShaderProgramId.entries) {
            if (id !in attempted) {
                compileProgram(id)
            }
        }
    }

    /**
     * Reset the per-frame lazy compilation budget at the start of a GL frame.
     * Limits on-demand + warmup compiles to [maxCompilesPerFrame] (default 2) so deferred
     * shaders stream in smoothly without dropping frames.
     */
    fun beginFrame(maxCompilesPerFrame: Int = DEFAULT_FRAME_COMPILE_BUDGET) {
        frameCompileBudget = maxCompilesPerFrame.coerceAtLeast(0)
        compilesThisFrame = 0
    }

    /**
     * Compile up to [maxPrograms] unattempted eligible deferred shaders within the current frame's
     * compile budget. Returns the number of programs compiled in this call.
     */
    fun warmUpNext(maxPrograms: Int = DEFAULT_WARMUP_PER_FRAME): Int {
        if (!hasPendingDeferredPrograms || maxPrograms <= 0) return 0
        val remainingBudget = (frameCompileBudget - compilesThisFrame).coerceAtLeast(0)
        val limit = minOf(maxPrograms, remainingBudget)
        if (limit <= 0) return 0
        var compiled = 0
        for (id in DEFERRED_PROGRAMS) {
            if (compiled >= limit) break
            if (id !in attempted && warmupPolicy.isEligibleForWarmup(id)) {
                compileProgram(id)
                compilesThisFrame++
                compiled++
            }
        }
        return compiled
    }

    /** True when [id] should compile its GLSL ES 3.0 variant rather than the lightweight ES 2.0 variant. */
    internal fun shouldUseEs3Program(id: GlesShaderProgramId): Boolean = preferEs3 && (id != GlesShaderProgramId.TERRAIN || (useEs3TerrainShader && shaderProfile != GlesShaderProfile.CONSTRAINED))

    /** Non-compiling lookup for capability checks or diagnostics. */
    fun peek(id: GlesShaderProgramId): GlesProgram? = programs[id]

    /** Non-compiling lookup for an ES 3.0 hardware-instanced variant of [id]. */
    fun peekInstanced(id: GlesShaderProgramId): GlesProgram? = instancedPrograms[id]

    /**
     * Compile up to [maxPrograms] unattempted eligible ES 3.0 instanced shader variants within the
     * current frame's compile budget. Returns the number of variants compiled in this call.
     */
    fun warmUpInstancedNext(maxPrograms: Int = DEFAULT_WARMUP_PER_FRAME): Int {
        if (!hasPendingInstancedPrograms || maxPrograms <= 0) return 0
        val remainingBudget = (frameCompileBudget - compilesThisFrame).coerceAtLeast(0)
        val limit = minOf(maxPrograms, remainingBudget)
        if (limit <= 0) return 0
        var compiled = 0
        for (id in GlesShaderCatalog.INSTANCED_PROGRAM_IDS) {
            if (compiled >= limit) break
            if (id !in attemptedInstanced && warmupPolicy.isEligibleForWarmup(id)) {
                compileInstancedProgram(id)
                compilesThisFrame++
                compiled++
            }
        }
        return compiled
    }

    /**
     * Return the compiled ES 3.0 instanced variant for [id], compiling it lazily on demand within
     * the current frame's compile budget. Returns `null` on ES 2.0 contexts, for unsupported
     * program IDs, when compilation fails, or while deferred compilation waits for frame budget.
     */
    fun getInstanced(id: GlesShaderProgramId): GlesProgram? {
        if (!preferEs3 || !GlesShaderCatalog.supportsInstancing(id)) return null
        instancedPrograms[id]?.let { return it }
        if (id in attemptedInstanced) return null
        if (compilesThisFrame < frameCompileBudget) {
            compileInstancedProgram(id)
            compilesThisFrame++
        }
        return instancedPrograms[id]
    }

    /** Expected max bone count for GPU skinning without forcing premature shader compilation. */
    fun maxBonesForRiggedMesh(): Int = programs[GlesShaderProgramId.RIGGED_MESH]?.maxBones
        ?: if (preferEs3) GlesShaderCatalog.MAX_GPU_BONES_ES3 else GlesShaderCatalog.MAX_GPU_BONES_ES2

    /**
     * Return the compiled program for [id], compiling it lazily on demand if it has not yet
     * been attempted and the current frame's compile budget allows.
     */
    operator fun get(id: GlesShaderProgramId): GlesProgram? {
        programs[id]?.let { return it }
        if (id in attempted) return null
        if (compilesThisFrame < frameCompileBudget) {
            compileProgram(id)
            compilesThisFrame++
        }
        return programs[id]
    }

    fun compileRecords(): List<MaterialCompileRecord> = if (instancedRecords.isEmpty()) {
        records.values.toList()
    } else {
        ArrayList<MaterialCompileRecord>(records.size + instancedRecords.size).apply {
            addAll(records.values)
            addAll(instancedRecords.values)
        }
    }

    fun destroy() {
        for (p in programs.values) destroyStandardProgram(p)
        for (p in instancedPrograms.values) destroyInstancedProgram(p)
        programs.clear()
        attempted.clear()
        records.clear()
        instancedPrograms.clear()
        attemptedInstanced.clear()
        instancedRecords.clear()
    }

    private fun destroyStandardProgram(program: GlesProgram) {
        val destroyer = programDestroyer
        if (destroyer != null) {
            destroyer(program)
        } else if (compilerDelegate == null) {
            program.destroy()
        }
    }

    private fun destroyInstancedProgram(program: GlesProgram) {
        val destroyer = programDestroyer
        if (destroyer != null) {
            destroyer(program)
        } else if (instancedCompilerDelegate == null) {
            program.destroy()
        }
    }

    private fun compileInstancedProgram(id: GlesShaderProgramId) {
        attemptedInstanced += id
        val delegate = instancedCompilerDelegate
        if (delegate != null) {
            val (program, record) = delegate(id)
            if (program != null) {
                instancedPrograms[id] = program
            }
            instancedRecords[id] = record
            return
        }
        val es3 = GlesShaderCatalog.instancedShaderPair(id, profile = shaderProfile) ?: return
        val t0 = SystemClock.elapsedRealtime()
        val (handle, err) = linkPair(id, es3)
        if (handle != 0) {
            var usesFrameUbo = false
            var usesInstanceUbo = false
            val frameBlock = GLES30.glGetUniformBlockIndex(handle, "FrameUniforms")
            if (frameBlock >= 0 && frameBlock != GLES30.GL_INVALID_INDEX) {
                GLES30.glUniformBlockBinding(handle, frameBlock, GlesShaderCatalog.UBO_FRAME_BINDING)
                usesFrameUbo = true
            }
            val instanceBlock = GLES30.glGetUniformBlockIndex(handle, "InstanceUniforms")
            if (instanceBlock >= 0 && instanceBlock != GLES30.GL_INVALID_INDEX) {
                GLES30.glUniformBlockBinding(handle, instanceBlock, GlesShaderCatalog.UBO_INSTANCE_BINDING)
                usesInstanceUbo = true
            }
            if (usesInstanceUbo) {
                val program =
                    GlesProgram(
                        id = id,
                        handle = handle,
                        glslVersionLabel = es3.glslVersionLabel,
                        maxBones = 0,
                        usesFrameUbo = usesFrameUbo,
                        usesBoneUbo = false,
                        usesInstanceUbo = true,
                        isEs3Shader = true,
                    )
                program.resolveDrawLocations()
                instancedPrograms[id] = program
                instancedRecords[id] =
                    MaterialCompileRecord(
                        name = "${id.programName}_instanced",
                        source = es3.glslVersionLabel,
                        sizeBytes = es3.vertexSource.length + es3.fragmentSource.length,
                        compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                        error = null,
                    )
                return
            }
            GLES20.glDeleteProgram(handle)
            instancedRecords[id] =
                MaterialCompileRecord(
                    name = "${id.programName}_instanced",
                    source = es3.glslVersionLabel,
                    sizeBytes = es3.vertexSource.length + es3.fragmentSource.length,
                    compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                    error = "InstanceUniforms UBO block missing after link",
                )
            return
        }
        instancedRecords[id] =
            MaterialCompileRecord(
                name = "${id.programName}_instanced",
                source = es3.glslVersionLabel,
                sizeBytes = es3.vertexSource.length + es3.fragmentSource.length,
                compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                error = err ?: "Unknown instanced link failure",
            )
    }

    private fun compileProgram(id: GlesShaderProgramId) {
        attempted += id
        val delegate = compilerDelegate
        if (delegate != null) {
            val (program, record) = delegate(id)
            if (program != null) {
                programs[id] = program
            }
            records[id] = record
            return
        }

        val t0 = SystemClock.elapsedRealtime()
        if (shouldUseEs3Program(id)) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true, profile = shaderProfile)
            val (handle, err) = linkPair(id, es3)
            if (handle != 0) {
                var usesFrameUbo = false
                var usesBoneUbo = false
                val frameBlock = GLES30.glGetUniformBlockIndex(handle, "FrameUniforms")
                if (frameBlock >= 0 && frameBlock != GLES30.GL_INVALID_INDEX) {
                    GLES30.glUniformBlockBinding(handle, frameBlock, GlesShaderCatalog.UBO_FRAME_BINDING)
                    usesFrameUbo = true
                }
                val boneBlock = GLES30.glGetUniformBlockIndex(handle, "BoneUniforms")
                if (boneBlock >= 0 && boneBlock != GLES30.GL_INVALID_INDEX) {
                    GLES30.glUniformBlockBinding(handle, boneBlock, GlesShaderCatalog.UBO_BONE_BINDING)
                    usesBoneUbo = true
                }
                val program =
                    GlesProgram(
                        id = id,
                        handle = handle,
                        glslVersionLabel = es3.glslVersionLabel,
                        maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES3,
                        usesFrameUbo = usesFrameUbo,
                        usesBoneUbo = usesBoneUbo,
                        isEs3Shader = true,
                    )
                program.resolveDrawLocations()
                programs[id] = program
                records[id] =
                    MaterialCompileRecord(
                        name = id.programName,
                        source = es3.glslVersionLabel,
                        sizeBytes = es3.vertexSource.length + es3.fragmentSource.length,
                        compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                        error = null,
                    )
                return
            }
            // Fall back cleanly to GLSL ES 2.0 on drivers that reject an ES 3.0 shader.
            val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
            val (fallbackHandle, fallbackErr) = linkPair(id, es2)
            if (fallbackHandle != 0) {
                val fallbackProgram =
                    GlesProgram(
                        id = id,
                        handle = fallbackHandle,
                        glslVersionLabel = "${es2.glslVersionLabel}_fallback",
                        maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
                        isEs3Shader = false,
                    )
                fallbackProgram.resolveDrawLocations()
                programs[id] = fallbackProgram
                records[id] =
                    MaterialCompileRecord(
                        name = id.programName,
                        source = "${es2.glslVersionLabel}_fallback",
                        sizeBytes = es2.vertexSource.length + es2.fragmentSource.length,
                        compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                        error = err?.let { "ES3 fallback: $it" },
                    )
                return
            }
            records[id] =
                MaterialCompileRecord(
                    name = id.programName,
                    source = es2.glslVersionLabel,
                    sizeBytes = es2.vertexSource.length + es2.fragmentSource.length,
                    compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                    error = fallbackErr ?: err ?: "Unknown link failure",
                )
            return
        }

        val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
        val (handle, err) = linkPair(id, es2)
        if (handle != 0) {
            val program =
                GlesProgram(
                    id = id,
                    handle = handle,
                    glslVersionLabel = es2.glslVersionLabel,
                    maxBones = GlesShaderCatalog.MAX_GPU_BONES_ES2,
                    isEs3Shader = false,
                )
            program.resolveDrawLocations()
            programs[id] = program
        }
        records[id] =
            MaterialCompileRecord(
                name = id.programName,
                source = es2.glslVersionLabel,
                sizeBytes = es2.vertexSource.length + es2.fragmentSource.length,
                compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                error = err,
            )
    }

    companion object {
        const val DEFAULT_FRAME_COMPILE_BUDGET: Int = 2
        const val DEFAULT_WARMUP_PER_FRAME: Int = 1

        /** Core shaders compiled synchronously in `surfaceCreated` for immediate first-frame geometry. */
        val CORE_PROGRAMS: List<GlesShaderProgramId> =
            listOf(
                GlesShaderProgramId.SKY,
                GlesShaderProgramId.TERRAIN,
                GlesShaderProgramId.PRIM_LIT,
                GlesShaderProgramId.PRIM_UNLIT,
            )

        /** Remaining deferred shaders compiled lazily on demand or budgeted across early frames. */
        val DEFERRED_PROGRAMS: List<GlesShaderProgramId> =
            listOf(
                GlesShaderProgramId.WATER,
                GlesShaderProgramId.RIGGED_MESH,
                GlesShaderProgramId.HUD,
                GlesShaderProgramId.PARTICLE,
                GlesShaderProgramId.SHADOW_DEPTH,
                GlesShaderProgramId.SHADOW_RIGGED,
                GlesShaderProgramId.SHADOW_DEPTH_MASKED,
                GlesShaderProgramId.SHADOW_RIGGED_MASKED,
                GlesShaderProgramId.POST_BLOOM,
                GlesShaderProgramId.GOD_RAYS,
                GlesShaderProgramId.WEATHER_PRECIP,
                GlesShaderProgramId.AVATAR_SILHOUETTE,
                GlesShaderProgramId.SKY_CLOUDS,
                GlesShaderProgramId.PRIM_LIT_EXT,
                GlesShaderProgramId.RIGGED_MESH_EXT,
            )
    }

    private fun linkPair(
        id: GlesShaderProgramId,
        pair: GlesShaderPair,
    ): Pair<Int, String?> {
        val vs = compileStage(GLES20.GL_VERTEX_SHADER, pair.vertexSource)
        if (vs.first == 0) return 0 to "VS: ${vs.second}"
        val fs = compileStage(GLES20.GL_FRAGMENT_SHADER, pair.fragmentSource)
        if (fs.first == 0) {
            GLES20.glDeleteShader(vs.first)
            return 0 to "FS: ${fs.second}"
        }
        val prog = GLES20.glCreateProgram()
        if (prog == 0) {
            GLES20.glDeleteShader(vs.first)
            GLES20.glDeleteShader(fs.first)
            return 0 to "glCreateProgram returned 0"
        }
        GLES20.glAttachShader(prog, vs.first)
        GLES20.glAttachShader(prog, fs.first)
        for (attr in GlesShaderCatalog.requiredAttributes(id)) {
            val loc = GlesShaderCatalog.canonicalAttribLocation(attr)
            if (loc >= 0) GLES20.glBindAttribLocation(prog, loc, attr)
        }
        GLES20.glLinkProgram(prog)
        val status = IntArray(1)
        GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vs.first)
        GLES20.glDeleteShader(fs.first)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(prog)
            GLES20.glDeleteProgram(prog)
            return 0 to "Link: $log"
        }
        return prog to null
    }

    private fun compileStage(
        stage: Int,
        source: String,
    ): Pair<Int, String?> {
        val shader = GLES20.glCreateShader(stage)
        if (shader == 0) return 0 to "glCreateShader returned 0"
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            return 0 to log
        }
        return shader to null
    }
}
