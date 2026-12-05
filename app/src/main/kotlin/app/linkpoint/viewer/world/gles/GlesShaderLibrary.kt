package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.os.SystemClock
import app.linkpoint.core.diagnostics.MaterialCompileRecord

/** Identifier for each shader program in Linkpoint's Lumiya-inspired OpenGL ES pipeline. */
enum class GlesShaderProgramId(val programName: String) {
    SKY("gles_sky"),
    TERRAIN("gles_terrain"),
    PRIM_LIT("gles_prim_lit"),
    PRIM_UNLIT("gles_prim_unlit"),
    RIGGED_MESH("gles_rigged_mesh"),
    WATER("gles_water"),
    PARTICLE("gles_particle"),
    HUD("gles_hud"),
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
    const val MAX_POINT_LIGHTS: Int = 8
    const val MAX_GPU_BONES_ES3: Int = 64
    const val MAX_GPU_BONES_ES2: Int = 24
    private val normalTransform = """
        vec3 transformNormal(mat4 transform, vec3 normal) {
            vec3 x = transform[0].xyz;
            vec3 y = transform[1].xyz;
            vec3 z = transform[2].xyz;
            float determinantSign = sign(dot(x, cross(y, z)));
            return normalize(determinantSign * (cross(y, z) * normal.x + cross(z, x) * normal.y + cross(x, y) * normal.z));
        }
    """.trimIndent()

    fun shaderPair(id: GlesShaderProgramId, useEs3: Boolean): GlesShaderPair =
        if (useEs3) es3Source(id) else es2Source(id)

    fun requiredUniforms(id: GlesShaderProgramId): List<String> = when (id) {
        GlesShaderProgramId.SKY -> listOf("uViewProj", "uHorizonColor", "uZenithColor", "uSunDir", "uSunColor", "uMoonDir", "uCloudTint", "uStarIntensity", "uTime")
        GlesShaderProgramId.TERRAIN -> listOf("uViewProj", "uComposition", "uDetail0", "uDetail1", "uDetail2", "uDetail3", "uDetailUse", "uTileScale", "uLightDir", "uLightColor", "uAmbientColor", "uFogColor", "uFogDensity", "uWaterHeight", "uCameraPos")
        GlesShaderProgramId.PRIM_LIT -> listOf("uViewProj", "uModel", "uTex", "uColor", "uUvTransform", "uUvRot", "uAlphaCutoff", "uGlow", "uLightDir", "uLightColor", "uAmbientColor", "uLightCount", "uFogColor", "uFogDensity", "uWaterHeight", "uCameraPos")
        GlesShaderProgramId.PRIM_UNLIT -> listOf("uViewProj", "uModel", "uTex", "uColor", "uUvTransform", "uUvRot", "uAlphaCutoff", "uGlow", "uFogColor", "uFogDensity", "uWaterHeight", "uCameraPos")
        GlesShaderProgramId.RIGGED_MESH -> listOf("uViewProj", "uModel", "uBones", "uTex", "uColor", "uUvTransform", "uUvRot", "uAlphaCutoff", "uGlow", "uLightDir", "uLightColor", "uAmbientColor", "uLightCount", "uFogColor", "uFogDensity", "uWaterHeight", "uCameraPos")
        GlesShaderProgramId.WATER -> listOf("uViewProj", "uModel", "uNormalMap", "uUseNormalMap", "uTime", "uCameraPos", "uWaterHeight", "uFogColor", "uFogDensity", "uSkyColor", "uLightDir", "uLightColor", "uFresnelParams", "uWaveDirs")
        GlesShaderProgramId.PARTICLE -> listOf("uViewProj", "uTex")
        GlesShaderProgramId.HUD -> listOf("uOrthoProj", "uModel", "uTex", "uColor", "uUvTransform", "uUvRot", "uAlphaCutoff")
    }

    fun requiredAttributes(id: GlesShaderProgramId): List<String> = when (id) {
        GlesShaderProgramId.SKY -> listOf("aPosition")
        GlesShaderProgramId.TERRAIN -> listOf("aPosition", "aNormal", "aUv")
        GlesShaderProgramId.PRIM_LIT, GlesShaderProgramId.PRIM_UNLIT, GlesShaderProgramId.HUD ->
            listOf("aPosition", "aNormal", "aUv")
        GlesShaderProgramId.RIGGED_MESH ->
            listOf("aPosition", "aNormal", "aUv", "aJoints", "aWeights")
        GlesShaderProgramId.WATER -> listOf("aPosition", "aUv")
        GlesShaderProgramId.PARTICLE -> listOf("aPosition", "aColor", "aUv")
    }

