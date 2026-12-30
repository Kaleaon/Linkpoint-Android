package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.env.AuroraAtmosphereFrame
import app.linkpoint.core.scene.FilamentRenderPolicy

/**
 * Builds the OpenGL ES 3.0 / ES 2.0 crepuscular god rays shader pair.
 *
 * On ES 3.0, when `uCompositeMode > 0.5`, upsamples the half-resolution shaft texture
 * (`uGodRaysMap`) additively onto `sceneFbo`. Otherwise, when `uUseSceneDepth > 0.5`, performs a
 * bounded adaptive-tap (up to 16) interleaved-jittered radial march toward `uSunScreenPos`
 * sampling the feedback-free half-resolution scene depth snapshot (`refractDepthTex`) after an
 * early radial distance and `verticalMask` bailout. On ES 2.0 or when `uUseSceneDepth <= 0.5`,
 * falls back cleanly without sampling depth.
 */
internal fun buildGlesGodRaysShader(isEs3: Boolean): GlesShaderPair {
    val header = if (isEs3) "#version 300 es" else "#version 100"
    val label = if (isEs3) "gles30" else "gles20"
    val attr = if (isEs3) "in" else "attribute"
    val vOut = if (isEs3) "out" else "varying"
    val vIn = if (isEs3) "in" else "varying"
    val outDecl = if (isEs3) "out vec4 fragColor;" else ""
    val outAssign = if (isEs3) "fragColor" else "gl_FragColor"
    val highp = if (isEs3) "highp" else "HIGHP"
    val fragPrecision =
        if (isEs3) {
            "precision mediump float;"
        } else {
            """
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            #define HIGHP highp
            #else
            #define HIGHP mediump
            #endif
            precision mediump float;
            """.trimIndent()
        }
    val es3Uniforms =
        if (isEs3) {
            """
            uniform float uLinearOutput;
            uniform highp sampler2D uSceneDepthMap;
            uniform float uUseSceneDepth;
            uniform highp float uDepthNear;
            uniform highp float uDepthFar;
            uniform int uSampleCount;
            uniform float uCompositeMode;
            uniform sampler2D uGodRaysMap;
            """.trimIndent()
        } else {
            ""
        }
    val es3CompositeEarlyOut =
        if (isEs3) {
            """
            if (uCompositeMode > 0.5) {
                fragColor = texture(uGodRaysMap, vUv);
                return;
            }
            """.trimIndent()
        } else {
            ""
        }
    val es3Helpers =
        if (isEs3) {
            """
            vec3 srgbToLinear(vec3 c) {
                vec3 safeC = max(c, vec3(0.0));
                vec3 low = safeC / vec3(12.92);
                vec3 high = pow((safeC + vec3(0.055)) / vec3(1.055), vec3(2.4));
                return mix(high, low, lessThanEqual(safeC, vec3(0.04045)));
            }
            highp float linearizeSceneDepth(highp float depthSample) {
                highp float nearP = max(uDepthNear, 0.01);
                highp float farP = max(uDepthFar, nearP + 1.0);
                highp float zNdc = depthSample * 2.0 - 1.0;
                return clamp((2.0 * nearP * farP) / max(farP + nearP - zNdc * (farP - nearP), 1e-4), nearP, farP);
            }
            float interleavedGradientNoise(vec2 pixelCoord) {
                vec3 magic = vec3(0.06711056, 0.00583715, 52.9829189);
                return fract(magic.z * fract(dot(pixelCoord, magic.xy)));
            }
            """.trimIndent()
        } else {
            ""
        }
    val scatterBlock =
        if (isEs3) {
            """
            float scattered = 0.0;
            if (uUseSceneDepth > 0.5) {
                const int MAX_SAMPLES = 16;
                int sampleCount = clamp(uSampleCount, 4, MAX_SAMPLES);
                const float density = 0.96;
                const float decay = 0.92;
                vec2 toSun = uSunScreenPos - vUv;
                vec2 stepUv = toSun * (density / float(sampleCount));
                float jitter = interleavedGradientNoise(gl_FragCoord.xy);
                vec2 sampleUv = vUv + stepUv * jitter;
                highp float skyThreshold = uDepthFar * 0.92;
                float illuminationDecay = 1.0;
                float accum = 0.0;
                float weightSum = 0.0;
                for (int i = 0; i < MAX_SAMPLES; i++) {
                    if (i >= sampleCount) {
                        break;
                    }
                    vec2 clampedUv = clamp(sampleUv, vec2(0.002), vec2(0.998));
                    highp float sceneDepth = texture(uSceneDepthMap, clampedUv).r;
                    highp float linearDepth = linearizeSceneDepth(sceneDepth);
                    float skyVis = smoothstep(skyThreshold * 0.96, skyThreshold, linearDepth);
                    vec2 sDelta = clampedUv - uSunScreenPos;
                    float sDist = length(vec2(sDelta.x * uAspect, sDelta.y));
                    float sunSource = exp(-sDist * 4.5) + exp(-sDist * 14.0) * 0.55;
                    float inBounds = step(0.0, sampleUv.x) * step(sampleUv.x, 1.0) *
                        step(0.0, sampleUv.y) * step(sampleUv.y, 1.0);
                    accum += skyVis * sunSource * mix(0.35, 1.0, inBounds) * illuminationDecay;
                    weightSum += illuminationDecay;
                    illuminationDecay *= decay;
                    sampleUv += stepUv;
                }
                float marchVis = accum / max(weightSum, 0.0001);
                float radialFalloff = exp(-dist * 1.65);
                scattered = marchVis * (0.85 + 0.35 * radialFalloff);
            } else {
                float radialDecay = exp(-dist * 2.65) * 0.55;
                float coreGlow = exp(-dist * 9.5) * 0.22;
                scattered = radialDecay + coreGlow;
            }
            """.trimIndent()
        } else {
            """
            float radialDecay = exp(-dist * 2.65) * 0.55;
            float coreGlow = exp(-dist * 9.5) * 0.22;
            float scattered = radialDecay + coreGlow;
            """.trimIndent()
        }
    val rayColorExpr =
        if (isEs3) {
            "vec3 rayCol = (uLinearOutput > 0.5) ? srgbToLinear(uRayColor) : uRayColor;"
        } else {
            "vec3 rayCol = uRayColor;"
        }
    fun dedentShader(source: String): String = source.lines().map { it.trim() }.filter { it.isNotEmpty() }.joinToString("\n") + "\n"
    return GlesShaderPair(
        glslVersionLabel = label,
        vertexSource = dedentShader(
            """
            $header
            precision highp float;
            $attr vec2 aPosition;
            $attr vec2 aUv;
            $vOut vec2 vUv;
            void main() {
                vUv = aUv;
                gl_Position = vec4(aPosition, 0.0, 1.0);
            }
            """.trimIndent(),
        ),
        fragmentSource = dedentShader(
            """
            $header
            $fragPrecision
            $vIn vec2 vUv;
            uniform vec2 uSunScreenPos;
            uniform vec3 uRayColor;
            uniform float uRayStrength;
            uniform $highp float uTime;
            uniform float uAspect;
            $es3Uniforms
            $outDecl
            $es3Helpers
            void main() {
                $es3CompositeEarlyOut
                if (uRayStrength <= 0.004) {
                    discard;
                }
                vec2 delta = vUv - uSunScreenPos;
                vec2 aspectDelta = vec2(delta.x * uAspect, delta.y);
                float dist = length(aspectDelta);
                float verticalMask = smoothstep(0.0, 0.28, vUv.y + 0.15);
                const float MAX_RADIAL_DIST = 1.5;
                if (verticalMask <= 0.001 || dist >= MAX_RADIAL_DIST) {
                    discard;
                }
                $highp float phase1 = fract(uTime * 0.013 + delta.x * 1.7 + delta.y * 0.9);
                $highp float phase2 = fract(uTime * 0.021 - delta.x * 1.1 + delta.y * 1.9);
                $highp float phase3 = fract(uTime * 0.007 + delta.x * 2.3 - delta.y * 0.6);
                float shaftPattern = 0.86 + 0.14 * sin(6.2831853 * phase1) *
                    sin(6.2831853 * phase2) * sin(6.2831853 * phase3);
                $scatterBlock
                float edgeFade = 1.0 - smoothstep(MAX_RADIAL_DIST * 0.72, MAX_RADIAL_DIST, dist);
                float intensity = clamp(scattered * edgeFade * verticalMask * shaftPattern * uRayStrength * 0.52, 0.0, 0.85);
                $rayColorExpr
                $outAssign = vec4(rayCol * intensity, intensity);
            }
            """.trimIndent(),
        ),
    )
}

