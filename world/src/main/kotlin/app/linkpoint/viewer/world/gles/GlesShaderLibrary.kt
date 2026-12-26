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
    TERRAIN("gles_terrain"),
    PRIM_LIT("gles_prim_lit"),
    PRIM_UNLIT("gles_prim_unlit"),
    RIGGED_MESH("gles_rigged_mesh"),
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
            GlesShaderProgramId.TERRAIN,
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.RIGGED_MESH,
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

    // Uniform Buffer Object binding points for ES 3.0.
    const val UBO_FRAME_BINDING: Int = 0
    const val UBO_BONE_BINDING: Int = 1
    const val UBO_INSTANCE_BINDING: Int = 2
    const val FRAME_UBO_FLOATS: Int = 48 + MAX_POINT_LIGHTS_ES3 * 8 // 240 floats (960 bytes, std140 mat4/vec4 aligned)
    const val MAX_INSTANCES_PER_BATCH: Int = 64
    const val INSTANCE_UBO_FLOATS: Int = MAX_INSTANCES_PER_BATCH * 16 // 64 mat4 = 1,024 floats
    const val INSTANCE_UBO_BYTES: Int = INSTANCE_UBO_FLOATS * 4 // 4,096 bytes (<= 16,384 min ES 3.0 UBO size)

    /** Shader programs that provide an ES 3.0 `InstanceUniforms` hardware-instanced vertex variant. */
    val INSTANCED_PROGRAM_IDS: List<GlesShaderProgramId> =
        listOf(
            GlesShaderProgramId.PRIM_LIT,
            GlesShaderProgramId.PRIM_UNLIT,
            GlesShaderProgramId.SHADOW_DEPTH,
            GlesShaderProgramId.SHADOW_DEPTH_MASKED,
        )

    fun supportsInstancing(id: GlesShaderProgramId): Boolean = when (id) {
        GlesShaderProgramId.PRIM_LIT,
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

    private fun indentBlock(
        block: String,
        indent: String,
    ): String = block.trimIndent().prependIndent(indent).trimStart()

    private fun frameUniformsBlock(indent: String): String = indentBlock(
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
            #define uAmbientColor uAmbientColorPad.xyz
            """,
        indent,
    )

    private fun instanceUniformsBlock(indent: String): String = indentBlock(
        """
            layout(std140) uniform InstanceUniforms {
                highp mat4 uInstanceModels[$MAX_INSTANCES_PER_BATCH];
            };
            """,
        indent,
    )

    private fun uvTransformSnippet(indent: String): String = indentBlock(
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

    private fun transformNormalSnippet(indent: String): String = indentBlock(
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

    private fun skinningSnippet(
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

    private fun sampleShadowPcfSnippet(indent: String): String = indentBlock(
        """
            float sampleShadowPcf(highp vec3 worldPos, float ndl) {
                if (uShadowParams.x < 0.5) return 1.0;
                highp vec4 lightClip = uLightViewProj * vec4(worldPos, 1.0);
                highp vec3 proj = (lightClip.xyz / max(lightClip.w, 1e-5)) * 0.5 + 0.5;
                if (proj.x < 0.0 || proj.x > 1.0 || proj.y < 0.0 || proj.y > 1.0 || proj.z < 0.0 || proj.z > 1.0) {
                    return 1.0;
                }
                highp float bias = max(uShadowParams.z * (1.0 - ndl), uShadowParams.z * 0.35);
                highp float t = uShadowParams.y;
                float lit = 0.0;
                lit += (proj.z - bias <= texture(uShadowMap, proj.xy + vec2(-0.5 * t, -0.5 * t)).r) ? 1.0 : 0.0;
                lit += (proj.z - bias <= texture(uShadowMap, proj.xy + vec2( 0.5 * t, -0.5 * t)).r) ? 1.0 : 0.0;
                lit += (proj.z - bias <= texture(uShadowMap, proj.xy + vec2(-0.5 * t,  0.5 * t)).r) ? 1.0 : 0.0;
                lit += (proj.z - bias <= texture(uShadowMap, proj.xy + vec2( 0.5 * t,  0.5 * t)).r) ? 1.0 : 0.0;
                float edge = max(abs(proj.x - 0.5), abs(proj.y - 0.5)) * 2.0;
                float fade = 1.0 - smoothstep(0.85, 1.0, edge);
                return mix(1.0, lit * 0.25, uShadowParams.w * fade);
            }
            """,
        indent,
    )

    private fun pointLightAttenuationSnippet(indent: String): String = indentBlock(
        """
            float evalPointLightAttenuation(float distN, float falloff) {
                float safeFalloff = max(falloff, 0.0);
                float atten = 1.0 - clamp((distN + safeFalloff) / (1.0 + safeFalloff), 0.0, 1.0);
                return atten * atten * 2.0;
            }
            """,
        indent,
    )

    private fun blinnPhongPointLightsSnippet(
        highpQualifier: String,
        maxLights: Int,
        indent: String,
    ): String = indentBlock(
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

    private fun applyWaterFogSnippet(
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

    private fun litFogAndToneMapTailSnippet(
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
            if (vWorldPos.z <= uWaterHeight) {
                outCol = applyWaterFog(lit, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
            } else if (uCameraPos.z > uWaterHeight) {
                float heightAtten = exp(-max(vWorldPos.z - uCameraPos.z, 0.0) * max(uFogHeightFalloff, 0.0));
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
        GlesShaderProgramId.SKY -> skyShader(useEs3)
        GlesShaderProgramId.TERRAIN -> terrainShader(useEs3)
        GlesShaderProgramId.PRIM_LIT -> primLitShader(useEs3, profile)
        GlesShaderProgramId.PRIM_UNLIT -> primUnlitShader(useEs3, profile)
        GlesShaderProgramId.RIGGED_MESH -> riggedMeshShader(useEs3, profile)
        GlesShaderProgramId.WATER -> waterShader(useEs3)
        GlesShaderProgramId.PARTICLE -> particleShader(useEs3, profile)
        GlesShaderProgramId.HUD -> hudShader(useEs3)
        GlesShaderProgramId.GOD_RAYS -> godRaysShader(useEs3)
        GlesShaderProgramId.POST_BLOOM -> buildGlesPostBloomShader(useEs3)
        GlesShaderProgramId.SHADOW_DEPTH -> shadowDepthShader(useEs3)
        GlesShaderProgramId.SHADOW_RIGGED -> shadowRiggedShader(useEs3)
        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> shadowDepthMaskedShader(useEs3)
        GlesShaderProgramId.SHADOW_RIGGED_MASKED -> shadowRiggedMaskedShader(useEs3)
        GlesShaderProgramId.WEATHER_PRECIP -> weatherPrecipShader(useEs3)
        GlesShaderProgramId.AVATAR_SILHOUETTE -> avatarSilhouetteShader(useEs3)
    }

    /**
     * Returns the OpenGL ES 3.0 (`#version 300 es`) hardware-instanced shader pair for [id] using
     * `InstanceUniforms.uInstanceModels[gl_InstanceID]`, or `null` for programs that do not
     * support static instancing.
     */
    fun instancedShaderPair(
        id: GlesShaderProgramId,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair? = when (id) {
        GlesShaderProgramId.PRIM_LIT -> primLitInstancedShader(profile)
        GlesShaderProgramId.PRIM_UNLIT -> primUnlitInstancedShader(profile)
        GlesShaderProgramId.SHADOW_DEPTH -> shadowDepthInstancedShader()
        GlesShaderProgramId.SHADOW_DEPTH_MASKED -> shadowDepthMaskedInstancedShader()
        else -> null
    }

    fun requiredAttributes(id: GlesShaderProgramId): List<String> = when (id) {
        GlesShaderProgramId.SKY -> {
            listOf("aPosition")
        }

        GlesShaderProgramId.TERRAIN -> {
            listOf("aPosition", "aNormal", "aUv")
        }

        GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.PRIM_UNLIT, GlesShaderProgramId.HUD -> {
            listOf("aPosition", "aNormal", "aUv")
        }

        GlesShaderProgramId.RIGGED_MESH,
        GlesShaderProgramId.AVATAR_SILHOUETTE,
        -> {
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

    private fun skyShader(isEs3: Boolean): GlesShaderPair {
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

    private fun evalPbrLightF0Snippet(indent: String): String = indentBlock(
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

    private fun terrainShader(isEs3: Boolean): GlesShaderPair {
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
            uniform highp mat4 uLightViewProj;
            uniform highp sampler2D uShadowMap;
            uniform highp vec4 uShadowParams;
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
                    vec3 cXY = textureGrad(
                        uDetailArray,
                        vec3(khrUv(uvXY, xform, offset), layer),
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
                    vec3 cXY = textureGrad(
                        uDetailArray,
                        vec3(khrUv(uvXY, xform, offset), layer),
                        khrGrad(ddxXY, xform),
                        khrGrad(ddyXY, xform)
                    ).rgb;
                    if (useDetail > 1.5) {
                        cXY = srgbToLinear(cXY);
                    }
                    accum += cXY * triW.z;
                }
                if (triW.y > 0.0) {
                    vec3 cXZ = textureGrad(
                        uDetailArray,
                        vec3(khrUv(uvXZ, xform, offset), layer),
                        khrGrad(ddxXZ, xform),
                        khrGrad(ddyXZ, xform)
                    ).rgb;
                    if (useDetail > 1.5) {
                        cXZ = srgbToLinear(cXZ);
                    }
                    accum += cXZ * triW.y;
                }
                if (triW.x > 0.0) {
                    vec3 cYZ = textureGrad(
                        uDetailArray,
                        vec3(khrUv(uvYZ, xform, offset), layer),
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
                    vec3 eXY = textureGrad(
                        uEmissiveArray,
                        vec3(khrUv(uvXY, xform, offset), layer),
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
                    vec3 eXY = textureGrad(
                        uEmissiveArray,
                        vec3(khrUv(uvXY, xform, offset), layer),
                        khrGrad(ddxXY, xform),
                        khrGrad(ddyXY, xform)
                    ).rgb;
                    if (useEmissive > 1.5) {
                        eXY = srgbToLinear(eXY);
                    }
                    accum += eXY * triW.z;
                }
                if (triW.y > 0.0) {
                    vec3 eXZ = textureGrad(
                        uEmissiveArray,
                        vec3(khrUv(uvXZ, xform, offset), layer),
                        khrGrad(ddxXZ, xform),
                        khrGrad(ddyXZ, xform)
                    ).rgb;
                    if (useEmissive > 1.5) {
                        eXZ = srgbToLinear(eXZ);
                    }
                    accum += eXZ * triW.y;
                }
                if (triW.x > 0.0) {
                    vec3 eYZ = textureGrad(
                        uEmissiveArray,
                        vec3(khrUv(uvYZ, xform, offset), layer),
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
                vec3 n = textureGrad(uNormalArray, vec3(nuv, layer), nddx, nddy).rgb * 2.0 - 1.0;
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
                    vec4 mr = textureGrad(uMrArray, vec3(mruv, layer), mrddx, mrddy);
                    roughness = mr.g * roughFactor;
                    metallic = mr.b * metalFactor;
                    packedOcc = mr.r;
                }
                float ao = 1.0;
                if (useOcc > 1.5) {
                    vec2 occuv = khrUv(uv, occXform, occOffset);
                    vec2 occddx = khrGrad(ddx, occXform);
                    vec2 occddy = khrGrad(ddy, occXform);
                    float occ = textureGrad(uMrArray, vec3(occuv, layer), occddx, occddy).a;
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
                    if (triW.x <= triW.y && triW.x <= triW.z) { triW.x = 0.0; } else if (triW.y <= triW.z) { triW.y = 0.0; } else { triW.z = 0.0; }
                    triW *= step(vec3(triWeightEps), triW);
                    float prunedTriWSum = triW.x + triW.y + triW.z;
                    triW = prunedTriWSum > 1e-5 ? (triW / prunedTriWSum) : vec3(0.0, 0.0, 1.0);
                    if (triW.x <= 0.0 && triW.y <= 0.0) useTriplanar = false;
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
                float shadow = sampleShadowPcf(vWorldPos, ndl);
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
                if (vWorldPos.z <= uWaterHeight) {
                    finalCol = applyWaterFog(lit, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                } else if (uCameraPos.z > uWaterHeight) {
                    ${d.highp} vec3 toFrag = vWorldPos - uCameraPos;
                    ${d.highp} float dist = length(toFrag);
                    vec3 viewRay = toFrag / max(dist, 0.001);
                    float heightAtten = exp(-max(vWorldPos.z - uCameraPos.z, 0.0) * max(uFogHeightFalloff, 0.0));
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
                if (vWorldPos.z <= uWaterHeight) {
                    finalCol = applyWaterFog(lit, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                } else if (uCameraPos.z > uWaterHeight) {
                    ${d.highp} vec3 toFrag = vWorldPos - uCameraPos;
                    ${d.highp} float dist = length(toFrag);
                    vec3 viewRay = toFrag / max(dist, 0.001);
                    float heightAtten = exp(-max(vWorldPos.z - uCameraPos.z, 0.0) * max(uFogHeightFalloff, 0.0));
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

    private fun primLitShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val viewProjDecl = if (isEs3) frameUniformsBlock("                ") else "uniform mat4 uViewProj;"
        val rawUvDecl = if (isEs3) "\n                ${d.vOut} vec2 vRawUv;" else ""
        val rawUvAssign = if (isEs3) "\n                    vRawUv = aUv;" else ""
        return GlesShaderPair(
            glslVersionLabel = d.label,
            vertexSource =
            """
                ${d.header}
                precision highp float;
                ${d.attr} vec3 aPosition;
                ${d.attr} vec3 aNormal;
                ${d.attr} vec2 aUv;
                $viewProjDecl
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;$rawUvDecl
                ${transformNormalSnippet("                ")}
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(uModel, aNormal);
                    ${uvTransformSnippet("                    ")}$rawUvAssign
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = isEs3, profile = profile),
        )
    }

    private fun primLitInstancedShader(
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
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;
                ${d.vOut} vec2 vRawUv;
                ${transformNormalSnippet("                ")}
                void main() {
                    highp mat4 model = uInstanceModels[gl_InstanceID];
                    vec4 wp = model * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(model, aNormal);
                    ${uvTransformSnippet("                    ")}
                    vRawUv = aUv;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = true, profile = profile),
        )
    }

    private fun primUnlitInstancedShader(
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3 = true, profile = profile)
        val base = primUnlitShader(isEs3 = true, profile = profile)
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
                void main() {
                    highp mat4 model = uInstanceModels[gl_InstanceID];
                    vec4 wp = model * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    ${uvTransformSnippet("                    ")}
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = base.fragmentSource,
        )
    }

    private fun primUnlitShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
    ): GlesShaderPair {
        val d = GlslDialect(isEs3, profile)
        val emitFragMaterial = isEs3 && profile == GlesShaderProfile.STANDARD
        val vsViewProjDecl = if (isEs3) frameUniformsBlock("                ") else "uniform mat4 uViewProj;"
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
                        vec3 baseLin = srgbToLinear(tex.rgb) * srgbToLinear(uColor.rgb);
                        col = baseLin * (1.0 + uGlow * (0.65 + uBloomStrength * 0.55));
                    } else {
                        vec3 baseLin = tex.rgb * srgbToLinear(uColor.rgb);
                        col = baseLin * (1.0 + uGlow * (0.65 + uBloomStrength * 0.55));
                    }
                    if (vWorldPos.z <= uWaterHeight) {
                        col = applyWaterFog(col, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                    } else if (uCameraPos.z > uWaterHeight) {
                        ${d.highp} float dist = length(vWorldPos - uCameraPos);
                        float heightAtten = exp(-max(vWorldPos.z - uCameraPos.z, 0.0) * max(uFogHeightFalloff, 0.0));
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
                    if (vWorldPos.z <= uWaterHeight) {
                        col = applyWaterFog(col, vWorldPos, uCameraPos, uWaterHeight, uWaterFogColor, uWaterFogDensity, uWaterFogKS);
                    } else if (uCameraPos.z > uWaterHeight) {
                        ${d.highp} float dist = length(vWorldPos - uCameraPos);
                        float heightAtten = exp(-max(vWorldPos.z - uCameraPos.z, 0.0) * max(uFogHeightFalloff, 0.0));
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
            fragmentSource =
            """
                ${d.header}
                ${d.fragPrecisionPreamble("                ")}
                ${d.vIn} ${d.highp} vec3 vWorldPos;
                ${d.vIn} vec2 vUv;
                $fsFrameDecls
                uniform sampler2D uTex;
                uniform float uTexFlipY;
                ${if (isEs3) "uniform vec2 uColorTexLinear;" else ""}
                uniform vec4 uColor;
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
                    vec4 base = tex * uColor;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    $unlitColorBody
                }
            """.trimIndent(),
        )
    }

    private fun riggedMeshShader(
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
                $viewProjAndBoneDecls
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                ${d.vOut} vec3 vWorldPos;
                ${d.vOut} vec3 vNormal;
                ${d.vOut} vec2 vUv;$rawUvDecl
                ${transformNormalSnippet("                ")}
                void main() {
                    ${skinningSnippet(maxBones, "                    ")}
                    vec3 skinnedNrm = transformNormal(skinMat, aNormal);
                    vec4 wp = uModel * vec4(skinnedPos, 1.0);
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(uModel, skinnedNrm);
                    ${uvTransformSnippet("                    ")}$rawUvAssign
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = isEs3, profile = profile),
        )
    }

    private fun avatarSilhouetteShader(isEs3: Boolean): GlesShaderPair {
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

    private fun waterShader(isEs3: Boolean): GlesShaderPair {
        val d = GlslDialect(isEs3)
        val proceduralWaves =
            if (isEs3) {
                indentBlock(
                    """
                    float wx = sin(p.x * 5.2 + uTime * 1.4) * 0.055 + cos(p.y * 4.1 - uTime * 1.1) * 0.045;
                    float wy = cos(p.y * 5.7 + uTime * 1.2) * 0.055 + sin(p.x * 3.7 + uTime * 0.9) * 0.045;
                    n = normalize(vec3(wx, wy, 1.0));
                    """,
                    "                        ",
                )
            } else {
                indentBlock(
                    """
                    float wx = sin(p.x * 5.2 + uTime * 1.4) * 0.055;
                    float wy = cos(p.y * 5.7 + uTime * 1.2) * 0.055;
                    n = normalize(vec3(wx, wy, 1.0));
                    """,
                    "                        ",
                )
            }
        val specExpr =
            if (isEs3) {
                "float spec = pow(max(dot(n, halfVec), 0.0), 96.0) * 0.95;"
            } else {
                "float spec = pow(max(dot(n, halfVec), 0.0), 64.0) * 0.85;"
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
                    uniform highp mat4 uLightViewProj;
                    uniform highp sampler2D uShadowMap;
                    uniform highp vec4 uShadowParams;
                    """,
                    "                ",
                )
            } else {
                ""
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
                    vec3 reflDir = reflect(-viewDir, n);
                    float skyElev = clamp(reflDir.z, 0.0, 1.0);
                    float sunShadow = sampleShadowPcf(vWorldPos, max(lDir.z, 0.0));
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
                                vec2 reflUv = clamp(planarBaseUv + (mat3(uViewMatrix) * vec3(n.xy, 0.0)).xy * 0.038, vec2(0.002), vec2(0.998));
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
                                float foamTime = uTime * 0.5;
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
                        float caustic = pow(clamp((1.0 - abs(n.z)) * 4.0, 0.0, 1.0), 2.0);
                        refracted *= 1.0 + uWaterPassFlags.w * 0.1 * caustic;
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
                    vec3 reflDir = reflect(-viewDir, n);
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
                        ${d.highp} vec2 p = vWorldPos.xy * 0.085;
                        ${d.highp} vec2 uv1 = p + uWaveDirs.xy * (uTime * 0.08);
                        ${d.highp} vec2 uv2 = p * 1.45 + uWaveDirs.zw * (uTime * 0.06);
                        vec3 n;
                        if (uUseNormalMap > 0.5) {
                            ${d.highp} vec2 nuv1 = vec2(uv1.x, mix(uv1.y, 1.0 - uv1.y, uNormalMapFlipY));
                            ${d.highp} vec2 nuv2 = vec2(uv2.x, mix(uv2.y, 1.0 - uv2.y, uNormalMapFlipY));
                            vec3 n1 = ${d.texFn}(uNormalMap, nuv1).xyz * 2.0 - 1.0;
                            vec3 n2 = ${d.texFn}(uNormalMap, nuv2).xyz * 2.0 - 1.0;
                            n = normalize(vec3((n1.xy + n2.xy) * 0.35, 1.0));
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

    private fun particleShader(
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

    private fun hudShader(isEs3: Boolean): GlesShaderPair {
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

    private fun shadowDepthShader(isEs3: Boolean): GlesShaderPair {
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

    private fun shadowDepthInstancedShader(): GlesShaderPair {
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

    private fun shadowRiggedShader(isEs3: Boolean): GlesShaderPair {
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

    private fun shadowDepthMaskedShader(isEs3: Boolean): GlesShaderPair {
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

    private fun shadowDepthMaskedInstancedShader(): GlesShaderPair {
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

    private fun shadowRiggedMaskedShader(isEs3: Boolean): GlesShaderPair {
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

    private fun godRaysShader(isEs3: Boolean): GlesShaderPair {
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

    private fun weatherPrecipShader(isEs3: Boolean): GlesShaderPair {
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

    private fun litFragmentShader(
        isEs3: Boolean,
        profile: GlesShaderProfile = GlesShaderProfile.STANDARD,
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
                uniform ${d.highp} vec3 uCameraPos;
                uniform sampler2D uTex;
                uniform float uTexFlipY;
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
                void main() {
                    vec2 sampleUv = vec2(vUv.x, mix(vUv.y, 1.0 - vUv.y, uTexFlipY));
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
                "\n                    outRoughness = roughness;\n                    outMetallic = metallic;"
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
                                albedoLin,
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
        val probeMirrorAndLayeredEnvBlock =
            if (constrained) {
                "vec3 envCombined = envDiff + envSpec;"
            } else {
                indentBlock(
                    """
                    ${GlesSkyIblShaderSnippets.localProbeBoxProjectionSnippet("                    ")}
                    ${GlesSkyIblShaderSnippets.planarMirrorCompositeSnippet("                    ")}
                    vec3 envCombined = envDiff + envSpec;
                    if (sheenMax > 0.001) {
                        float sheenEnvE = sheenDirectionalAlbedo(ndv, sheenRoughness);
                        float sheenEnvScale = clamp(1.0 - sheenMax * sheenEnvE, 0.0, 1.0);
                        vec3 sheenIrr = (uIblParams.x > 0.5)
                            ? (textureLod(uIblEnvMap, reflDir, mix(0.5, 1.0, sheenRoughness) * uIblMaxMip).rgb * iblScale * ao)
                            : ambEnv;
                        envCombined = envCombined * sheenEnvScale + sheenColor * sheenEnvE * sheenIrr;
                    }
                    if (clearcoat > 0.001) {
                        float ccNdv = max(dot(geomN, viewDir), 0.0);
                        float ccFenv = (0.04 + 0.96 * pow(1.0 - ccNdv, 5.0)) * clearcoat;
                        vec3 ccReflDir = reflect(-viewDir, geomN);
                        vec2 ccBrdf = texture(uBrdfLut, vec2(clamp(ccNdv, 0.0, 1.0), clearcoatRoughness)).rg;
                        vec3 ccPrefiltered = textureLod(uIblEnvMap, ccReflDir, clearcoatRoughness * uIblMaxMip).rgb;
                        vec3 ccEnvSpec = (uIblParams.x > 0.5)
                            ? (ccPrefiltered * (0.04 * ccBrdf.x + ccBrdf.y) * clearcoat * iblScale * ao)
                            : vec3(0.0);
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
                vec3 backlitTerm = sssColor * ((backScatter + rimScatter) * thickness * 0.65);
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
                    if (uSubsurfaceParams.x > 0.001) {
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
                            if (uSubsurfaceParams.x > 0.001) {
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
                        );
                    }
                    """.trimIndent().prependIndent("                    ")
            }
        val fragMaterialWrite =
            if (constrained) {
                ""
            } else {
                "\n                fragMaterial = vec2(outRoughness, outMetallic);"
            }
        return """
            ${d.header}
            ${d.fragPrecisionPreamble("            ")}
            precision mediump samplerCube;
            ${d.vIn} ${d.highp} vec3 vWorldPos;
            ${d.vIn} vec3 vNormal;
            ${d.vIn} vec2 vUv;
            ${d.vIn} vec2 vRawUv;
            ${frameUniformsBlock("            ")}
            uniform sampler2D uTex;
            uniform float uTexFlipY;
            uniform vec2 uColorTexLinear;
            uniform sampler2D uNormalMap;
            uniform sampler2D uMetallicRoughnessMap;
            uniform sampler2D uEmissiveMap;
            uniform sampler2D uOcclusionMap;
            uniform sampler2D uSpecularMap;
            uniform highp sampler2D uShadowMap;
            uniform highp mat4 uLightViewProj;
            uniform highp vec4 uShadowParams;
            uniform vec4 uColor;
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
            uniform vec4 uGltfSpecular;$clearcoatSheenUniformDecls$subsurfaceUniformDecls
            uniform vec3 uEmissiveFactor;
            uniform float uEmissiveMask;
            uniform float uLegacyNormalUv;
            uniform float uLegacySpecularMode;
            uniform vec3 uSpecColor;
            uniform float uSpecExp;
            uniform float uEnvIntensity;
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

            mat3 cotangentFrame(vec3 N, highp vec3 p, highp vec2 uv) {
                highp vec3 dp1 = dFdx(p);
                highp vec3 dp2 = dFdy(p);
                highp vec2 duv1 = dFdx(uv);
                highp vec2 duv2 = dFdy(uv);
                highp vec3 dp2perp = cross(dp2, N);
                highp vec3 dp1perp = cross(N, dp1);
                highp vec3 T = dp2perp * duv1.x + dp1perp * duv2.x;
                highp vec3 B = dp2perp * duv1.y + dp1perp * duv2.y;
                highp float invmax = inversesqrt(max(dot(T, T), dot(B, B)) + 1e-8);
                return mat3(T * invmax, B * invmax, N);
            }

            ${sampleShadowPcfSnippet("            ")}

            ${evalPbrLightF0Snippet("            ")}

            ${pointLightAttenuationSnippet("            ")}

            ${GlesSkyIblShaderSnippets.evalShIrradianceSnippet("            ")}

            vec3 evalPbrLight(vec3 N, vec3 V, vec3 L, vec3 radiance, vec3 albedo, float metallic, float roughness) {
                return evalPbrLightF0(N, V, L, radiance, albedo, metallic, roughness, mix(vec3(0.04), albedo, metallic));
            }$clearcoatSheenHelpers$subsurfaceHelpers

            ${spotProjectorCommonHelpersSnippet("            ")}

            ${spotProjectorDiffuseHelperSnippet("            ")}

            ${spotProjectorPbrHelperSnippet("            ", includeClearcoatSheen = !constrained)}

            void main() {
                vec2 baseUv = (uPbrParams.z > 0.5) ? khrUv(vUv, uKhrBaseXform, uKhrBaseRot) : vUv;
                vec2 baseSampleUv = vec2(baseUv.x, mix(baseUv.y, 1.0 - baseUv.y, uTexFlipY));
                vec4 tex = ${d.texFn}(uTex, baseSampleUv);
                vec4 base = tex * uColor;
                vec3 geomN = normalize(vNormal);
                if (!gl_FrontFacing) geomN = -geomN;
                vec3 n = geomN;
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
                    mat3 tbn = cotangentFrame(geomN, vWorldPos, normUv);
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
                float shadow = sampleShadowPcf(vWorldPos, ndl);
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
                    vec3 albedoLin = texLin * uColor.rgb;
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
                        float gloss = clamp(uSpecExp * normalAlpha * specPeak, 0.0, 1.0);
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
                    }
                    vec3 sunRadiance = uLightColor * (2.2 * shadow);
                    vec3 direct = evalPbrLightF0(n, viewDir, lDir, sunRadiance, albedoLin, metallic, roughness, F0);$sunClearcoatSheenBlock$pbrSunSubsurfaceBlock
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
                        albedoLin,
                        metallic,
                        roughness,
                        F0,
                        ao$spotProjectorExtraArgs
                    );
                    vec3 ambEnv = uAmbientColor * mix(0.68, 1.18, hemi) * ao;
                    float ndv = max(dot(n, viewDir), 0.0);
                    vec3 Fenv = F0 + (max(vec3(1.0 - roughness), F0) - F0) * pow(1.0 - ndv, 5.0);
                    ${GlesSkyIblShaderSnippets.iblEnvDiffuseSpecSnippet("                    ")}
                    $probeMirrorAndLayeredEnvBlock
                    vec3 pbrLin = envCombined + direct;
                    lit = mix(pbrLin, albedoLin, clamp(uFullbright, 0.0, 1.0)) + emissive + albedoLin * (uGlow * (0.85 + uBloomStrength * 0.55));
                } else {
                    gFogInscatterAlpha = 1.0;
                    if (uColorTexLinear.x > 0.5) {
                        base.rgb = srgbToLinear(tex.rgb) * srgbToLinear(uColor.rgb);
                    } else {
                        base.rgb = tex.rgb * srgbToLinear(uColor.rgb);
                    }
                    if (uEmissiveMask > 0.5) {
                        emissive += base.rgb * tex.a;
                    }
                    ${GlesSkyIblShaderSnippets.iblDiffuseAmbientSnippet("                    ")}
                    vec3 accum = legacyAmb + uLightColor * (ndl * shadow);
                    ${blinnPhongPointLightsSnippet(d.highp, maxEs3PointLights, "                    ")}
                    vec3 shaded = base.rgb * accum + evalSpotProjectorsDiffuse(vWorldPos, n, base.rgb);$nonPbrSunSubsurfaceBlock$legacyMirrorBlock
                    lit = mix(shaded, base.rgb, clamp(uFullbright, 0.0, 1.0)) + emissive + base.rgb * (uGlow * (0.85 + uBloomStrength * 0.55));
                }
                ${litFogAndToneMapTailSnippet(d.highp, d.outAssign, "                ", linearSpace = true)}$fragMaterialWrite
            }
        """.trimIndent()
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
    var uSubsurfaceParamsLoc: Int = -1
        private set
    var uSubsurfaceColorLoc: Int = -1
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
        uSubsurfaceParamsLoc = uniformLookup("uSubsurfaceParams")
        uSubsurfaceColorLoc = uniformLookup("uSubsurfaceColor")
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

        aPositionLoc = attribLookup("aPosition")
        aNormalLoc = attribLookup("aNormal")
        aUvLoc = attribLookup("aUv")
        aJointsLoc = attribLookup("aJoints")
        aWeightsLoc = attribLookup("aWeights")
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
        uSubsurfaceParamsLoc = -1
        uSubsurfaceColorLoc = -1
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
        aPositionLoc = -1
        aNormalLoc = -1
        aUvLoc = -1
        aJointsLoc = -1
        aWeightsLoc = -1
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
