package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.Vec3
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.View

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
    engine: Engine,
    scene: Scene,
    textureDestroyer: FilamentTextureDestroyer? = null,
    gpuMipmapsSupported: Boolean = true,
) {
    private val delegate = OffscreenPlanarReflectionPass(
        engine = engine,
        scene = scene,
        textureDestroyer = textureDestroyer,
        gpuMipmapsSupported = gpuMipmapsSupported,
        renderWaterLayer = false,
        shadowType = View.ShadowType.PCF,
    )

    /** Sampleable offscreen linear water reflection texture, or `null` before first [render]. */
    val texture: Texture? get() = delegate.texture

    /** True once an offscreen target is currently allocated. */
    val isReady: Boolean get() = delegate.isReady

    /** True once [resize] has recorded a valid positive viewport dimension. */
    val hasViewportSize: Boolean get() = delegate.hasViewportSize

    /** Maximum valid `textureLod` mip index for [texture] (`0f` on single-level fallback). */
    val maxLod: Float get() = delegate.maxLod

    /** True when [texture] has a hardware-generated mipmap chain (`mipLevels > 1`). */
    val isMipmapped: Boolean get() = delegate.isMipmapped

    /** True when PCF directional shadowing is currently enabled on the offscreen water reflection [View]. */
    val isShadowingEnabled: Boolean get() = delegate.isShadowingEnabled

    /**
     * Enable or disable PCF directional shadowing on the offscreen water planar reflection [View].
     * Always pins [View.ShadowType.PCF] so secondary passes never pay VSM or PCSS blur overhead.
     * Returns `true` when the shadowing state changed so callers can mark the cached reflection
     * target dirty for redraw on the next visible frame.
     */
    fun setShadowingEnabled(enabled: Boolean): Boolean = delegate.setShadowingEnabled(enabled)

    /**
     * Record the half-resolution (capped at 512 px) target size without allocating GPU textures.
     * Callers MUST unbind [texture] via `environmentRenderer.bindPlanarReflectionMap(null, null)`
     * before calling [resize].
     */
    fun resize(viewportWidth: Int, viewportHeight: Int) {
        delegate.resize(viewportWidth, viewportHeight)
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
    ): FloatArray? = delegate.renderPlane(
        renderer = renderer,
        mainCameraPose = mainCameraPose,
        fovYDegrees = fovYDegrees,
        aspect = aspect,
        planePoint = Vec3(mainCameraPose.eye.x, mainCameraPose.eye.y, waterHeight),
        planeNormal = WATER_PLANE_NORMAL,
        effectiveNear = cameraNear,
        cameraFar = cameraFar,
    )

    /**
     * Release the offscreen color, depth, and render-target handles while preserving recorded
     * viewport dimensions for lazy reallocation. Callers MUST unbind [texture] first.
     */
    fun releaseTarget() {
        delegate.releaseTarget()
    }

    /**
     * Destroy the render target, textures, view, and camera. Call AFTER [Materials.destroy] so no
     * live `MaterialInstance` still references [texture].
     */
    fun destroy() {
        delegate.destroy()
    }

    companion object {
        internal val WATER_PLANE_NORMAL: Vec3 = Vec3(0f, 0f, 1f)
    }
}