    private fun es3Source(id: GlesShaderProgramId): GlesShaderPair = when (id) {
        GlesShaderProgramId.SKY -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                uniform mat4 uViewProj;
                out vec3 vDir;
                void main() {
                    vDir = normalize(aPosition);
                    vec4 clip = uViewProj * vec4(aPosition, 1.0);
                    gl_Position = clip.xyww;
                }
            """.trimIndent(),
            fragmentSource = """
                #version 300 es
                precision mediump float;
                in vec3 vDir;
                uniform vec3 uHorizonColor;
                uniform vec3 uZenithColor;
                uniform vec3 uSunDir;
                uniform vec3 uSunColor;
                uniform vec3 uMoonDir;
                uniform vec4 uCloudTint;
                uniform float uStarIntensity;
                uniform float uTime;
                out vec4 fragColor;

                float hash21(vec2 p) {
                    p = fract(p * vec2(123.34, 456.21));
                    p += dot(p, p + 45.32);
                    return fract(p.x * p.y);
                }

                void main() {
                    vec3 d = normalize(vDir);
                    float elev = clamp(d.z, 0.0, 1.0);
                    vec3 col = mix(uHorizonColor, uZenithColor, pow(elev, 0.55));
                    float sunDot = max(dot(d, normalize(uSunDir)), 0.0);
                    float sunDisc = smoothstep(0.9982, 0.9994, sunDot);
                    float sunHalo = pow(sunDot, 28.0) * 0.45;
                    col += uSunColor * (sunDisc * 1.4 + sunHalo);

                    float moonDot = max(dot(d, normalize(uMoonDir)), 0.0);
                    float moonDisc = smoothstep(0.9986, 0.9996, moonDot);
                    col += vec3(0.75, 0.82, 0.95) * (moonDisc * 0.85 + pow(moonDot, 48.0) * 0.15);

                    if (elev > 0.04 && uCloudTint.a > 0.01) {
                        vec2 cuv = d.xy / (elev + 0.25) * 1.8 + vec2(uTime * 0.008, uTime * 0.004);
                        float c1 = sin(cuv.x * 2.1 + sin(cuv.y * 1.7)) * 0.5 + 0.5;
                        float c2 = cos(cuv.y * 3.3 - sin(cuv.x * 2.5)) * 0.5 + 0.5;
                        float cloud = smoothstep(0.42, 0.85, c1 * 0.6 + c2 * 0.4) * smoothstep(0.04, 0.28, elev);
                        col = mix(col, uCloudTint.rgb, cloud * uCloudTint.a * 0.65);
                    }
                    if (elev > 0.06 && uStarIntensity > 0.01) {
                        vec2 grid = floor(d.xy / (elev + 0.35) * 140.0);
                        float h = hash21(grid);
                        if (h > 0.994) {
                            float twinkle = 0.65 + 0.35 * sin(uTime * 2.5 + h * 100.0);
                            col += vec3(0.9, 0.94, 1.0) * uStarIntensity * twinkle * smoothstep(0.06, 0.35, elev);
                        }
                    }
                    fragColor = vec4(col, 1.0);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.TERRAIN -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec3 aNormal;
                in vec2 aUv;
                uniform mat4 uViewProj;
                out vec3 vWorldPos;
                out vec3 vNormal;
                out vec2 vUv;
                void main() {
                    vWorldPos = aPosition;
                    vNormal = normalize(aNormal);
                    vUv = aUv;
                    gl_Position = uViewProj * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource = """
                #version 300 es
                precision mediump float;
                in vec3 vWorldPos;
                in vec3 vNormal;
                in vec2 vUv;
                uniform sampler2D uComposition;
                uniform sampler2D uDetail0;
                uniform sampler2D uDetail1;
                uniform sampler2D uDetail2;
                uniform sampler2D uDetail3;
                uniform vec4 uDetailUse;
                uniform vec3 uFallback0;
                uniform vec3 uFallback1;
                uniform vec3 uFallback2;
                uniform vec3 uFallback3;
                uniform float uTileScale;
                uniform vec3 uLightDir;
                uniform vec3 uLightColor;
                uniform vec3 uAmbientColor;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform float uWaterHeight;
                uniform vec3 uCameraPos;
                out vec4 fragColor;

                void main() {
                    float comp = texture(uComposition, vUv).r * 3.0;
                    vec2 tuv = vUv * uTileScale;
                    vec3 d0 = mix(uFallback0, texture(uDetail0, tuv).rgb, uDetailUse.x);
                    vec3 d1 = mix(uFallback1, texture(uDetail1, tuv).rgb, uDetailUse.y);
                    vec3 d2 = mix(uFallback2, texture(uDetail2, tuv).rgb, uDetailUse.z);
                    vec3 d3 = mix(uFallback3, texture(uDetail3, tuv).rgb, uDetailUse.w);
                    vec3 albedo;
                    if (comp < 1.0) {
                        albedo = mix(d0, d1, clamp(comp, 0.0, 1.0));
                    } else if (comp < 2.0) {
                        albedo = mix(d1, d2, clamp(comp - 1.0, 0.0, 1.0));
                    } else {
                        albedo = mix(d2, d3, clamp(comp - 2.0, 0.0, 1.0));
                    }
                    vec3 n = normalize(vNormal);
                    float ndl = max(dot(n, normalize(uLightDir)), 0.0);
                    vec3 lit = albedo * (uAmbientColor + uLightColor * ndl);

                    float dist = length(vWorldPos - uCameraPos);
                    bool under = uCameraPos.z < uWaterHeight || vWorldPos.z < uWaterHeight;
                    float fogFactor = under
                        ? 1.0 - exp(-dist * max(uFogDensity * 0.035, 0.01))
                        : clamp((dist - 48.0) / 360.0, 0.0, 0.72);
                    vec3 finalCol = mix(lit, uFogColor, clamp(fogFactor, 0.0, 1.0));
                    fragColor = vec4(finalCol, 1.0);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.PRIM_LIT -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec3 aNormal;
                in vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                out vec3 vWorldPos;
                out vec3 vNormal;
                out vec2 vUv;
                ${normalTransform.prependIndent("                ")}
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                     vNormal = transformNormal(uModel, aNormal);
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = true),
        )

        GlesShaderProgramId.PRIM_UNLIT -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec3 aNormal;
                in vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                out vec3 vWorldPos;
                out vec2 vUv;
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = """
                #version 300 es
                precision mediump float;
                in vec3 vWorldPos;
                in vec2 vUv;
                uniform sampler2D uTex;
                uniform vec4 uColor;
                uniform float uAlphaCutoff;
                uniform float uGlow;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform float uWaterHeight;
                uniform vec3 uCameraPos;
                out vec4 fragColor;
                void main() {
                    vec4 tex = texture(uTex, vUv);
                    vec4 base = tex * uColor;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    vec3 col = base.rgb * (1.0 + uGlow * 0.65);
                    float dist = length(vWorldPos - uCameraPos);
                    bool under = uCameraPos.z < uWaterHeight || vWorldPos.z < uWaterHeight;
                    float fogFactor = under
                        ? 1.0 - exp(-dist * max(uFogDensity * 0.035, 0.01))
                        : clamp((dist - 64.0) / 420.0, 0.0, 0.55);
                    col = mix(col, uFogColor, clamp(fogFactor, 0.0, 1.0));
                    fragColor = vec4(col, base.a);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.RIGGED_MESH -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec3 aNormal;
                in vec2 aUv;
                in vec4 aJoints;
                in vec4 aWeights;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform mat4 uBones[$MAX_GPU_BONES_ES3];
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                out vec3 vWorldPos;
                out vec3 vNormal;
                out vec2 vUv;
                ${normalTransform.prependIndent("                ")}
                void main() {
                    int j0 = int(clamp(aJoints.x, 0.0, ${MAX_GPU_BONES_ES3 - 1}.0));
                    int j1 = int(clamp(aJoints.y, 0.0, ${MAX_GPU_BONES_ES3 - 1}.0));
                    int j2 = int(clamp(aJoints.z, 0.0, ${MAX_GPU_BONES_ES3 - 1}.0));
                    int j3 = int(clamp(aJoints.w, 0.0, ${MAX_GPU_BONES_ES3 - 1}.0));
                    mat4 skinMat =
                        uBones[j0] * aWeights.x +
                        uBones[j1] * aWeights.y +
                        uBones[j2] * aWeights.z +
                        uBones[j3] * aWeights.w;
                    vec4 skinnedPos = skinMat * vec4(aPosition, 1.0);
                    vec3 skinnedNrm = transformNormal(skinMat, aNormal);
                    vec4 wp = uModel * skinnedPos;
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(uModel, skinnedNrm);
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = true),
        )

        GlesShaderProgramId.WATER -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                out vec3 vWorldPos;
                out vec2 vUv;
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vUv = aUv;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = """
                #version 300 es
                precision mediump float;
                in vec3 vWorldPos;
                in vec2 vUv;
                uniform sampler2D uNormalMap;
                uniform float uUseNormalMap;
                uniform float uTime;
                uniform vec3 uCameraPos;
                uniform float uWaterHeight;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform vec3 uSkyColor;
                uniform vec3 uLightDir;
                uniform vec3 uLightColor;
                uniform vec2 uFresnelParams;
                uniform vec4 uWaveDirs;
                out vec4 fragColor;
                void main() {
                    vec2 p = vWorldPos.xy * 0.085;
                    vec2 uv1 = p + uWaveDirs.xy * (uTime * 0.08);
                    vec2 uv2 = p * 1.45 + uWaveDirs.zw * (uTime * 0.06);
                    vec3 n;
                    if (uUseNormalMap > 0.5) {
                        vec3 n1 = texture(uNormalMap, uv1).xyz * 2.0 - 1.0;
                        vec3 n2 = texture(uNormalMap, uv2).xyz * 2.0 - 1.0;
                        n = normalize(vec3((n1.xy + n2.xy) * 0.35, 1.0));
                    } else {
                        float wx = sin(p.x * 5.2 + uTime * 1.4) * 0.055 + cos(p.y * 4.1 - uTime * 1.1) * 0.045;
                        float wy = cos(p.y * 5.7 + uTime * 1.2) * 0.055 + sin(p.x * 3.7 + uTime * 0.9) * 0.045;
                        n = normalize(vec3(wx, wy, 1.0));
                    }
                    vec3 viewDir = normalize(uCameraPos - vWorldPos);
                    if (uCameraPos.z < uWaterHeight) n = -n;
                    float ndv = clamp(abs(dot(n, viewDir)), 0.0, 1.0);
                    float fresnel = clamp(uFresnelParams.y + uFresnelParams.x * pow(1.0 - ndv, 4.0), 0.08, 0.95);
                    vec3 halfVec = normalize(normalize(uLightDir) + viewDir);
                    float spec = pow(max(dot(n, halfVec), 0.0), 96.0) * 0.95;
                    vec3 waterCol = mix(uFogColor, uSkyColor, fresnel) + uLightColor * spec;
                    float dist = length(vWorldPos - uCameraPos);
                    float fog = clamp(1.0 - exp(-dist * max(uFogDensity * 0.004, 0.0015)), 0.0, 0.85);
                    waterCol = mix(waterCol, uSkyColor, fog);
                    float alpha = clamp(0.62 + fresnel * 0.34, 0.55, 0.94);
                    fragColor = vec4(waterCol, alpha);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.PARTICLE -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec4 aColor;
                in vec2 aUv;
                uniform mat4 uViewProj;
                out vec4 vColor;
                out vec2 vUv;
                void main() {
                    vColor = aColor;
                    vUv = aUv;
                    gl_Position = uViewProj * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource = """
                #version 300 es
                precision mediump float;
                in vec4 vColor;
                in vec2 vUv;
                uniform sampler2D uTex;
                out vec4 fragColor;
                void main() {
                    vec4 tex = texture(uTex, vUv);
                    vec4 outCol = tex * vColor;
                    if (outCol.a < 0.02) discard;
                    fragColor = outCol;
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.HUD -> GlesShaderPair(
            glslVersionLabel = "gles30",
            vertexSource = """
                #version 300 es
                precision highp float;
                in vec3 aPosition;
                in vec3 aNormal;
                in vec2 aUv;
                uniform mat4 uOrthoProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                out vec2 vUv;
                void main() {
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uOrthoProj * uModel * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource = """
                #version 300 es
                precision mediump float;
                in vec2 vUv;
                uniform sampler2D uTex;
                uniform vec4 uColor;
                uniform float uAlphaCutoff;
                out vec4 fragColor;
                void main() {
                    vec4 base = texture(uTex, vUv) * uColor;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    if (base.a < 0.01) discard;
                    fragColor = base;
                }
            """.trimIndent(),
        )
    }

    private fun es2Source(id: GlesShaderProgramId): GlesShaderPair = when (id) {
        GlesShaderProgramId.SKY -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                uniform mat4 uViewProj;
                varying vec3 vDir;
                void main() {
                    vDir = normalize(aPosition);
                    vec4 clip = uViewProj * vec4(aPosition, 1.0);
                    gl_Position = clip.xyww;
                }
            """.trimIndent(),
            fragmentSource = """
                #version 100
                precision mediump float;
                varying vec3 vDir;
                uniform vec3 uHorizonColor;
                uniform vec3 uZenithColor;
                uniform vec3 uSunDir;
                uniform vec3 uSunColor;
                uniform vec3 uMoonDir;
                uniform vec4 uCloudTint;
                uniform float uStarIntensity;
                uniform float uTime;
                void main() {
                    vec3 d = normalize(vDir);
                    float elev = clamp(d.z, 0.0, 1.0);
                    vec3 col = mix(uHorizonColor, uZenithColor, pow(elev, 0.55));
                    float sunDot = max(dot(d, normalize(uSunDir)), 0.0);
                    float sunDisc = smoothstep(0.9982, 0.9994, sunDot);
                    col += uSunColor * (sunDisc * 1.4 + pow(sunDot, 24.0) * 0.42);
                    float moonDot = max(dot(d, normalize(uMoonDir)), 0.0);
                    col += vec3(0.75, 0.82, 0.95) * smoothstep(0.9986, 0.9996, moonDot) * 0.85;
                    if (elev > 0.04 && uCloudTint.a > 0.01) {
                        vec2 cuv = d.xy / (elev + 0.25) * 1.8 + vec2(uTime * 0.008, uTime * 0.004);
                        float c = (sin(cuv.x * 2.1) * cos(cuv.y * 2.3)) * 0.5 + 0.5;
                        col = mix(col, uCloudTint.rgb, smoothstep(0.48, 0.86, c) * uCloudTint.a * 0.6);
                    }
                    gl_FragColor = vec4(col + vec3(uStarIntensity * 0.02 * elev), 1.0);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.TERRAIN -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec3 aNormal;
                attribute vec2 aUv;
                uniform mat4 uViewProj;
                varying vec3 vWorldPos;
                varying vec3 vNormal;
                varying vec2 vUv;
                void main() {
                    vWorldPos = aPosition;
                    vNormal = normalize(aNormal);
                    vUv = aUv;
                    gl_Position = uViewProj * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource = """
                #version 100
                precision mediump float;
                varying vec3 vWorldPos;
                varying vec3 vNormal;
                varying vec2 vUv;
                uniform sampler2D uComposition;
                uniform sampler2D uDetail0;
                uniform sampler2D uDetail1;
                uniform sampler2D uDetail2;
                uniform sampler2D uDetail3;
                uniform vec4 uDetailUse;
                uniform vec3 uFallback0;
                uniform vec3 uFallback1;
                uniform vec3 uFallback2;
                uniform vec3 uFallback3;
                uniform float uTileScale;
                uniform vec3 uLightDir;
                uniform vec3 uLightColor;
                uniform vec3 uAmbientColor;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform float uWaterHeight;
                uniform vec3 uCameraPos;
                void main() {
                    float comp = texture2D(uComposition, vUv).r * 3.0;
                    vec2 tuv = vUv * uTileScale;
                    vec3 d0 = mix(uFallback0, texture2D(uDetail0, tuv).rgb, uDetailUse.x);
                    vec3 d1 = mix(uFallback1, texture2D(uDetail1, tuv).rgb, uDetailUse.y);
                    vec3 d2 = mix(uFallback2, texture2D(uDetail2, tuv).rgb, uDetailUse.z);
                    vec3 d3 = mix(uFallback3, texture2D(uDetail3, tuv).rgb, uDetailUse.w);
                    vec3 albedo;
                    if (comp < 1.0) {
                        albedo = mix(d0, d1, clamp(comp, 0.0, 1.0));
                    } else if (comp < 2.0) {
                        albedo = mix(d1, d2, clamp(comp - 1.0, 0.0, 1.0));
                    } else {
                        albedo = mix(d2, d3, clamp(comp - 2.0, 0.0, 1.0));
                    }
                    float ndl = max(dot(normalize(vNormal), normalize(uLightDir)), 0.0);
                    vec3 lit = albedo * (uAmbientColor + uLightColor * ndl);
                    float dist = length(vWorldPos - uCameraPos);
                    float fog = (uCameraPos.z < uWaterHeight || vWorldPos.z < uWaterHeight)
                        ? 1.0 - exp(-dist * max(uFogDensity * 0.035, 0.01))
                        : clamp((dist - 48.0) / 360.0, 0.0, 0.72);
                    gl_FragColor = vec4(mix(lit, uFogColor, clamp(fog, 0.0, 1.0)), 1.0);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.PRIM_LIT -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec3 aNormal;
                attribute vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                varying vec3 vWorldPos;
                varying vec3 vNormal;
                varying vec2 vUv;
                ${normalTransform.prependIndent("                ")}
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                   vNormal = transformNormal(uModel, aNormal);
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = false),
        )

        GlesShaderProgramId.PRIM_UNLIT -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec3 aNormal;
                attribute vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                varying vec3 vWorldPos;
                varying vec2 vUv;
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = """
                #version 100
                precision mediump float;
                varying vec3 vWorldPos;
                varying vec2 vUv;
                uniform sampler2D uTex;
                uniform vec4 uColor;
                uniform float uAlphaCutoff;
                uniform float uGlow;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform float uWaterHeight;
                uniform vec3 uCameraPos;
                void main() {
                    vec4 base = texture2D(uTex, vUv) * uColor;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    vec3 col = base.rgb * (1.0 + uGlow * 0.65);
                    float dist = length(vWorldPos - uCameraPos);
                    float fog = (uCameraPos.z < uWaterHeight || vWorldPos.z < uWaterHeight)
                        ? 1.0 - exp(-dist * max(uFogDensity * 0.035, 0.01))
                        : clamp((dist - 64.0) / 420.0, 0.0, 0.55);
                    gl_FragColor = vec4(mix(col, uFogColor, clamp(fog, 0.0, 1.0)), base.a);
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.RIGGED_MESH -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec3 aNormal;
                attribute vec2 aUv;
                attribute vec4 aJoints;
                attribute vec4 aWeights;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                uniform mat4 uBones[$MAX_GPU_BONES_ES2];
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                varying vec3 vWorldPos;
                varying vec3 vNormal;
                varying vec2 vUv;
                ${normalTransform.prependIndent("                ")}
                void main() {
                    int j0 = int(clamp(aJoints.x, 0.0, ${MAX_GPU_BONES_ES2 - 1}.0));
                    int j1 = int(clamp(aJoints.y, 0.0, ${MAX_GPU_BONES_ES2 - 1}.0));
                    int j2 = int(clamp(aJoints.z, 0.0, ${MAX_GPU_BONES_ES2 - 1}.0));
                    int j3 = int(clamp(aJoints.w, 0.0, ${MAX_GPU_BONES_ES2 - 1}.0));
                    mat4 skinMat =
                        uBones[j0] * aWeights.x +
                        uBones[j1] * aWeights.y +
                        uBones[j2] * aWeights.z +
                        uBones[j3] * aWeights.w;
                    vec4 wp = uModel * (skinMat * vec4(aPosition, 1.0));
                    vWorldPos = wp.xyz;
                    vNormal = transformNormal(uModel, transformNormal(skinMat, aNormal));
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = litFragmentShader(isEs3 = false),
        )

        GlesShaderProgramId.WATER -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec2 aUv;
                uniform mat4 uViewProj;
                uniform mat4 uModel;
                varying vec3 vWorldPos;
                varying vec2 vUv;
                void main() {
                    vec4 wp = uModel * vec4(aPosition, 1.0);
                    vWorldPos = wp.xyz;
                    vUv = aUv;
                    gl_Position = uViewProj * wp;
                }
            """.trimIndent(),
            fragmentSource = """
                #version 100
                precision mediump float;
                varying vec3 vWorldPos;
                varying vec2 vUv;
                uniform sampler2D uNormalMap;
                uniform float uUseNormalMap;
                uniform float uTime;
                uniform vec3 uCameraPos;
                uniform float uWaterHeight;
                uniform vec3 uFogColor;
                uniform float uFogDensity;
                uniform vec3 uSkyColor;
                uniform vec3 uLightDir;
                uniform vec3 uLightColor;
                uniform vec2 uFresnelParams;
                uniform vec4 uWaveDirs;
                void main() {
                    vec2 p = vWorldPos.xy * 0.085;
                    vec3 n;
                    if (uUseNormalMap > 0.5) {
                        vec3 n1 = texture2D(uNormalMap, p + uWaveDirs.xy * (uTime * 0.08)).xyz * 2.0 - 1.0;
                        vec3 n2 = texture2D(uNormalMap, p * 1.45 + uWaveDirs.zw * (uTime * 0.06)).xyz * 2.0 - 1.0;
                        n = normalize(vec3((n1.xy + n2.xy) * 0.35, 1.0));
                    } else {
                        float wx = sin(p.x * 5.2 + uTime * 1.4) * 0.055;
                        float wy = cos(p.y * 5.7 + uTime * 1.2) * 0.055;
                        n = normalize(vec3(wx, wy, 1.0));
                    }
                    vec3 viewDir = normalize(uCameraPos - vWorldPos);
                    if (uCameraPos.z < uWaterHeight) n = -n;
                    float ndv = clamp(abs(dot(n, viewDir)), 0.0, 1.0);
                    float fresnel = clamp(uFresnelParams.y + uFresnelParams.x * pow(1.0 - ndv, 4.0), 0.08, 0.95);
                    vec3 halfVec = normalize(normalize(uLightDir) + viewDir);
                    float spec = pow(max(dot(n, halfVec), 0.0), 64.0) * 0.85;
                    vec3 waterCol = mix(uFogColor, uSkyColor, fresnel) + uLightColor * spec;
                    float dist = length(vWorldPos - uCameraPos);
                    float fog = clamp(1.0 - exp(-dist * max(uFogDensity * 0.004, 0.0015)), 0.0, 0.85);
                    gl_FragColor = vec4(mix(waterCol, uSkyColor, fog), clamp(0.62 + fresnel * 0.34, 0.55, 0.94));
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.PARTICLE -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec4 aColor;
                attribute vec2 aUv;
                uniform mat4 uViewProj;
                varying vec4 vColor;
                varying vec2 vUv;
                void main() {
                    vColor = aColor;
                    vUv = aUv;
                    gl_Position = uViewProj * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource = """
                #version 100
                precision mediump float;
                varying vec4 vColor;
                varying vec2 vUv;
                uniform sampler2D uTex;
                void main() {
                    vec4 outCol = texture2D(uTex, vUv) * vColor;
                    if (outCol.a < 0.02) discard;
                    gl_FragColor = outCol;
                }
            """.trimIndent(),
        )

        GlesShaderProgramId.HUD -> GlesShaderPair(
            glslVersionLabel = "gles20",
            vertexSource = """
                #version 100
                precision highp float;
                attribute vec3 aPosition;
                attribute vec3 aNormal;
                attribute vec2 aUv;
                uniform mat4 uOrthoProj;
                uniform mat4 uModel;
                uniform vec4 uUvTransform;
                uniform vec2 uUvRot;
                varying vec2 vUv;
                void main() {
                    vec2 centered = aUv - vec2(0.5);
                    vec2 rotated = vec2(
                        centered.x * uUvRot.x - centered.y * uUvRot.y,
                        centered.x * uUvRot.y + centered.y * uUvRot.x
                    );
                    vUv = rotated * uUvTransform.xy + vec2(0.5) + uUvTransform.zw;
                    gl_Position = uOrthoProj * uModel * vec4(aPosition, 1.0);
                }
            """.trimIndent(),
            fragmentSource = """
                #version 100
                precision mediump float;
                varying vec2 vUv;
                uniform sampler2D uTex;
                uniform vec4 uColor;
                uniform float uAlphaCutoff;
                void main() {
                    vec4 base = texture2D(uTex, vUv) * uColor;
                    if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                    if (base.a < 0.01) discard;
                    gl_FragColor = base;
                }
            """.trimIndent(),
        )
    }

    private fun litFragmentShader(isEs3: Boolean): String {
        val header = if (isEs3) "#version 300 es" else "#version 100"
        val inQual = if (isEs3) "in" else "varying"
        val texFn = if (isEs3) "texture" else "texture2D"
        val outDecl = if (isEs3) "out vec4 fragColor;" else ""
        val outAssign = if (isEs3) "fragColor" else "gl_FragColor"
        return """
            $header
            precision mediump float;
            $inQual vec3 vWorldPos;
            $inQual vec3 vNormal;
            $inQual vec2 vUv;
            uniform sampler2D uTex;
            uniform vec4 uColor;
            uniform float uAlphaCutoff;
            uniform float uGlow;
            uniform vec3 uLightDir;
            uniform vec3 uLightColor;
            uniform vec3 uAmbientColor;
            uniform int uLightCount;
            uniform vec4 uLightPosRange[$MAX_POINT_LIGHTS];
            uniform vec4 uLightColorInt[$MAX_POINT_LIGHTS];
            uniform vec3 uFogColor;
            uniform float uFogDensity;
            uniform float uWaterHeight;
            uniform vec3 uCameraPos;
            $outDecl
            void main() {
                vec4 tex = $texFn(uTex, vUv);
                vec4 base = tex * uColor;
                if (uAlphaCutoff > 0.0 && base.a < uAlphaCutoff) discard;
                vec3 n = normalize(vNormal);
                vec3 lDir = normalize(uLightDir);
                float ndl = max(dot(n, lDir), 0.0);
                float hemi = 0.5 + 0.5 * n.z;
                vec3 accum = uAmbientColor * mix(0.75, 1.12, hemi) + uLightColor * ndl;
                for (int i = 0; i < $MAX_POINT_LIGHTS; i++) {
                    if (i >= uLightCount) break;
                    vec3 toLight = uLightPosRange[i].xyz - vWorldPos;
                    float radius = max(uLightPosRange[i].w, 0.1);
                    float d = length(toLight);
                    if (d < radius) {
                        float att = 1.0 - (d / radius);
                        att = att * att;
                        float pNdl = max(dot(n, toLight / max(d, 0.001)), 0.0);
                        accum += uLightColorInt[i].rgb * (uLightColorInt[i].a * att * (0.25 + 0.75 * pNdl));
                    }
                }
                vec3 lit = base.rgb * accum + base.rgb * (uGlow * 0.85);
                float dist = length(vWorldPos - uCameraPos);
                float fogFactor = (uCameraPos.z < uWaterHeight || vWorldPos.z < uWaterHeight)
                    ? 1.0 - exp(-dist * max(uFogDensity * 0.035, 0.01))
                    : clamp((dist - 56.0) / 380.0, 0.0, 0.65);
                $outAssign = vec4(mix(lit, uFogColor, clamp(fogFactor, 0.0, 1.0)), base.a);
            }
        """.trimIndent()
    }
}

/** One linked GLES program with cached attribute and uniform locations. */
internal class GlesProgram(
    val id: GlesShaderProgramId,
    val handle: Int,
    val glslVersionLabel: String,
    val maxBones: Int,
) {
    private val uniformCache = HashMap<String, Int>()
    private val attribCache = HashMap<String, Int>()

    fun use() {
        GLES20.glUseProgram(handle)
    }

    fun uniform(name: String): Int =
        uniformCache.getOrPut(name) { GLES20.glGetUniformLocation(handle, name) }

    fun attrib(name: String): Int =
        attribCache.getOrPut(name) { GLES20.glGetAttribLocation(handle, name) }

    fun destroy() {
        if (handle != 0) GLES20.glDeleteProgram(handle)
        uniformCache.clear()
        attribCache.clear()
    }
}

/**
 * Compiles, links, and caches all OpenGL ES shader programs with automatic ES 3.0 -> ES 2.0
 * per-program fallback and [MaterialCompileRecord] diagnostics tracking.
 */
internal class GlesShaderLibrary(private val preferEs3: Boolean) {
    private val programs = HashMap<GlesShaderProgramId, GlesProgram>()
    private val records = ArrayList<MaterialCompileRecord>()

    fun compileAll() {
        records.clear()
        for (id in GlesShaderProgramId.entries) {
            compileProgram(id)
        }
    }

    operator fun get(id: GlesShaderProgramId): GlesProgram? = programs[id]

    fun compileRecords(): List<MaterialCompileRecord> = records.toList()

    fun destroy() {
        for (p in programs.values) p.destroy()
        programs.clear()
    }

    private fun compileProgram(id: GlesShaderProgramId) {
        val t0 = SystemClock.elapsedRealtime()
        if (preferEs3) {
            val es3 = GlesShaderCatalog.shaderPair(id, useEs3 = true)
            val (handle, err) = linkPair(es3)
            if (handle != 0) {
                programs[id] = GlesProgram(id, handle, es3.glslVersionLabel, GlesShaderCatalog.MAX_GPU_BONES_ES3)
                records += MaterialCompileRecord(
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
            val (fallbackHandle, fallbackErr) = linkPair(es2)
            if (fallbackHandle != 0) {
                programs[id] = GlesProgram(id, fallbackHandle, "${es2.glslVersionLabel}_fallback", GlesShaderCatalog.MAX_GPU_BONES_ES2)
                records += MaterialCompileRecord(
                    name = id.programName,
                    source = "${es2.glslVersionLabel}_fallback",
                    sizeBytes = es2.vertexSource.length + es2.fragmentSource.length,
                    compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                    error = err?.let { "ES3 fallback: $it" },
                )
                return
            }
            records += MaterialCompileRecord(
                name = id.programName,
                source = es2.glslVersionLabel,
                sizeBytes = es2.vertexSource.length + es2.fragmentSource.length,
                compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
                error = fallbackErr ?: err ?: "Unknown link failure",
            )
            return
        }

        val es2 = GlesShaderCatalog.shaderPair(id, useEs3 = false)
        val (handle, err) = linkPair(es2)
        if (handle != 0) {
            programs[id] = GlesProgram(id, handle, es2.glslVersionLabel, GlesShaderCatalog.MAX_GPU_BONES_ES2)
        }
        records += MaterialCompileRecord(
            name = id.programName,
            source = es2.glslVersionLabel,
            sizeBytes = es2.vertexSource.length + es2.fragmentSource.length,
            compileMs = (SystemClock.elapsedRealtime() - t0).coerceAtLeast(0L),
            error = err,
        )
    }

    private fun linkPair(pair: GlesShaderPair): Pair<Int, String?> {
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

    private fun compileStage(stage: Int, source: String): Pair<Int, String?> {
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
