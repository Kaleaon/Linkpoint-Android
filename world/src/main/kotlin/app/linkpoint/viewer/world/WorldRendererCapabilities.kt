package app.linkpoint.viewer.world

import android.content.Context

/**
 * Software-OpenGL-ES capability probes resolved once at [WorldRenderer] construction.
 * The renderer identity cannot change for the lifetime of a Filament [com.google.android.filament.Engine].
 */
internal class WorldRendererCapabilities(
    context: Context,
    activeFilamentApi: FilamentBackendApi,
) {
    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android emulator), where
     * `Texture.generateMipmaps(engine)` (notably `glGenerateMipmap(GL_TEXTURE_2D_ARRAY)` on
     * `SRGB8_A8` terrain detail arrays) stalls/wedges Filament's OpenGL ES backend thread during
     * multi-teleport soaks. Vulkan and real OpenGL ES GPUs keep full GPU mipmap generation.
     */
    val gpuMipmapGenerationSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuMipmapGenerationSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android emulator), where
     * Filament's heavy `shadingModel : lit` PBR materials (`prim_lit*`, `terrain`) wedge
     * `FEngine::loop` on the first populated world frame. Routing prims, avatars, hidden faces,
     * and terrain chunks to the existing lightweight unlit diffuse materials (`prim`, `prim_mask`,
     * `prim_blend`) with sRGB output avoids compiling or drawing `prim_lit`/`terrain` on
     * SwiftShader while keeping Vulkan and real OpenGL ES GPUs 100% unchanged.
     */
    val litMaterialSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isLitMaterialSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android
     * emulator), where Filament's GPU-skinning variant -- first reached through
     * the built-in depth/shadow material, "Filament Default Material" -- exceeds
     * the 256-vector vertex uniform budget and aborts the process
     * (Publish #648). System avatar bodies and rigged meshes then take the
     * existing CPU skinning path, which renders the same posed geometry with
     * no skinning variant in any pass; Vulkan and real GPUs keep GPU skinning.
     * Resolved once at construction, like [WorldRenderer.postProcessingSupported].
     */
    val gpuSkinningSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isGpuSkinningSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers, where `CONFIG_MAX_INSTANCES` uniform arrays can
     * exceed the 256 vertex uniform vector cap; static prims render individually instead.
     */
    val staticInstancingSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isStaticInstancingSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android
     * emulator), where Filament shadow mapping -- CSM cascades and spot maps
     * drawn through the built-in depth material, shadow-sampling variants in
     * every lit material, and screen-space contact shadows -- hangs the
     * process under the translator (Publish #649: teleport-cycle-3, then no
     * logcat for 114 s until the instrumentation run was killed). Sun/spot
     * shadow detail resolves to 0 there, the view never enables shadowing,
     * and no renderable casts or receives shadows, so no depth or
     * shadow-sampling variant is ever compiled; Vulkan and real GPUs keep
     * shadows. Resolved once at construction, like [WorldRenderer.postProcessingSupported].
     */
    val shadowsSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isShadowsSupportedOnOpenGlEs(context)

    /**
     * False only on software OpenGL ES renderers (SwiftShader/llvmpipe/Android emulator), where
     * eager background `Material.compile(HIGH, ...)` floods Filament's compiler thread with 180+
     * GLSL variant compilations (including `SKINNING` and `SHADOW_RECEIVER` variants) and wedges
     * or aborts the multi-teleport soak. Resolved once at construction, like [shadowsSupported].
     */
    val shaderVariantWarmupSupported: Boolean =
        activeFilamentApi != FilamentBackendApi.OPENGL_ES ||
            RenderBackendProbe.isShaderVariantWarmupSupportedOnOpenGlEs(context)
}

internal val WorldRenderer.gpuMipmapGenerationSupported: Boolean
    get() = capabilities.gpuMipmapGenerationSupported

internal val WorldRenderer.litMaterialSupported: Boolean
    get() = capabilities.litMaterialSupported

/**
 * User dynamic-sky IBL toggle, hard-gated off where post-processing cannot
 * run (Publish #650): the reflections cubemap rebuild, its GPU GGX
 * prefilter passes, the local-probe capture, and the custom water
 * refraction pass are all offscreen multi-pass renders through the same
 * translator that wedged the soak at teleport-cycle-1 with shadows,
 * post-processing, and GPU skinning already gated.
 */
internal val WorldRenderer.effectiveDynamicSkyIbl: Boolean
    get() = dynamicSkyIbl && postProcessingSupported

internal val WorldRenderer.gpuSkinningSupported: Boolean
    get() = capabilities.gpuSkinningSupported

internal val WorldRenderer.staticInstancingSupported: Boolean
    get() = capabilities.staticInstancingSupported

/** User GPU-skinning toggle, hard-gated off where the variant cannot compile. */
internal val WorldRenderer.effectiveGpuSkinningEnabled: Boolean
    get() = gpuSkinningEnabled && capabilities.gpuSkinningSupported

internal val WorldRenderer.shadowsSupported: Boolean
    get() = capabilities.shadowsSupported

internal val WorldRenderer.shaderVariantWarmupSupported: Boolean
    get() = capabilities.shaderVariantWarmupSupported

/** User shadow detail, hard-gated to 0 where shadow mapping cannot run. */
internal val WorldRenderer.effectiveShadowDetail: Int
    get() = WorldRenderOptimization.resolveEffectiveShadowDetail(
        shadowDetail,
        (capabilities as WorldRendererCapabilities?)?.shadowsSupported ?: false,
    )
