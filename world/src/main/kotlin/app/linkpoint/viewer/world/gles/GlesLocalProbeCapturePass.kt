package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import android.opengl.GLES30
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FrustumCuller
import app.linkpoint.core.scene.LocalProbeCaptureScheduler
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.ReflectionProbeParams
import app.linkpoint.core.scene.Vec3
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.sqrt

/**
 * Linear-only output flags for offscreen ES 3.0 reflection captures (local reflection probes and
 * planar mirrors). Both `uLocalProbeMap` and `uMirrorMap` are sampled as linear radiance by
 * `GlesSkyIblShaderSnippets`, so captures must never inherit `directToneMap = true` from a
 * `GL_RGBA8` main scene fallback.
 */
internal data class GlesReflectionCaptureOutputMode(
    val wantHdrColorTarget: Boolean,
    val toneMapEnabled: Float,
    val directToneMap: Boolean,
    val linearOutput: Boolean,
)

internal object GlesReflectionCaptureColorPolicy {
    private val LINEAR_CAPTURE = GlesReflectionCaptureOutputMode(
        wantHdrColorTarget = true,
        toneMapEnabled = 0f,
        directToneMap = false,
        linearOutput = true,
    )

    /**
     * Resolve the capture color-space flags for an ES 3.0 reflection pass. Always requests a
     * linear HDR target (`wantHdrColorTarget = true`, falling back automatically to `GL_RGBA8`
     * when floating-point FBO completeness fails) and emits linear radiance (`toneMapEnabled = 0f`,
     * `directToneMap = false`, `linearOutput = true`) regardless of whether the main scene is
     * direct-tone-mapping into `GL_RGBA8`.
     */
    fun resolveCaptureOutputMode(
        @Suppress("UNUSED_PARAMETER") mainSceneDirectToneMap: Boolean,
    ): GlesReflectionCaptureOutputMode = LINEAR_CAPTURE
}

/**
 * Smooth exponential cross-fade controller for transitioning indoor lit surfaces between global
 * sky IBL and the active local box-projected reflection probe without visual pops.
 */
internal class GlesLocalProbeCrossFade(
    private val tauSeconds: Float = DEFAULT_TAU_SECONDS,
) {
    var currentWeight: Float = 0f
        private set

    fun update(hasReadyProbe: Boolean, dtSeconds: Float): Float {
        val target = if (hasReadyProbe) 1f else 0f
        if (!dtSeconds.isFinite() || dtSeconds <= 0f || tauSeconds <= 0f) {
            currentWeight = target
            return currentWeight
        }
        val alpha = (1.0 - exp((-dtSeconds / tauSeconds).toDouble())).toFloat().coerceIn(0f, 1f)
        currentWeight = (currentWeight + (target - currentWeight) * alpha).coerceIn(0f, 1f)
        if (kotlin.math.abs(target - currentWeight) < SNAP_EPSILON) {
            currentWeight = target
        }
        return currentWeight
    }

    fun reset() {
        currentWeight = 0f
    }

    companion object {
        const val DEFAULT_TAU_SECONDS: Float = 0.14f
        private const val SNAP_EPSILON: Float = 1e-3f
    }
}

/**
 * Pure-Kotlin OpenGL ES 3.0 GLSL sources for the optional amortized 1-mip-per-frame GGX
 * specular prefilter pass used by [GlesLocalProbeCapturePass].
 */
internal object GlesLocalProbeGgxPrefilterShaders {
    const val VERTEX_SHADER: String = """#version 300 es
out vec2 vUv;
void main() {
    vec2 pos = vec2(
        (gl_VertexID == 1) ? 3.0 : -1.0,
        (gl_VertexID == 2) ? 3.0 : -1.0
    );
    vUv = pos * 0.5 + 0.5;
    gl_Position = vec4(pos, 0.0, 1.0);
}
"""

    const val FRAGMENT_SHADER: String = """#version 300 es
precision highp float;
in vec2 vUv;
uniform samplerCube uSourceCubemap;
uniform int uFaceIndex;
uniform float uRoughness;
uniform float uSourceSize;
out vec4 fragColor;

const float PI = 3.14159265359;
const uint SAMPLE_COUNT = 16u;

vec3 faceDirection(int face, vec2 uv) {
    vec2 p = uv * 2.0 - 1.0;
    if (face == 0) return normalize(vec3( 1.0, -p.y, -p.x));
    if (face == 1) return normalize(vec3(-1.0, -p.y,  p.x));
    if (face == 2) return normalize(vec3( p.x,  1.0,  p.y));
    if (face == 3) return normalize(vec3( p.x, -1.0, -p.y));
    if (face == 4) return normalize(vec3( p.x, -p.y,  1.0));
    return normalize(vec3(-p.x, -p.y, -1.0));
}

float radicalInverseVdC(uint bits) {
    bits = (bits << 16u) | (bits >> 16u);
    bits = ((bits & 0x55555555u) << 1u) | ((bits & 0xAAAAAAAAu) >> 1u);
    bits = ((bits & 0x33333333u) << 2u) | ((bits & 0xCCCCCCCCu) >> 2u);
    bits = ((bits & 0x0F0F0F0Fu) << 4u) | ((bits & 0xF0F0F0F0u) >> 4u);
    bits = ((bits & 0x00FF00FFu) << 8u) | ((bits & 0xFF00FF00u) >> 8u);
    return float(bits) * 2.3283064365386963e-10;
}

vec2 hammersley(uint i, uint n) {
    return vec2(float(i) / float(n), radicalInverseVdC(i));
}

vec3 importanceSampleGgx(vec2 xi, vec3 n, float roughness) {
    float a = roughness * roughness;
    float phi = 2.0 * PI * xi.x;
    float cosTheta = sqrt((1.0 - xi.y) / max(1.0 + (a * a - 1.0) * xi.y, 1e-5));
    float sinTheta = sqrt(max(1.0 - cosTheta * cosTheta, 0.0));
    vec3 h = vec3(cos(phi) * sinTheta, sin(phi) * sinTheta, cosTheta);
    vec3 up = abs(n.z) < 0.999 ? vec3(0.0, 0.0, 1.0) : vec3(1.0, 0.0, 0.0);
    vec3 tangent = normalize(cross(up, n));
    vec3 bitangent = cross(n, tangent);
    return normalize(tangent * h.x + bitangent * h.y + n * h.z);
}

void main() {
    vec3 n = faceDirection(uFaceIndex, vUv);
    if (uRoughness <= 0.001) {
        fragColor = vec4(textureLod(uSourceCubemap, n, 0.0).rgb, 1.0);
        return;
    }
    vec3 v = n;
    vec3 prefiltered = vec3(0.0);
    float totalWeight = 0.0;
    float a = uRoughness * uRoughness;
    float a2 = a * a;
    float saTexel = 4.0 * PI / (6.0 * max(uSourceSize * uSourceSize, 1.0));
    for (uint i = 0u; i < SAMPLE_COUNT; i++) {
        vec2 xi = hammersley(i, SAMPLE_COUNT);
        vec3 h = importanceSampleGgx(xi, n, uRoughness);
        vec3 l = normalize(2.0 * dot(v, h) * h - v);
        float ndl = max(dot(n, l), 0.0);
        if (ndl > 0.0) {
            float ndh = max(dot(n, h), 0.0);
            float denom = ndh * ndh * (a2 - 1.0) + 1.0;
            float d = a2 / max(PI * denom * denom, 1e-5);
            float pdf = max(d * 0.25, 1e-4);
            float saSample = 1.0 / max(float(SAMPLE_COUNT) * pdf, 1e-5);
            float mipLevel = max(0.5 * log2(max(saSample / saTexel, 1.0)), 0.0);
            prefiltered += textureLod(uSourceCubemap, l, mipLevel).rgb * ndl;
            totalWeight += ndl;
        }
    }
    vec3 color = (totalWeight > 0.0) ? (prefiltered / totalWeight) : textureLod(uSourceCubemap, n, 0.0).rgb;
    fragColor = vec4(color, 1.0);
}
"""
}

