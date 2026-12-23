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
 * Dedicated offscreen planar reflection pass for the region water surface (`z = waterHeight`).
 *
 * Renders the scene from a camera reflected across `z = waterHeight` with plane normal `(0, 0, 1)`
 * into a half-resolution (capped at 512 px) `SAMPLER_2D` `RenderTarget` in `R11F_G11F_B10F` format
 * (with `RGBA8` fallback via [OffscreenRenderTarget2D]) and hardware mipmaps when supported.
 *
 * Excludes [WaterRenderLayers.WATER_LAYER], [WaterRenderLayers.MIRROR_LAYER], and
 * [WaterRenderLayers.SCREEN_OVERLAY_LAYER] (matching [WaterRenderLayers.WATER_REFLECTION_VIEW_LAYERS])
 * so water never reflects itself, planar mirrors never trigger feedback loops, and mono
 * screen-space overlays never bake into reflections. Callers MUST unbind [texture] from region
 * water via `environmentRenderer.bindPlanarReflectionMap(null, null)` before calling [render],
 * [resize], or [releaseTarget].
 */
class WaterPlanarReflectionPass(
    private val engine: Engine,
    scene: Scene,
    textureDestroyer: FilamentTextureDestroyer? = null,
    private val gpuMipmapsSupported: Boolean = true,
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

    /** Sampleable offscreen linear water reflection texture, or `null` before first [render]. */
    val texture: Texture? get() = target.texture

    /** True once an offscreen target is currently allocated. */
    val isReady: Boolean get() = target.isReady

    /** True once [resize] has recorded a valid positive viewport dimension. */
    val hasViewportSize: Boolean get() = target.hasViewportSize

    /** Maximum valid `textureLod` mip index for [texture] (`0f` on single-level fallback). */
    val maxLod: Float get() = target.maxLod

    /** True when [texture] has a hardware-generated mipmap chain (`mipLevels > 1`). */
    val isMipmapped: Boolean get() = target.isMipmapped

    init {
        view.scene = scene
        view.camera = camera
        // Keep the reflected water capture camera fixed at Filament's calibrated 1.0 exposure
        // baseline so uPlanarReflectionMap stores scene-referred linear radiance; water.mat and
        // water_lit.mat apply the main camera exposure once when compositing.
        camera.setExposure(
            FilamentRenderPolicy.DEFAULT_CAMERA_APERTURE_FSTOP,
            FilamentRenderPolicy.BASELINE_CAMERA_SHUTTER_SPEED_SECONDS,
            FilamentRenderPolicy.BASELINE_CAMERA_SENSITIVITY_ISO,
        )
        // Render default world geometry and non-shadow-casting effects/sky (WATER_REFLECTION_VIEW_LAYERS),
        // excluding WATER_LAYER (prevent self-reflection), MIRROR_LAYER (prevent mirror feedback),
        // and SCREEN_OVERLAY_LAYER (keep mono screen-space overlays out of reflections).
        view.setLayerEnabled(WaterRenderLayers.WATER_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.MIRROR_LAYER, false)
        view.setLayerEnabled(WaterRenderLayers.NON_CASTER_LAYER, true)
        view.setLayerEnabled(WaterRenderLayers.SCREEN_OVERLAY_LAYER, false)
        view.isPostProcessingEnabled = false
        view.isShadowingEnabled = false
        view.isScreenSpaceRefractionEnabled = false
        view.antiAliasing = View.AntiAliasing.NONE
        view.dithering = View.Dithering.NONE
    }

    /**
     * Record the half-resolution (capped at 512 px) target size without allocating GPU textures.
     * Callers MUST unbind [texture] via `environmentRenderer.bindPlanarReflectionMap(null, null)`
     * before calling [resize].
     */
    fun resize(viewportWidth: Int, viewportHeight: Int) {
        val (w, h) = PlanarMirrorMath.resolveMirrorTargetSize(viewportWidth, viewportHeight)
        target.setRequestedSize(w, h)
    }

    /**
     * Render the reflected scene from [mainCameraPose] across `z = waterHeight` with plane normal
     * `(0, 0, 1)` and return the column-major `projection * view` matrix (`FloatArray(16)`) for
     * `water.mat` / `water_lit.mat`, or `null` if target allocation failed.
     *
     * Must be called between `Renderer.beginFrame` and `Renderer.endFrame` AFTER unbinding
     * [texture] from all live material instances.
     */
    fun render(
        renderer: Renderer,
        mainCameraPose: CameraPose,
        fovYDegrees: Double,
        aspect: Double,
        waterHeight: Float,
        cameraNear: Float,
        cameraFar: Float,
    ): FloatArray? {
        if (!target.ensureTarget()) return null
        val planePoint = Vec3(mainCameraPose.eye.x, mainCameraPose.eye.y, waterHeight)
        val reflected = PlanarMirrorMath.reflectCameraPose(
            cameraPose = mainCameraPose,
            planePoint = planePoint,
            planeNormal = WATER_PLANE_NORMAL,
        )
        val clampedFov = fovYDegrees.coerceIn(10.0, 150.0)
        val clampedAspect = aspect.coerceIn(0.2, 5.0)
        val near = cameraNear.coerceAtLeast(MIN_REFLECTION_NEAR)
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
            planeNormal = WATER_PLANE_NORMAL,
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
     * viewport dimensions for lazy reallocation. Callers MUST unbind [texture] first.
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
        internal val WATER_PLANE_NORMAL: Vec3 = Vec3(0f, 0f, 1f)
    }
}

/**
 * Scopes planar water reflection texture binding to mono main-camera passes so non-mono renders
 * (360° panorama cubemap captures and stereoscopic dual-eye previews) unbind any stale mono water
 * reflection map and fall back smoothly to sky cubemap reflections.
 */
internal object WaterPlanarReflectionPassScope {
    inline fun renderPanoramaPass(
        unbindWaterPlanarReflection: () -> Unit,
        renderPanoramaView: () -> Unit,
    ) {
        unbindWaterPlanarReflection()
        renderPanoramaView()
    }

    inline fun renderStereoPass(
        unbindWaterPlanarReflection: () -> Unit,
        renderStereoEyes: () -> Unit,
    ) {
        unbindWaterPlanarReflection()
        renderStereoEyes()
    }
}
