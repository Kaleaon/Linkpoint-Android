package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance

internal val DEFAULT_AR_INSPECTOR_FACE_APPEARANCE = FaceAppearance(
    textureId = FaceAppearance.NULL_ID,
    color = floatArrayOf(0.82f, 0.84f, 0.88f, 1f),
    repeatU = 1f,
    repeatV = 1f,
    glow = 0f,
    fullbright = false,
)

internal val DEFAULT_AR_INSPECTOR_MESH_APPEARANCE = FaceAppearance(
    textureId = FaceAppearance.NULL_ID,
    color = floatArrayOf(0.84f, 0.80f, 0.74f, 1f),
    repeatU = 1f,
    repeatV = 1f,
    glow = 0f,
    fullbright = false,
)

/**
 * Routes [WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT] and
 * [WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT] to `BLEND_LIT` or `OPAQUE_LIT`
 * whenever screen-space refraction is disabled by tier policy or live power/thermal state.
 */
internal fun resolveArInspectorFaceShader(
    shader: WorldRenderOptimization.FilamentFaceShader,
    allowScreenSpaceRefraction: Boolean,
    allowLitBlend: Boolean,
): WorldRenderOptimization.FilamentFaceShader = if (
    (
        shader == WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_LIT ||
            shader == WorldRenderOptimization.FilamentFaceShader.REFRACTIVE_THIN_LIT
        ) && !allowScreenSpaceRefraction
) {
    if (allowLitBlend) {
        WorldRenderOptimization.FilamentFaceShader.BLEND_LIT
    } else {
        WorldRenderOptimization.FilamentFaceShader.OPAQUE_LIT
    }
} else {
    shader
}
