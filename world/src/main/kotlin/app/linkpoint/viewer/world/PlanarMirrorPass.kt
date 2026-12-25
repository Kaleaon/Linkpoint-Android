package app.linkpoint.viewer.world

import app.linkpoint.core.scene.CameraPose
import app.linkpoint.core.scene.ResolvedPlanarMirror
import app.linkpoint.core.scene.WaterRenderLayers
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Texture
import com.google.android.filament.View
import kotlin.math.max

/**
 * Dedicated offscreen planar mirror reflection pass.
 *
 * Renders the scene from a mirrored camera pose across the nearest frustum-visible planar mirror
 * prim (`probe.isMirror == true`) into a half-resolution (capped at 512 px) `SAMPLER_2D`
 * `RenderTarget` in `R11F_G11F_B10F` format (with `RGBA8` fallback via
 * [Texture.isTextureFormatMipmappable]).
 *
 * Excludes [WaterRenderLayers.MIRROR_LAYER] so mirrors never reflect themselves or trigger a
 * read/write feedback loop. Callers MUST unbind [texture] from `Materials` before calling
 * [render], [resize], or [releaseTarget].
 */
class PlanarMirrorPass(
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
        renderWaterLayer = true,
        shadowType = View.ShadowType.PCF,
    )

    /** Sampleable offscreen linear mirror reflection texture, or `null` before first [render]. */
    val texture: Texture? get() = delegate.texture

    /** True once an offscreen target is currently allocated. */
    val isReady: Boolean get() = delegate.isReady

    /** True once [resize] has recorded a valid positive viewport dimension. */
    val hasViewportSize: Boolean get() = delegate.hasViewportSize

    /** Maximum valid `textureLod` mip index for [texture] (`0f` on single-level fallback). */
    val maxLod: Float get() = delegate.maxLod

    /** True when [texture] has a hardware-generated mipmap chain (`mipLevels > 1`). */
    val isMipmapped: Boolean get() = delegate.isMipmapped

    /** True when PCF directional shadowing is currently enabled on the offscreen mirror [View]. */
    val isShadowingEnabled: Boolean get() = delegate.isShadowingEnabled

    /**
     * Enable or disable PCF directional shadowing on the offscreen planar mirror [View].
     * Always pins [View.ShadowType.PCF] so secondary passes never pay VSM or PCSS blur overhead.
     * Returns `true` when the shadowing state changed so callers can mark the cached mirror target
     * dirty for redraw on the next visible frame.
     */
    fun setShadowingEnabled(enabled: Boolean): Boolean = delegate.setShadowingEnabled(enabled)

    /**
     * Record the half-resolution (capped at 512 px) target size without allocating GPU textures.
     * Callers MUST unbind [texture] via `materials.bindPlanarMirrorMap(null, null)` before calling
     * [resize].
     */
    fun resize(viewportWidth: Int, viewportHeight: Int) {
        delegate.resize(viewportWidth, viewportHeight)
    }

    /**
     * Render the reflected scene from [mainCameraPose] across [mirror] and return the column-major
     * `projection * view` matrix (`FloatArray(16)`) for `prim_mirror.mat`, or `null` if target
     * allocation failed.
     *
     * Must be called between `Renderer.beginFrame` and `Renderer.endFrame` AFTER unbinding
     * [texture] from all live material instances.
     */
    fun render(
        renderer: Renderer,
        mainCameraPose: CameraPose,
        fovYDegrees: Double,
        aspect: Double,
        mirror: ResolvedPlanarMirror,
        cameraNear: Float,
        cameraFar: Float,
    ): FloatArray? = delegate.renderPlane(
        renderer = renderer,
        mainCameraPose = mainCameraPose,
        fovYDegrees = fovYDegrees,
        aspect = aspect,
        planePoint = mirror.planePoint,
        planeNormal = mirror.planeNormal,
        effectiveNear = max(mirror.clipDistance, cameraNear),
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
}
