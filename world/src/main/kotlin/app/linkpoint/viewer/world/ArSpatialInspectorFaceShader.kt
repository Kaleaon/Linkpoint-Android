package app.linkpoint.viewer.world

/**
 * Routes [WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT] to `BLEND_LIT` or `OPAQUE_LIT`
 * whenever screen-space refraction is disabled by tier policy or live power/thermal state.
 */
internal fun resolveArInspectorFaceShader(
    shader: WorldRenderOptimization.FilamentFaceShader,
    allowScreenSpaceRefraction: Boolean,
    allowLitBlend: Boolean,
): WorldRenderOptimization.FilamentFaceShader = if (shader == WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT && !allowScreenSpaceRefraction) {
    if (allowLitBlend) {
        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT
    } else {
        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT
    }
} else {
    shader
}