/**
 * Binds god-rays uniforms and optional feedback-free ES 3.0 scene depth texture (`refractDepthTex`)
 * on `GL_TEXTURE0`. Returns `true` when a depth texture was bound and should be unbound after draw.
 */
internal fun bindGlesGodRaysUniforms(
    program: GlesProgram,
    frame: AuroraAtmosphereFrame,
    timeSeconds: Float,
    aspect: Float,
    linearOutput: Boolean,
    isEs3: Boolean,
    sceneDepthTexId: Int,
    cameraNear: Float,
    cameraFar: Float,
    sampleCount: Int = FilamentRenderPolicy.GOD_RAYS_SAMPLES_HIGH,
): Boolean {
    val compositeLoc = program.uniform("uCompositeMode")
    if (compositeLoc >= 0) {
        GLES20.glUniform1f(compositeLoc, 0f)
    }
    GLES20.glUniform2f(program.uniform("uSunScreenPos"), frame.sunScreenU, frame.sunScreenV)
    GLES20.glUniform3fv(program.uniform("uRayColor"), 1, frame.godRaysColor, 0)
    GLES20.glUniform1f(program.uniform("uRayStrength"), frame.godRaysStrength)
    GLES20.glUniform1f(program.uniform("uTime"), timeSeconds)
    GLES20.glUniform1f(program.uniform("uAspect"), aspect.coerceIn(0.35f, 4.0f))
    val linearOutLoc = program.uniform("uLinearOutput")
    if (linearOutLoc >= 0) {
        GLES20.glUniform1f(linearOutLoc, if (linearOutput) 1f else 0f)
    }
    val sampleCountLoc = program.uniform("uSampleCount")
    if (sampleCountLoc >= 0) {
        val clampedSamples = sampleCount.coerceIn(
            FilamentRenderPolicy.MIN_GOD_RAYS_SAMPLE_COUNT,
            FilamentRenderPolicy.MAX_GOD_RAYS_SAMPLE_COUNT,
        )
        GLES20.glUniform1i(sampleCountLoc, clampedSamples)
    }
    val useDepth = isEs3 && sceneDepthTexId != 0
    val useDepthLoc = program.uniform("uUseSceneDepth")
    if (useDepthLoc >= 0) {
        GLES20.glUniform1f(useDepthLoc, if (useDepth) 1f else 0f)
    }
    if (!useDepth) return false
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, sceneDepthTexId)
    val depthMapLoc = program.uniform("uSceneDepthMap")
    if (depthMapLoc >= 0) {
        GLES20.glUniform1i(depthMapLoc, 0)
    }
    val safeNear = cameraNear.coerceAtLeast(0.01f)
    val safeFar = cameraFar.coerceAtLeast(safeNear + 1f)
    val nearLoc = program.uniform("uDepthNear")
    if (nearLoc >= 0) {
        GLES20.glUniform1f(nearLoc, safeNear)
    }
    val farLoc = program.uniform("uDepthFar")
    if (farLoc >= 0) {
        GLES20.glUniform1f(farLoc, safeFar)
    }
    return true
}

/**
 * Binds the ES 3.0 half-resolution god-rays shaft texture on `GL_TEXTURE0` and switches
 * [program] into lightweight additive upsample composite mode (`uCompositeMode = 1`).
 */
internal fun bindGlesGodRaysCompositeUniforms(
    program: GlesProgram,
    godRaysTexId: Int,
) {
    val compositeLoc = program.uniform("uCompositeMode")
    if (compositeLoc >= 0) {
        GLES20.glUniform1f(compositeLoc, 1f)
    }
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, godRaysTexId)
    val mapLoc = program.uniform("uGodRaysMap")
    if (mapLoc >= 0) {
        GLES20.glUniform1i(mapLoc, 0)
    }
}

internal fun unbindGlesGodRaysDepthTexture() {
    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
    GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
}