/**
 * Portable OpenGL ES 3.0 amortized local reflection probe cubemap capture pass.
 *
 * - Driven by `:core` [LocalProbeCaptureScheduler] at 64x64 resolution (7 mip levels), capturing
 *   at most 1 cubemap face (`+X, -X, +Y, -Y, +Z, -Z`) per frame into a double-buffered staging
 *   cubemap.
 * - Allocates cubemap targets via [GlesOffscreenFormatPolicy] preferring `GL_R11F_G11F_B10F` with
 *   automatic `GL_RGBA8` fallback when floating-point color attachments fail FBO completeness.
 * - Invalidates the transient depth renderbuffer with `GLES30.glInvalidateFramebuffer` on TBDR
 *   GPUs after every face render and restores `GL_TEXTURE0`, `restoreFbo`, and the main viewport
 *   immediately.
 * - Generates base mipmaps with `glGenerateMipmap(GL_TEXTURE_CUBE_MAP)` after face 5 completes
 *   and runs an optional amortized 1-mip-per-frame ES 3.0 GGX prefilter pass with automatic
 *   fallback to the hardware-mipped cubemap.
 * - Maintains an LRU cache of up to 4 static probe cubemaps keyed by `localId` and safely retires
 *   evicted/replaced textures via [destroyRetired] on the GL thread after unbinding.
 */
