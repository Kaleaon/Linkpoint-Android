package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.FilamentRenderPolicy
import app.linkpoint.core.scene.PlanarMirrorMath
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Camera
import com.google.android.filament.Engine
import com.google.android.filament.EntityManager
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.View
import kotlin.math.max

/**
 * Shared internal offscreen planar reflection pass delegate for [PlanarMirrorPass] and
 * [WaterPlanarReflectionPass].
 *
 * Manages the dedicated Filament [Camera], [View], [OffscreenRenderTarget2D], reusable matrix
 * scratch buffers, calibrated 1.0 exposure baseline, oblique near-plane projection with standard
 * perspective fallback, optional hardware mipmap generation, and clean resource teardown.
 *
 * Callers MUST unbind [texture] from all live material instances before calling [renderPlane],
 * [resize], or [releaseTarget].
 */
internal class OffscreenPlanarReflectionPass(
    private val engine: Engine,
    scene: Scene,
    textureDestroyer: FilamentTextureDestroyer? = null,
    private val gpuMipmapsSupported: Boolean = true,
    renderWaterLayer: Boolean,
    shadowType: View.ShadowType? = null,
) {
    private val cameraEntity: Int = EntityManager.get().create()
    private val camera: Camera = engine.createCamera(cameraEntity)
    private val view: View = engine.createView()
    private val target = OffscreenRenderTarget2D(
        engine = engine,
        view = view,
        textureDestroyer = textureDestroyer,
        mipmapped = gpuMipmapsSupported,
    )
    private val standardProjMatrixBuf = DoubleArray(16)
    private val obliqueProjMatrixBuf = DoubleArray(16)
    private val projMatrixBuf = DoubleArray(16)
    private val viewMatrixBuf = DoubleArray(16)
    private val reflectionMatrixBuf = FloatArray(16)
    private var shadowingEnabled: Boolean = false

    /** Sampleable offscreen linear reflection texture, or `null` before first [renderPlane]. */
    val texture: Texture? get() = target.texture

    /** True once an offscreen target is currently allocated. */
    val isReady: Boolean get() = target.isReady

    /** True once [resize] has recorded a valid positive viewport dimension. */
    val hasViewportSize: Boolean get() = target.hasViewportSize

    /** Maximum valid `textureLod` mip index for [texture] (`0f` on single-level fallback). */
    val maxLod: Float get() = target.maxLod

    /** True when [texture] has a hardware-generated mipmap chain (`mipLevels > 1`). */
    val isMipmapped: Boolean get() = target.isMipmapped

    /** True when PCF directional shadowing is currently enabled on the offscreen [View]. */
    val isShadowingEnabled: Boolean get() = shadowingEnabled

    init {
        view.scene = scene
        view.camera = camera
        // Keep the reflected capture camera fixed at Filament's calibrated 1.0 exposure baseline
        // so the offscreen reflection map stores scene-referred linear radiance; materials apply
        // the main camera exposure once when compositing.
        camera.setExposure(
            FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE_FSTOP,
            FilamentRenderPolicy.BASELINE_CAMERA_SHUTTER_SPEED_SECONDS,
            FilamentRenderPolicy.BASELINE_CAMERA_SENSITIVITY_ISO,
        )
        // Render default world geometry, non-shadow-casting effects/sky, and mouselook-hidden self
        // geometry, optionally including WATER_LAYER (enabled for mirrors, disabled for water
        // self-reflection), while always excluding MIRROR_LAYER (prevent mirror feedback loops) and
        // SCREEN_OVERLAY_LAYER (keep mono screen-space overlays out of reflections).
        view.setLayerEnabled(WaterRenderLayers.WATER_LAYER, renderWaterLayer)
        view.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
        view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.MOUSELOOK_SELF_HIDDEN_LAYER, true)
        view.isPostProcessingEnabled = false
        if (shadowType != null) {
            view.shadowType = shadowType
        }
        view.isShadowingEnabled = false
        view.isScreenSpaceRefractionEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
    }

    /**
     * Enable or disable PCF directional shadowing on the offscreen reflection [View].
     * Always pins [View.ShadowType.PCF] so secondary passes never pay VSM or PCSS blur overhead.
     * Returns `true` when the shadowing state changed.
     */
    fun setShadowingEnabled(enabled: Boolean): Boolean {
        if (shadowingEnabled == enabled) return false
        shadowingEnabled = enabled
        view.shadowType = View.ShadowType.PCF
        view.isShadowingEnabled = enabled
        return true
    }

    /**
     * Record the half-resolution (capped at 512 px) target size without allocating GPU textures.
     */
    fun resize(viewportWidth: Int, viewportHeight: Int) {
        val (w, h) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
        target.setRequestedSize(w, h)
    }

    /**
     * Render the reflected scene from [mainCameraPose] across the plane defined by [planePoint]
     * and [planeNormal] and return the column-major `projection * view` matrix (`FloatArray(16)`),
     * or `null` if target allocation failed.
     */
    fun renderPlane(
        renderer: Renderer,
        mainCameraPose: CameraPose,
        fovYDegrees: Double,
        aspect: Double,
        planePoint: Vec3,
        planeNormal: Vec3,
        effectiveNear: Float,
        cameraFar: Float,
    ): FloatArray? {
        if (!target.ensureTarget()) return null
        val reflected = PlanarMirrorMath.reflectCameraPose(
            cameraPose = mainCameraPose,
            planePoint = planePoint,
            planeNormal = planeNormal,
        )
        val clampedFov = fovYDegrees.coerceIn(10.0, 150.0)
        val clampedAspect = aspect.coerceIn(0.2, 5.0)
        val near = effectiveNear.coerceAtLeast(MIN_REFLECTION_NEAR)
        val far = max(cameraFar, near + 1f)
        val standardProj = PlanarMirrorMath.buildPerspectiveProjectionMatrix(
            fovYDegrees = clampedFov,
            aspect = clampedAspect,
            near = near.toDouble(),
            far = far.toDouble(),
            out = standardProjMatrixBuf,
        )
        val obliqueProj = PlanarMirrorMath.buildObliqueProjectionMatrix(
            reflectedPose = reflected,
            planePoint = planePoint,
            planeNormal = planeNormal,
            standardProjection = standardProj,
            out = obliqueProjMatrixBuf,
        )
        if (obliqueProj != null) {
            camera.setCustomProjection(
                obliqueProj,
                standardProj,
                near.toDouble(),
                far.toDouble(),
            )
        } else {
            camera.setProjection(
                clampedFov,
                clampedAspect,
                near.toDouble(),
                far.toDouble(),
                Camera.Fov.VERTICAL,
            )
        }
        camera.lookAt(
            reflected.eye.x.toDouble(),
            reflected.eye.y.toDouble(),
            reflected.eye.z.toDouble(),
            reflected.center.x.toDouble(),
            reflected.center.y.toDouble(),
            reflected.center.z.toDouble(),
            reflected.up.x.toDouble(),
            reflected.up.y.toDouble(),
            reflected.up.z.toDouble(),
        )
        renderer.render(view)
        if (gpuMipmapsSupported && target.isMipmapped) {
            target.texture?.generateMipmaps(engine)
        }
        val proj = camera.getProjectionMatrix(projMatrixBuf)
        val viewMat = camera.getViewMatrix(viewMatrixBuf)
        return ProjectorShadowPass.multiplyMatrices4x4(proj, viewMat, reflectionMatrixBuf)
    }

    /**
     * Release the offscreen color, depth, and render-target handles while preserving recorded
     * viewport dimensions for lazy reallocation.
     */
    fun releaseTarget() {
        target.destroyTarget()
    }

    /**
     * Destroy the render target, textures, view, and camera. Call AFTER [Materials.destroy] so no
     * live `MaterialInstance` still references [texture].
     */
    fun destroy() {
        target.destroyTarget()
        engine.destroyView(view)
        engine.destroyCameraComponent(cameraEntity)
        EntityManager.get().destroy(cameraEntity)
    }

    companion object {
        private const val MIN_REFLECTION_NEAR: Float = 0.05f
    }
}

/**
 * Scopes planar reflection texture bindings (mirror and water) to mono camera passes so non-mono
 * renders (360° panorama cubemap captures and stereoscopic dual-eye previews) unbind any stale
 * mono reflection maps and fall back cleanly to IBL / sky cubemap reflections.
 */
internal object PlanarReflectionPassScope {
    inline fun renderPanoramaPass(
        unbindPlanarReflection: () -> Unit,
        renderPanoramaView: () -> Unit,
    ) {
        unbindPlanarReflection()
        renderPanoramaView()
    }

    inline fun renderStereoPass(
        unbindPlanarReflection: () -> Unit,
        renderStereoEyes: () -> Unit,
    ) {
        unbindPlanarReflection()
        renderStereoEyes()
    }
}
