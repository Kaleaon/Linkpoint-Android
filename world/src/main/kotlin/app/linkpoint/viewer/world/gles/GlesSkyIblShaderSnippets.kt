package app.linkpoint.viewer.world.gles

/**
 * Shared OpenGL ES 3.0 GLSL snippets for sky IBL cubemap sampling, split-sum BRDF LUT evaluation,
 * and L2 spherical harmonics diffuse irradiance.
 */
internal object GlesSkyIblShaderSnippets {
    private fun indentBlock(block: String, indent: String): String = block.trimIndent().lineSequence().joinToString("\n") { line -> if (line.isEmpty()) "" else "$indent$line" }

    fun iblUniformsDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform samplerCube uIblEnvMap;
            uniform sampler2D uBrdfLut;
            uniform vec3 uIblSh[9];
            uniform vec4 uIblParams;
            #define uIblMaxMip uIblParams.y
            #define uIblAmbiance uIblParams.w
            """,
        indent,
    )

    fun evalShIrradianceSnippet(indent: String): String = indentBlock(
        """
            vec3 evalShIrradiance(vec3 n) {
                vec3 res = uIblSh[0]
                    + uIblSh[1] * n.y
                    + uIblSh[2] * n.z
                    + uIblSh[3] * n.x
                    + uIblSh[4] * (n.x * n.y)
                    + uIblSh[5] * (n.y * n.z)
                    + uIblSh[6] * (3.0 * n.z * n.z - 1.0)
                    + uIblSh[7] * (n.x * n.z)
                    + uIblSh[8] * (n.x * n.x - n.y * n.y);
                return max(res, vec3(0.0));
            }
            """,
        indent,
    )

    fun iblEnvDiffuseSpecSnippet(indent: String): String = indentBlock(
        """
            float iblScale = uIblParams.z * uIblAmbiance;
            vec3 reflDir = reflect(-viewDir, n);
            vec3 diffIrradiance = (uIblParams.x > 0.5)
                ? (evalShIrradiance(n) * iblScale * ao)
                : ambEnv;
            vec3 envDiff = (vec3(1.0) - Fenv) * (1.0 - metallic) * albedoLin * diffIrradiance;
            vec2 brdf = texture(uBrdfLut, vec2(clamp(ndv, 0.0, 1.0), roughness)).rg;
            vec3 prefiltered = textureLod(uIblEnvMap, reflDir, roughness * uIblMaxMip).rgb;
            vec3 envSpec = (uIblParams.x > 0.5)
                ? (prefiltered * (F0 * brdf.x + brdf.y) * iblScale * ao)
                : vec3(0.0);
            """,
        indent,
    )

    fun iblDiffuseAmbientSnippet(indent: String): String = indentBlock(
        """
            vec3 legacyAmb = (uIblParams.x > 0.5)
                ? (evalShIrradiance(n) * (uIblParams.z * uIblAmbiance))
                : (uAmbientColor * mix(0.74, 1.14, hemi));
            """,
        indent,
    )

    fun localProbeUniformsDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform samplerCube uLocalProbeMap;
            uniform highp vec3 uLocalProbeCenter;
            uniform vec3 uLocalProbeAxisX;
            uniform vec3 uLocalProbeAxisY;
            uniform vec3 uLocalProbeAxisZ;
            uniform vec3 uLocalProbeHalfExtents;
            uniform vec4 uLocalProbeParams;
            uniform float uLocalProbeWeight;
            """,
        indent,
    )

    fun localProbeBoxProjectionSnippet(indent: String): String = indentBlock(
        """
            vec3 sampleLocalProbeRadiance(vec3 reflDir, float sampleRoughness, out float outProbeBlend) {
                outProbeBlend = 0.0;
                if (uLocalProbeWeight > 0.001) {
                    highp vec3 probeRelPos = vWorldPos - uLocalProbeCenter;
                    vec3 probeLocalPos = vec3(
                        dot(probeRelPos, uLocalProbeAxisX),
                        dot(probeRelPos, uLocalProbeAxisY),
                        dot(probeRelPos, uLocalProbeAxisZ)
                    );
                    vec3 probeHalfExt = max(uLocalProbeHalfExtents, vec3(0.01));
                    bool probeIsSphere = uLocalProbeParams.z > 0.5;
                    vec3 probeSignedNormPos = probeLocalPos / probeHalfExt;
                    float probeDistNorm = probeIsSphere
                        ? length(probeSignedNormPos)
                        : max(abs(probeSignedNormPos.x), max(abs(probeSignedNormPos.y), abs(probeSignedNormPos.z)));
                    float probeFade = 1.0 - smoothstep(0.85, 1.0, probeDistNorm);
                    float probeBlend = clamp(uLocalProbeWeight * probeFade, 0.0, 1.0);
                    if (probeBlend > 0.001) {
                        vec3 probeLocalR = vec3(
                            dot(reflDir, uLocalProbeAxisX),
                            dot(reflDir, uLocalProbeAxisY),
                            dot(reflDir, uLocalProbeAxisZ)
                        );
                        float probeTHit = 0.0;
                        if (probeIsSphere) {
                            vec3 probeRNorm = probeLocalR / probeHalfExt;
                            float probeA = dot(probeRNorm, probeRNorm);
                            float probeB = dot(probeSignedNormPos, probeRNorm);
                            float probeC = dot(probeSignedNormPos, probeSignedNormPos) - 1.0;
                            float probeDisc = probeB * probeB - probeA * probeC;
                            if (probeA > 1e-6 && probeDisc >= 0.0) {
                                probeTHit = max((-probeB + sqrt(probeDisc)) / probeA, 0.0);
                            }
                        } else {
                            vec3 probeSafeR = vec3(
                                abs(probeLocalR.x) > 1e-4 ? probeLocalR.x : (probeLocalR.x >= 0.0 ? 1e-4 : -1e-4),
                                abs(probeLocalR.y) > 1e-4 ? probeLocalR.y : (probeLocalR.y >= 0.0 ? 1e-4 : -1e-4),
                                abs(probeLocalR.z) > 1e-4 ? probeLocalR.z : (probeLocalR.z >= 0.0 ? 1e-4 : -1e-4)
                            );
                            vec3 probeTMax = (probeHalfExt - probeLocalPos) / probeSafeR;
                            vec3 probeTMin = (-probeHalfExt - probeLocalPos) / probeSafeR;
                            vec3 probeTLargest = max(probeTMax, probeTMin);
                            probeTHit = max(min(min(probeTLargest.x, probeTLargest.y), probeTLargest.z), 0.0);
                        }
                        highp vec3 probeHitOffset = probeRelPos + reflDir * probeTHit;
                        highp float probeHitLenSq = dot(probeHitOffset, probeHitOffset);
                        vec3 probeSampleDir = (probeHitLenSq > 1e-8)
                            ? (probeHitOffset * inversesqrt(probeHitLenSq))
                            : reflDir;
                        float probeLod = sampleRoughness * max(uLocalProbeParams.x, 0.0);
                        vec3 probeRadiance = textureLod(uLocalProbeMap, probeSampleDir, probeLod).rgb;
                        float probeIntensity = max(uLocalProbeParams.y, 0.0);
                        outProbeBlend = probeBlend;
                        return probeRadiance * probeIntensity;
                    }
                }
                return vec3(0.0);
            }
            """,
        indent,
    )

    fun planarMirrorRadianceHelperSnippet(indent: String): String = indentBlock(
        """
            vec3 samplePlanarMirrorRadiance(highp vec2 mirrorUv, float sampleRoughness, float mirrorStrength) {
                float mirrorLod = sampleRoughness * max(uMirrorParams.z, 0.0);
                return textureLod(uMirrorMap, mirrorUv, mirrorLod).rgb * mirrorStrength;
            }
            """,
        indent,
    )

    fun planarMirrorUniformsDeclsSnippet(indent: String): String = indentBlock(
        """
            uniform sampler2D uMirrorMap;
            uniform highp mat4 uMirrorViewProj;
            uniform vec4 uMirrorParams;
            """,
        indent,
    )

    private fun planarMirrorSampleBlockSnippet(
        indent: String,
        body: String,
    ): String = indentBlock(
        """
            if (uMirrorParams.x > 0.5) {
                highp vec4 mirrorClip = uMirrorViewProj * vec4(vWorldPos, 1.0);
                if (mirrorClip.w > 0.0) {
                    highp vec2 mirrorBaseUv = (mirrorClip.xy / mirrorClip.w) * 0.5 + vec2(0.5);
                    if (mirrorBaseUv.x >= 0.0 && mirrorBaseUv.x <= 1.0 && mirrorBaseUv.y >= 0.0 && mirrorBaseUv.y <= 1.0) {
                        highp vec3 mirrorRowX = vec3(uMirrorViewProj[0].x, uMirrorViewProj[1].x, uMirrorViewProj[2].x);
                        highp vec3 mirrorRowY = vec3(uMirrorViewProj[0].y, uMirrorViewProj[1].y, uMirrorViewProj[2].y);
                        vec3 mirrorAxisX = mirrorRowX / max(length(mirrorRowX), 1e-4);
                        vec3 mirrorAxisY = mirrorRowY / max(length(mirrorRowY), 1e-4);
                        vec3 worldNormalDelta = n - geomN;
                        vec2 mirrorNormalOffset = clamp(vec2(dot(worldNormalDelta, mirrorAxisX), dot(worldNormalDelta, mirrorAxisY)) * 0.04, vec2(-0.04), vec2(0.04));
                        highp vec2 mirrorUv = clamp(mirrorBaseUv + mirrorNormalOffset, vec2(0.002), vec2(0.998));
                        float edgeDist = min(min(mirrorBaseUv.x, 1.0 - mirrorBaseUv.x), min(mirrorBaseUv.y, 1.0 - mirrorBaseUv.y));
                        float edgeFade = smoothstep(0.0, 0.06, edgeDist);
                        float mirrorStrength = clamp(uMirrorParams.y, 0.0, 2.0);
                        float mirrorBlend = clamp(mirrorStrength, 0.0, 1.0) * edgeFade;
${indentBlock(body, "                        ")}
                    }
                }
            }
            """,
        indent,
    )

    fun planarMirrorCompositeSnippet(indent: String): String = indentBlock(
        """
            highp vec2 envMirrorBaseUv = vec2(0.0);
            float envMirrorStrength = 0.0;
            float envMirrorBlend = 0.0;
            ${planarMirrorSampleBlockSnippet(
            indent = "            ",
            body = """
                envMirrorBaseUv = clamp(mirrorBaseUv, vec2(0.002), vec2(0.998));
                envMirrorStrength = mirrorStrength;
                envMirrorBlend = mirrorBlend;
                float mirrorLod = roughness * max(uMirrorParams.z, 0.0);
                vec3 mirrorRefl = textureLod(uMirrorMap, mirrorUv, mirrorLod).rgb;
                vec3 mirrorSpec = mirrorRefl * (F0 * brdf.x + brdf.y) * mirrorStrength * ao;
                envSpec = mix(envSpec, mirrorSpec, mirrorBlend);
                """,
        ).trimStart()}
            """,
        indent,
    )

    fun legacyPlanarMirrorCompositeSnippet(indent: String): String = planarMirrorSampleBlockSnippet(
        indent = indent,
        body = """
            vec3 mirrorRefl = textureLod(uMirrorMap, mirrorUv, 0.0).rgb;
            shaded = mix(shaded, mirrorRefl * base.rgb * mirrorStrength, mirrorBlend);
            """,
    )
}