internal class GlesLocalProbeCapturePass(
    private val isEs3: Boolean,
    private val enableGgxPrefilter: Boolean = true,
    private val gl: GlesOffscreenGlHooks = GlesOffscreenGlHooks(),
    private val prefilterRenderer: GlesCubemapGgxPrefilterRenderer? = null,
) {
    /**
     * Hook interface for the optional ES 3.0 GGX prefilter shader pass so pure-JVM tests can
     * exercise both prefilter success and mid-prefilter fallback without compiling native GLSL.
     */
    interface GlesCubemapGgxPrefilterRenderer {
        fun ensureReady(): Boolean
        fun drawFace(sourceCubemapTex: Int, faceIndex: Int, roughness: Float, sourceSize: Float)
        fun resetAfterContextLoss()
        fun destroy()
    }

    private val scheduler = LocalProbeCaptureScheduler<Int>(
        maxCachedStaticProbes = MAX_CACHED_PROBES,
        prefilterMipLevels = DEFAULT_CUBEMAP_LEVELS,
    )

    private var captureFbo = 0
    private var prefilterFbo = 0
    private var depthRb = 0
    private var depthBytesPerPixel = 0
    private var stagingCubemapTex = 0
    private var prefilterSourceTex = 0
    private var prefilterDestTex = 0
    private var prefilterProbeLocalId: Long? = null
    private var broken = false
    private var allocatedHdrRequested = false
    private var activeColorTarget: GlesColorTargetSpec =
        if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
    private var ownedPrefilterRenderer: GlesCubemapGgxPrefilterRenderer? = null

    private val faceViewMat = FloatArray(16)
    private val faceProjMat = FloatArray(16)
    private val faceViewProjMat = FloatArray(16)
    private val faceSkyViewProjMat = FloatArray(16)
    private val faceCamPos = FloatArray(3)

    /** Active local probe cubemap edge dimension (64 px). */
    val cubemapSize: Int = DEFAULT_CUBEMAP_SIZE

    /** Active local probe cubemap mip level count (7 levels: 64 -> 1). */
    val cubemapLevels: Int = DEFAULT_CUBEMAP_LEVELS

    /** True when FBO or cubemap allocation failed and local probes are disabled for this context. */
    val isBroken: Boolean get() = broken

    /** True when the allocated probe cubemap format is HDR floating-point (`GL_R11F_G11F_B10F`). */
    val isHdrColorTargetActive: Boolean get() = activeColorTarget.isHdrFloat

    /** Number of ready probe cubemaps currently retained in the LRU cache (0..4). */
    val cachedProbeCount: Int get() = scheduler.cachedCount

    /** True when any replaced or LRU-evicted probe cubemaps await deferred GL deletion. */
    val hasPendingRetired: Boolean get() = scheduler.hasPendingRetired

    /** True when any GPU FBO, depth renderbuffer, staging, or cached cubemap is allocated. */
    val hasAllocatedTargets: Boolean
        get() = captureFbo != 0 ||
            prefilterFbo != 0 ||
            depthRb != 0 ||
            stagingCubemapTex != 0 ||
            prefilterSourceTex != 0 ||
            prefilterDestTex != 0 ||
            scheduler.cachedCount > 0

    /** Exact GPU bytes currently allocated for local probe depth, staging, and cached cubemaps. */
    val allocatedTargetBytes: Long
        get() = computeAllocatedTargetBytes(
            cubemapSize = cubemapSize,
            cubemapLevels = cubemapLevels,
            cubemapCount =
            (if (stagingCubemapTex != 0) 1 else 0) +
                (if (prefilterSourceTex != 0) 1 else 0) +
                (if (prefilterDestTex != 0) 1 else 0) +
                scheduler.cachedCount,
            colorBytesPerPixel = activeColorTarget.bytesPerPixel,
            hasDepthRenderbuffer = depthRb != 0,
            depthBytesPerPixel = depthBytesPerPixel,
        )

    /** Active 90-degree cubemap face [FrustumCuller] during a `renderFaceScene` callback, or `null` otherwise. */
    var activeFaceFrustumCuller: FrustumCuller? = null
        private set

    /** Ready cached cubemap GL handle for [probeLocalId], or `0` when uncached/capturing. */
    fun readyTextureFor(probeLocalId: Long): Int = scheduler.readyTextureFor(probeLocalId) ?: 0

    /** True when [probeLocalId] already has a ready cached cubemap texture. */
    fun hasReadyTextureFor(probeLocalId: Long?): Boolean = probeLocalId != null && readyTextureFor(probeLocalId) != 0

    /**
     * Read-only probe reporting what GPU work [stepAndRender] will execute on the current frame
     * without mutating scheduler state or LRU cache access order.
     */
    fun peekPendingWork(
        probeLocalId: Long?,
        probeCenter: Vec3?,
        probe: ReflectionProbeParams?,
        structuralVersion: Long,
        moderateLoad: Boolean,
        allowCapture: Boolean,
        allowDynamicRecapture: Boolean,
    ): LocalProbeCaptureScheduler.PendingWork {
        if (!isEs3 || broken || probeLocalId == null || probeCenter == null || probe == null || probe.isMirror) {
            return LocalProbeCaptureScheduler.PendingWork.NONE
        }
        return scheduler.peekPendingWork(
            probeLocalId = probeLocalId,
            isDynamic = probe.isDynamic,
            structuralVersion = structuralVersion,
            moderateLoad = moderateLoad,
            allowCapture = allowCapture,
            allowDynamicRecapture = allowDynamicRecapture,
        )
    }

    /**
     * Read-only check indicating whether [texId] is currently a live cached probe cubemap (not
     * evicted, retired, or released), without mutating LRU access order.
     */
    fun isCachedTexture(texId: Int): Boolean = texId != 0 && scheduler.containsCachedTexture(texId)

    /**
     * Read-only predicate matching [LocalProbeCaptureScheduler.willCaptureFace] that reports
     * whether calling [stepAndRender] on the current frame will render a 3D scene face into the
     * probe staging cubemap without mutating scheduler or LRU cache state.
     */
    fun willCaptureFace(
        probeLocalId: Long?,
        probe: ReflectionProbeParams?,
        structuralVersion: Long,
        moderateLoad: Boolean,
        allowCapture: Boolean,
        allowDynamicRecapture: Boolean,
    ): Boolean {
        if (!isEs3 || broken || probe == null || probe.isMirror || probeLocalId == null) return false
        return scheduler.willCaptureFace(
            probeLocalId = probeLocalId,
            isDynamic = probe.isDynamic,
            structuralVersion = structuralVersion,
            moderateLoad = moderateLoad,
            allowCapture = allowCapture,
            allowDynamicRecapture = allowDynamicRecapture,
        )
    }

    /**
     * Advance local reflection probe capture/prefiltering by at most 1 cubemap face (during
     * capture) or 1 GGX prefilter mip level (6 faces during prefiltering) on the current frame.
     *
     * Returns the ready cubemap GL handle for [probeLocalId] (or `0` when unavailable or still
     * capturing its initial 6 faces). Callers MUST invoke [destroyRetired] AFTER rebinding away
     * from any previous probe cubemap.
     */
    fun stepAndRender(
        probeLocalId: Long?,
        probeCenter: Vec3?,
        probe: ReflectionProbeParams?,
        structuralVersion: Long,
        cameraNear: Float,
        cameraFar: Float,
        moderateLoad: Boolean,
        allowCapture: Boolean,
        allowDynamicRecapture: Boolean,
        wantHdrColorTarget: Boolean,
        restoreFbo: Int,
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
        counters: GlesFrameCounters? = null,
        renderFaceScene: (
            viewProj: FloatArray,
            skyViewProj: FloatArray,
            camPos: FloatArray,
        ) -> Unit,
    ): Int {
        if (!isEs3 || broken) return 0
        val effectiveId = if (probeCenter != null && probe != null && !probe.isMirror) probeLocalId else null
        if (!allowCapture) {
            val pendingWork = if (effectiveId != null && probe != null) {
                scheduler.peekPendingWork(
                    probeLocalId = effectiveId,
                    isDynamic = probe.isDynamic,
                    structuralVersion = structuralVersion,
                    moderateLoad = moderateLoad,
                    allowCapture = true,
                    allowDynamicRecapture = allowDynamicRecapture,
                )
            } else {
                LocalProbeCaptureScheduler.PendingWork.NONE
            }
            if (pendingWork != LocalProbeCaptureScheduler.PendingWork.NONE) {
                // Deferred by OffscreenPassBudgetArbiter: preserve in-flight capture/prefilter
                // staging and keep the currently cached ready cubemap bound without GPU work.
                return if (effectiveId != null) scheduler.readyTextureFor(effectiveId) ?: 0 else 0
            }
            // No capture/prefilter work pending: step scheduler in Idle path so dynamic cadence
            // counters still advance without issuing any GPU draw calls.
            val idleAction = scheduler.step(
                probeLocalId = effectiveId,
                isDynamic = probe?.isDynamic == true,
                structuralVersion = structuralVersion,
                moderateLoad = moderateLoad,
                allowCapture = true,
                allowDynamicRecapture = allowDynamicRecapture,
            )
            return when (idleAction) {
                is LocalProbeCaptureScheduler.StepAction.Idle -> {
                    if (scheduler.stagingProbeLocalId == null) {
                        destroyStagingCubemap()
                        abortPrefilterStaging()
                    }
                    idleAction.readyTexture ?: 0
                }

                else -> if (effectiveId != null) scheduler.readyTextureFor(effectiveId) ?: 0 else 0
            }
        }
        val action = scheduler.step(
            probeLocalId = effectiveId,
            isDynamic = probe?.isDynamic == true,
            structuralVersion = structuralVersion,
            moderateLoad = moderateLoad,
            allowCapture = allowCapture,
            allowDynamicRecapture = allowDynamicRecapture,
        )
        return when (action) {
            is LocalProbeCaptureScheduler.StepAction.Idle -> {
                if (scheduler.stagingProbeLocalId == null) {
                    destroyStagingCubemap()
                    abortPrefilterStaging()
                }
                action.readyTexture ?: 0
            }

            is LocalProbeCaptureScheduler.StepAction.CaptureFace -> {
                abortPrefilterStaging()
                val center = probeCenter ?: return action.currentReadyTexture ?: 0
                val params = probe ?: return action.currentReadyTexture ?: 0
                if (!ensureCaptureResources(wantHdrColorTarget, restoreFbo)) {
                    releaseTargets()
                    broken = true
                    gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
                    gl.glViewport(
                        restoreViewportX,
                        restoreViewportY,
                        restoreWidth.coerceAtLeast(1),
                        restoreHeight.coerceAtLeast(1),
                    )
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return 0
                }
                if (action.isFirstFace || stagingCubemapTex == 0) {
                    destroyStagingCubemap()
                    stagingCubemapTex = allocateCubemap(activeColorTarget)
                }
                val cubemap = stagingCubemapTex
                if (cubemap == 0) {
                    releaseTargets()
                    broken = true
                    gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
                    gl.glViewport(
                        restoreViewportX,
                        restoreViewportY,
                        restoreWidth.coerceAtLeast(1),
                        restoreHeight.coerceAtLeast(1),
                    )
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return 0
                }

                val faceTarget = GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + action.faceIndex
                gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, captureFbo)
                gl.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_COLOR_ATTACHMENT0,
                    faceTarget,
                    cubemap,
                    0,
                )
                gl.glViewport(0, 0, cubemapSize, cubemapSize)

                val near = max(params.clipDistance, cameraNear).coerceAtLeast(MIN_CAPTURE_NEAR)
                val far = max(cameraFar, near + 1f)
                buildFaceMatrices(
                    center = center,
                    faceIndex = action.faceIndex,
                    near = near,
                    far = far,
                    outView = faceViewMat,
                    outProj = faceProjMat,
                    outViewProj = faceViewProjMat,
                    outSkyViewProj = faceSkyViewProjMat,
                )
                faceCamPos[0] = center.x
                faceCamPos[1] = center.y
                faceCamPos[2] = center.z

                activeFaceFrustumCuller = buildFaceFrustumCuller(
                    center = center,
                    faceIndex = action.faceIndex,
                    near = near,
                    far = far,
                )
                try {
                    renderFaceScene(faceViewProjMat, faceSkyViewProjMat, faceCamPos)
                } finally {
                    activeFaceFrustumCuller = null
                }

                gl.glInvalidateFramebuffer(
                    GLES20.GL_FRAMEBUFFER,
                    GlesFramebufferInvalidationPolicy.scenePreBlitAttachments(isEs3 = true),
                )
                gl.glFramebufferTexture2D(
                    GLES20.GL_FRAMEBUFFER,
                    GLES20.GL_COLOR_ATTACHMENT0,
                    faceTarget,
                    0,
                    0,
                )
                gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
                gl.glViewport(
                    restoreViewportX,
                    restoreViewportY,
                    restoreWidth.coerceAtLeast(1),
                    restoreHeight.coerceAtLeast(1),
                )

                val isLastFace = action.faceIndex == LocalProbeCaptureScheduler.FACE_COUNT - 1
                if (isLastFace) {
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    gl.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, cubemap)
                    gl.glGenerateMipmap(GLES20.GL_TEXTURE_CUBE_MAP)
                    gl.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
                    stagingCubemapTex = 0

                    if (beginPrefilterStaging(action.probeLocalId, cubemap, restoreFbo)) {
                        val _ = scheduler.onFaceRendered(
                            probeLocalId = action.probeLocalId,
                            faceIndex = action.faceIndex,
                            promotedTexture = null,
                        )
                        gl.glActiveTexture(GLES20.GL_TEXTURE0)
                        return action.currentReadyTexture ?: 0
                    }
                    // Fallback: GGX prefilter unavailable -> promote hardware-mipped cubemap directly.
                    val _ = scheduler.onFaceRendered(
                        probeLocalId = action.probeLocalId,
                        faceIndex = action.faceIndex,
                        promotedTexture = cubemap,
                    )
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return scheduler.readyTextureFor(action.probeLocalId) ?: 0
                } else {
                    val _ = scheduler.onFaceRendered(
                        probeLocalId = action.probeLocalId,
                        faceIndex = action.faceIndex,
                        promotedTexture = null,
                    )
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return action.currentReadyTexture ?: 0
                }
            }

            is LocalProbeCaptureScheduler.StepAction.PrefilterMip -> {
                if (prefilterProbeLocalId != action.probeLocalId || prefilterSourceTex == 0 || prefilterDestTex == 0) {
                    abortPrefilterStaging()
                    return action.currentReadyTexture ?: 0
                }
                val ok = renderPrefilterMipLevel(
                    sourceTex = prefilterSourceTex,
                    destTex = prefilterDestTex,
                    mipLevel = action.mipLevel,
                    restoreFbo = restoreFbo,
                    restoreViewportX = restoreViewportX,
                    restoreViewportY = restoreViewportY,
                    restoreWidth = restoreWidth,
                    restoreHeight = restoreHeight,
                    counters = counters,
                )
                if (!ok) {
                    val fallbackSource = prefilterSourceTex
                    val failedDest = prefilterDestTex
                    prefilterSourceTex = 0
                    prefilterDestTex = 0
                    prefilterProbeLocalId = null
                    if (failedDest != 0) {
                        gl.glDeleteTextures(1, intArrayOf(failedDest), 0)
                    }
                    val _ = scheduler.onPrefilterFallback(action.probeLocalId, fallbackSource)
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return scheduler.readyTextureFor(action.probeLocalId) ?: 0
                }
                if (action.isLastMip) {
                    val sourceToDelete = prefilterSourceTex
                    val promoted = prefilterDestTex
                    prefilterSourceTex = 0
                    prefilterDestTex = 0
                    prefilterProbeLocalId = null
                    if (sourceToDelete != 0 && sourceToDelete != promoted) {
                        gl.glDeleteTextures(1, intArrayOf(sourceToDelete), 0)
                    }
                    val _ = scheduler.onPrefilterMipRendered(
                        probeLocalId = action.probeLocalId,
                        mipLevel = action.mipLevel,
                        promotedTexture = promoted,
                    )
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return scheduler.readyTextureFor(action.probeLocalId) ?: 0
                } else {
                    val _ = scheduler.onPrefilterMipRendered(
                        probeLocalId = action.probeLocalId,
                        mipLevel = action.mipLevel,
                        promotedTexture = null,
                    )
                    gl.glActiveTexture(GLES20.GL_TEXTURE0)
                    return action.currentReadyTexture ?: 0
                }
            }
        }
    }

    /**
     * Delete any replaced or LRU-evicted probe cubemap textures on the GL thread. Call ONLY AFTER
     * lit programs have switched away from retired textures.
     */
    fun destroyRetired() {
        val retired = scheduler.drainRetired()
        if (retired.isEmpty()) return
        val ids = IntArray(retired.size) { retired[it] }
        gl.glDeleteTextures(ids.size, ids, 0)
    }

    /**
     * Immediately evict all cached probe cubemaps and abort any in-flight staging or prefiltering
     * on the GL thread while keeping allocated capture/prefilter FBOs intact. Used on RLVa visual
     * epoch changes so stale pre-restriction reflections are never served during amortized recapture.
     */
    fun invalidateCachedProbes() {
        destroyStagingCubemap()
        abortPrefilterStaging()
        val evicted = scheduler.clearAll()
        if (evicted.isNotEmpty()) {
            val ids = IntArray(evicted.size) { evicted[it] }
            gl.glDeleteTextures(ids.size, ids, 0)
        }
    }

    /**
     * Release all FBO, depth renderbuffer, staging, prefilter, and cached cubemap resources while
     * the EGL context is current. Safe to call repeatedly or when unallocated.
     */
    fun releaseTargets() {
        destroyStagingCubemap()
        abortPrefilterStaging()
        val cached = scheduler.clearAll()
        if (cached.isNotEmpty()) {
            val ids = IntArray(cached.size) { cached[it] }
            gl.glDeleteTextures(ids.size, ids, 0)
        }
        if (captureFbo != 0) {
            gl.glDeleteFramebuffers(1, intArrayOf(captureFbo), 0)
            captureFbo = 0
        }
        if (prefilterFbo != 0) {
            gl.glDeleteFramebuffers(1, intArrayOf(prefilterFbo), 0)
            prefilterFbo = 0
        }
        if (depthRb != 0) {
            gl.glDeleteRenderbuffers(1, intArrayOf(depthRb), 0)
            depthRb = 0
        }
        depthBytesPerPixel = 0
        allocatedHdrRequested = false
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
    }

    /**
     * Drop all cached GL handles after `EGL_CONTEXT_LOST` without issuing `glDelete*` calls
     * against an invalidated context.
     */
    fun resetAfterContextLoss() {
        val _ = scheduler.clearAll()
        captureFbo = 0
        prefilterFbo = 0
        depthRb = 0
        depthBytesPerPixel = 0
        stagingCubemapTex = 0
        prefilterSourceTex = 0
        prefilterDestTex = 0
        prefilterProbeLocalId = null
        broken = false
        allocatedHdrRequested = false
        activeColorTarget =
            if (isEs3) GlesOffscreenFormatPolicy.SPEC_RGBA8 else GlesOffscreenFormatPolicy.SPEC_RGBA_ES2
        prefilterRenderer?.resetAfterContextLoss()
        ownedPrefilterRenderer?.resetAfterContextLoss()
    }

    /** Destroy all GPU resources and the optional GGX prefilter program on an active GL context. */
    fun destroy() {
        releaseTargets()
        prefilterRenderer?.destroy()
        ownedPrefilterRenderer?.destroy()
        ownedPrefilterRenderer = null
    }

    private fun destroyStagingCubemap() {
        if (stagingCubemapTex != 0) {
            gl.glDeleteTextures(1, intArrayOf(stagingCubemapTex), 0)
            stagingCubemapTex = 0
        }
    }

    private fun abortPrefilterStaging() {
        if (prefilterSourceTex != 0) {
            gl.glDeleteTextures(1, intArrayOf(prefilterSourceTex), 0)
            prefilterSourceTex = 0
        }
        if (prefilterDestTex != 0) {
            gl.glDeleteTextures(1, intArrayOf(prefilterDestTex), 0)
            prefilterDestTex = 0
        }
        prefilterProbeLocalId = null
    }

    private fun ensureCaptureResources(
        wantHdrColorTarget: Boolean,
        restoreFbo: Int,
    ): Boolean {
        if (captureFbo != 0 && depthRb != 0 && allocatedHdrRequested == wantHdrColorTarget) {
            return true
        }
        if (captureFbo != 0 || depthRb != 0) {
            releaseTargets()
        }
        val fbos = IntArray(1)
        gl.glGenFramebuffers(1, fbos, 0)
        captureFbo = fbos[0]
        if (captureFbo == 0) return false

        val rbs = IntArray(1)
        gl.glGenRenderbuffers(1, rbs, 0)
        depthRb = rbs[0]
        if (depthRb == 0) return false

        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, captureFbo)
        var chosenSpec: GlesColorTargetSpec? = null
        var chosenDepthFormat: Int? = null
        for (spec in probeColorTargetCandidates(isEs3 = true, requireHdr = wantHdrColorTarget)) {
            val probeTex = allocateCubemap(spec)
            if (probeTex == 0) continue
            gl.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
                probeTex,
                0,
            )
            val depthFmt = gl.selectDepthRenderbufferFormat(
                depthRb = depthRb,
                width = cubemapSize,
                height = cubemapSize,
            )
            gl.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
                0,
                0,
            )
            if (depthFmt != null) {
                chosenSpec = spec
                chosenDepthFormat = depthFmt
                stagingCubemapTex = probeTex
                break
            }
            gl.glDeleteTextures(1, intArrayOf(probeTex), 0)
        }
        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        if (chosenSpec == null || chosenDepthFormat == null) {
            return false
        }
        activeColorTarget = chosenSpec
        depthBytesPerPixel = GlesOffscreenFormatPolicy.depthBytesPerPixel(chosenDepthFormat)
        allocatedHdrRequested = wantHdrColorTarget
        return true
    }

    private fun allocateCubemap(spec: GlesColorTargetSpec): Int {
        val ids = IntArray(1)
        gl.glGenTextures(1, ids, 0)
        val tex = ids[0]
        if (tex == 0) return 0

        gl.glActiveTexture(GLES20.GL_TEXTURE0)
        gl.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, tex)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR_MIPMAP_LINEAR)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_WRAP_R, GLES20.GL_CLAMP_TO_EDGE)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_BASE_LEVEL, 0)
        gl.glTexParameteri(GLES20.GL_TEXTURE_CUBE_MAP, GLES30.GL_TEXTURE_MAX_LEVEL, cubemapLevels - 1)

        if (!gl.drainGlErrors()) {
            gl.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
            gl.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        for (level in 0 until cubemapLevels) {
            val edge = (cubemapSize shr level).coerceAtLeast(1)
            for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
                gl.glTexImage2D(
                    GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face,
                    level,
                    spec.internalFormat,
                    edge,
                    edge,
                    0,
                    spec.format,
                    spec.type,
                    null,
                )
            }
        }
        val failed = gl.glGetError() != GLES20.GL_NO_ERROR
        gl.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
        if (failed) {
            gl.glDeleteTextures(1, intArrayOf(tex), 0)
            return 0
        }
        return tex
    }

    private fun resolvePrefilterRenderer(): GlesCubemapGgxPrefilterRenderer? {
        if (!enableGgxPrefilter) return null
        prefilterRenderer?.let { return it }
        return ownedPrefilterRenderer ?: DefaultGlesGgxPrefilterRenderer().also { ownedPrefilterRenderer = it }
    }

    private fun beginPrefilterStaging(
        probeLocalId: Long,
        sourceCubemap: Int,
        restoreFbo: Int,
    ): Boolean {
        val renderer = resolvePrefilterRenderer() ?: return false
        if (!renderer.ensureReady()) return false
        if (prefilterFbo == 0) {
            val fbos = IntArray(1)
            gl.glGenFramebuffers(1, fbos, 0)
            prefilterFbo = fbos[0]
            if (prefilterFbo == 0) return false
        }
        val dest = allocateCubemap(activeColorTarget)
        if (dest == 0) return false

        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prefilterFbo)
        gl.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
            dest,
            0,
        )
        val complete = gl.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) == GLES20.GL_FRAMEBUFFER_COMPLETE
        gl.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
            0,
            0,
        )
        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        if (!complete) {
            gl.glDeleteTextures(1, intArrayOf(dest), 0)
            return false
        }
        prefilterSourceTex = sourceCubemap
        prefilterDestTex = dest
        prefilterProbeLocalId = probeLocalId
        return true
    }

    private fun renderPrefilterMipLevel(
        sourceTex: Int,
        destTex: Int,
        mipLevel: Int,
        restoreFbo: Int,
        restoreViewportX: Int,
        restoreViewportY: Int,
        restoreWidth: Int,
        restoreHeight: Int,
        counters: GlesFrameCounters? = null,
    ): Boolean {
        val renderer = resolvePrefilterRenderer() ?: return false
        if (prefilterFbo == 0 || !renderer.ensureReady()) return false
        val edge = (cubemapSize shr mipLevel).coerceAtLeast(1)
        val roughness = mipLevel.toFloat() / (cubemapLevels - 1).coerceAtLeast(1).toFloat()

        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, prefilterFbo)
        gl.glViewport(0, 0, edge, edge)
        var ok = true
        for (face in 0 until LocalProbeCaptureScheduler.FACE_COUNT) {
            val target = GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X + face
            gl.glFramebufferTexture2D(
                GLES20.GL_FRAMEBUFFER,
                GLES20.GL_COLOR_ATTACHMENT0,
                target,
                destTex,
                mipLevel,
            )
            if (gl.glCheckFramebufferStatus(GLES20.GL_FRAMEBUFFER) != GLES20.GL_FRAMEBUFFER_COMPLETE) {
                ok = false
                break
            }
            renderer.drawFace(
                sourceCubemapTex = sourceTex,
                faceIndex = face,
                roughness = roughness,
                sourceSize = cubemapSize.toFloat(),
            )
            counters?.recordTriangles(1)
        }
        gl.glFramebufferTexture2D(
            GLES20.GL_FRAMEBUFFER,
            GLES20.GL_COLOR_ATTACHMENT0,
            GLES20.GL_TEXTURE_CUBE_MAP_POSITIVE_X,
            0,
            0,
        )
        gl.glBindFramebuffer(GLES20.GL_FRAMEBUFFER, restoreFbo)
        gl.glViewport(
            restoreViewportX,
            restoreViewportY,
            restoreWidth.coerceAtLeast(1),
            restoreHeight.coerceAtLeast(1),
        )
        gl.glActiveTexture(GLES20.GL_TEXTURE0)
        return ok
    }

    private class DefaultGlesGgxPrefilterRenderer : GlesCubemapGgxPrefilterRenderer {
        private var programHandle = 0
        private var vaoHandle = 0
        private var uSourceLoc = -1
        private var uFaceIndexLoc = -1
        private var uRoughnessLoc = -1
        private var uSourceSizeLoc = -1
        private var failed = false

        override fun ensureReady(): Boolean {
            if (failed) return false
            if (programHandle != 0) return true
            val vs = compileShader(GLES20.GL_VERTEX_SHADER, GlesLocalProbeGgxPrefilterShaders.VERTEX_SHADER)
            if (vs == 0) {
                failed = true
                return false
            }
            val fs = compileShader(GLES20.GL_FRAGMENT_SHADER, GlesLocalProbeGgxPrefilterShaders.FRAGMENT_SHADER)
            if (fs == 0) {
                GLES20.glDeleteShader(vs)
                failed = true
                return false
            }
            val prog = GLES20.glCreateProgram()
            if (prog == 0) {
                GLES20.glDeleteShader(vs)
                GLES20.glDeleteShader(fs)
                failed = true
                return false
            }
            GLES20.glAttachShader(prog, vs)
            GLES20.glAttachShader(prog, fs)
            GLES20.glLinkProgram(prog)
            GLES20.glDeleteShader(vs)
            GLES20.glDeleteShader(fs)
            val status = IntArray(1)
            GLES20.glGetProgramiv(prog, GLES20.GL_LINK_STATUS, status, 0)
            if (status[0] == 0) {
                GLES20.glDeleteProgram(prog)
                failed = true
                return false
            }
            val vaos = IntArray(1)
            GLES30.glGenVertexArrays(1, vaos, 0)
            vaoHandle = vaos[0]
            programHandle = prog
            uSourceLoc = GLES20.glGetUniformLocation(prog, "uSourceCubemap")
            uFaceIndexLoc = GLES20.glGetUniformLocation(prog, "uFaceIndex")
            uRoughnessLoc = GLES20.glGetUniformLocation(prog, "uRoughness")
            uSourceSizeLoc = GLES20.glGetUniformLocation(prog, "uSourceSize")
            return true
        }

        override fun drawFace(sourceCubemapTex: Int, faceIndex: Int, roughness: Float, sourceSize: Float) {
            if (programHandle == 0) return
            GLES20.glDisable(GLES20.GL_DEPTH_TEST)
            GLES20.glDisable(GLES20.GL_BLEND)
            GLES20.glDisable(GLES20.GL_CULL_FACE)
            GLES20.glUseProgram(programHandle)
            GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, sourceCubemapTex)
            if (uSourceLoc >= 0) GLES20.glUniform1i(uSourceLoc, 0)
            if (uFaceIndexLoc >= 0) GLES20.glUniform1i(uFaceIndexLoc, faceIndex)
            if (uRoughnessLoc >= 0) GLES20.glUniform1f(uRoughnessLoc, roughness)
            if (uSourceSizeLoc >= 0) GLES20.glUniform1f(uSourceSizeLoc, sourceSize)
            if (vaoHandle != 0) GLES30.glBindVertexArray(vaoHandle)
            GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, 3)
            if (vaoHandle != 0) GLES30.glBindVertexArray(0)
            GLES20.glBindTexture(GLES20.GL_TEXTURE_CUBE_MAP, 0)
        }

        override fun resetAfterContextLoss() {
            programHandle = 0
            vaoHandle = 0
            uSourceLoc = -1
            uFaceIndexLoc = -1
            uRoughnessLoc = -1
            uSourceSizeLoc = -1
            failed = false
        }

        override fun destroy() {
            if (programHandle != 0) {
                GLES20.glDeleteProgram(programHandle)
                programHandle = 0
            }
            if (vaoHandle != 0) {
                GLES30.glDeleteVertexArrays(1, intArrayOf(vaoHandle), 0)
                vaoHandle = 0
            }
            uSourceLoc = -1
            uFaceIndexLoc = -1
            uRoughnessLoc = -1
            uSourceSizeLoc = -1
            failed = false
        }

        private fun compileShader(type: Int, source: String): Int {
            val shader = GLES20.glCreateShader(type)
            if (shader == 0) return 0
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            val status = IntArray(1)
            GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
            if (status[0] == 0) {
                GLES20.glDeleteShader(shader)
                return 0
            }
            return shader
        }
    }

    companion object {
        /** Default local probe cubemap face size (64x64). */
        const val DEFAULT_CUBEMAP_SIZE: Int = 64

        /** Default mipmap level count for a 64x64 cubemap (64, 32, 16, 8, 4, 2, 1). */
        const val DEFAULT_CUBEMAP_LEVELS: Int = 7

        /** Maximum cached static probe cubemaps retained in LRU order. */
        const val MAX_CACHED_PROBES: Int = LocalProbeCaptureScheduler.MAX_CACHED_STATIC_PROBES

        /** Minimum near clip plane distance (meters) for probe face capture. */
        const val MIN_CAPTURE_NEAR: Float = 0.05f

        /**
         * Ordered color format candidates for local probe cubemaps: prefers compact HDR
         * `GL_R11F_G11F_B10F` (4 bytes/texel) with automatic `GL_RGBA8` fallback on ES 3.0.
         * Returns empty on ES 2.0 so zero offscreen GPU resources are allocated.
         */
        fun probeColorTargetCandidates(
            isEs3: Boolean,
            requireHdr: Boolean = true,
        ): List<GlesColorTargetSpec> = when {
            !isEs3 -> emptyList()

            requireHdr -> listOf(
                GlesOffscreenFormatPolicy.SPEC_R11F_G11F_B10F,
                GlesOffscreenFormatPolicy.SPEC_RGBA8,
            )

            else -> listOf(GlesOffscreenFormatPolicy.SPEC_RGBA8)
        }

        /**
         * Pure-Kotlin gate deciding whether ES 3.0 local reflection probe capture may execute.
         * Matches [GlesWaterPlanarReflectionPass.shouldRenderPlanarReflection] power/tier/mode
         * guardrails so zero offscreen GPU resources allocate on ES 2.0, software renderers,
         * Battery Saver, GPU overload, constrained tier, PiP, stereo, or 360 cubemap capture.
         */
        fun shouldRunLocalProbeCapture(
            isEs3: Boolean,
            fboBroken: Boolean,
            optionalPostAllowed: Boolean,
            dynamicSkyIbl: Boolean,
            pictureInPictureMode: Boolean,
            stereoPreviewEnabled: Boolean,
            cubemapOverrideActive: Boolean,
            isolatedLocalId: Long?,
            deviceTier: DeviceTier = DeviceTier.STANDARD,
            allowLocalProbeCaptureBudget: Boolean = true,
        ): Boolean = isEs3 &&
            !fboBroken &&
            optionalPostAllowed &&
            dynamicSkyIbl &&
            !pictureInPictureMode &&
            !stereoPreviewEnabled &&
            !cubemapOverrideActive &&
            isolatedLocalId == null &&
            deviceTier != DeviceTier.CONSTRAINED &&
            allowLocalProbeCaptureBudget

        /**
         * Compute exact GPU bytes allocated for [cubemapCount] cubemaps across [cubemapLevels]
         * mip levels plus optional shared depth renderbuffer.
         */
        fun computeAllocatedTargetBytes(
            cubemapSize: Int,
            cubemapLevels: Int,
            cubemapCount: Int,
            colorBytesPerPixel: Int,
            hasDepthRenderbuffer: Boolean,
            depthBytesPerPixel: Int,
        ): Long {
            if (cubemapSize <= 0) return 0L
            var total = 0L
            if (cubemapCount > 0 && colorBytesPerPixel > 0 && cubemapLevels > 0) {
                var oneFaceTexels = 0L
                for (level in 0 until cubemapLevels) {
                    val edge = (cubemapSize shr level).coerceAtLeast(1).toLong()
                    oneFaceTexels += edge * edge
                }
                total += oneFaceTexels * LocalProbeCaptureScheduler.FACE_COUNT.toLong() *
                    colorBytesPerPixel.toLong() * cubemapCount.toLong()
            }
            if (hasDepthRenderbuffer && depthBytesPerPixel > 0) {
                total += cubemapSize.toLong() * cubemapSize.toLong() * depthBytesPerPixel.toLong()
            }
            return total
        }

        /**
         * Build column-major 4x4 right-handed view, 90-degree perspective projection, `viewProj`,
         * and rotation-only `skyViewProj` matrices for OpenGL cubemap face [faceIndex] (`0..5`:
         * `+X, -X, +Y, -Y, +Z, -Z`) centered at [center].
         */
        fun buildFaceMatrices(
            center: Vec3,
            faceIndex: Int,
            near: Float,
            far: Float,
            outView: FloatArray,
            outProj: FloatArray,
            outViewProj: FloatArray,
            outSkyViewProj: FloatArray,
        ) {
            val safeNear = near.coerceAtLeast(MIN_CAPTURE_NEAR)
            val safeFar = max(far, safeNear + 1f)
            val projD = PlanarMirrorMath.buildPerspectiveProjectionMatrix(
                fovYDegrees = 90.0,
                aspect = 1.0,
                near = safeNear.toDouble(),
                far = safeFar.toDouble(),
            )
            for (i in 0 until 16) {
                outProj[i] = projD[i].toFloat()
            }

            // OpenGL cubemap face look directions and up vectors (+X, -X, +Y, -Y, +Z, -Z).
            val (fwd, up) = faceLookAndUp(faceIndex)

            buildLookAtMatrix(
                eyeX = center.x,
                eyeY = center.y,
                eyeZ = center.z,
                targetX = center.x + fwd.x,
                targetY = center.y + fwd.y,
                targetZ = center.z + fwd.z,
                upX = up.x,
                upY = up.y,
                upZ = up.z,
                out = outView,
            )
            GlesWaterPlanarReflectionPass.multiplyMat4(outProj, outView, outViewProj)

            // Rotation-only sky view matrix shares orientation with outView and zeroes translation.
            val skyView = outView.copyOf()
            skyView[12] = 0f
            skyView[13] = 0f
            skyView[14] = 0f
            GlesWaterPlanarReflectionPass.multiplyMat4(outProj, skyView, outSkyViewProj)
        }

        /**
         * Construct a 90-degree perspective [FrustumCuller] matching [buildFaceMatrices] for
         * OpenGL cubemap face [faceIndex] (`0..5`: `+X, -X, +Y, -Y, +Z, -Z`) centered at [center].
         */
        fun buildFaceFrustumCuller(
            center: Vec3,
            faceIndex: Int,
            near: Float,
            far: Float,
        ): FrustumCuller {
            val safeNear = near.coerceAtLeast(MIN_CAPTURE_NEAR)
            val safeFar = max(far, safeNear + 1f)
            val (fwd, up) = faceLookAndUp(faceIndex)
            return FrustumCuller.fromCamera(
                pose = CameraPose(
                    eye = center,
                    center = Vec3(center.x + fwd.x, center.y + fwd.y, center.z + fwd.z),
                    up = up,
                    fovYDegrees = 90f,
                ),
                aspect = 1f,
                near = safeNear,
                far = safeFar,
            )
        }

        private fun faceLookAndUp(faceIndex: Int): Pair<Vec3, Vec3> = when (faceIndex) {
            0 -> FACE_POS_X
            1 -> FACE_NEG_X
            2 -> FACE_POS_Y
            3 -> FACE_NEG_Y
            4 -> FACE_POS_Z
            else -> FACE_NEG_Z
        }

        private val FACE_POS_X = Vec3(1f, 0f, 0f) to Vec3(0f, -1f, 0f)
        private val FACE_NEG_X = Vec3(-1f, 0f, 0f) to Vec3(0f, -1f, 0f)
        private val FACE_POS_Y = Vec3(0f, 1f, 0f) to Vec3(0f, 0f, 1f)
        private val FACE_NEG_Y = Vec3(0f, -1f, 0f) to Vec3(0f, 0f, -1f)
        private val FACE_POS_Z = Vec3(0f, 0f, 1f) to Vec3(0f, -1f, 0f)
        private val FACE_NEG_Z = Vec3(0f, 0f, -1f) to Vec3(0f, -1f, 0f)

        /** Pure-Kotlin right-handed column-major OpenGL `lookAt` matrix builder. */
        internal fun buildLookAtMatrix(
            eyeX: Float,
            eyeY: Float,
            eyeZ: Float,
            targetX: Float,
            targetY: Float,
            targetZ: Float,
            upX: Float,
            upY: Float,
            upZ: Float,
            out: FloatArray,
        ) {
            var fx = targetX - eyeX
            var fy = targetY - eyeY
            var fz = targetZ - eyeZ
            val fLen = sqrt(fx * fx + fy * fy + fz * fz).coerceAtLeast(1e-6f)
            fx /= fLen
            fy /= fLen
            fz /= fLen

            var sx = fy * upZ - fz * upY
            var sy = fz * upX - fx * upZ
            var sz = fx * upY - fy * upX
            val sLen = sqrt(sx * sx + sy * sy + sz * sz).coerceAtLeast(1e-6f)
            sx /= sLen
            sy /= sLen
            sz /= sLen

            val ux = sy * fz - sz * fy
            val uy = sz * fx - sx * fz
            val uz = sx * fy - sy * fx

            out[0] = sx
            out[1] = ux
            out[2] = -fx
            out[3] = 0f

            out[4] = sy
            out[5] = uy
            out[6] = -fy
            out[7] = 0f

            out[8] = sz
            out[9] = uz
            out[10] = -fz
            out[11] = 0f

            out[12] = -(sx * eyeX + sy * eyeY + sz * eyeZ)
            out[13] = -(ux * eyeX + uy * eyeY + uz * eyeZ)
            out[14] = fx * eyeX + fy * eyeY + fz * eyeZ
            out[15] = 1f
        }
    }
}
