package app.linkpoint.viewer.world

import app.linkpoint.core.scene.FaceAppearance

/** Canonical fallback face appearances shared by world rendering paths. */
internal object WorldRendererFallbackAppearances {
    val WHITE_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 1f), 1f, 1f, 0f)
    val INVISIBLE_APPEARANCE = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(1f, 1f, 1f, 0f), 1f, 1f, 0f)
    val HIGHLIGHT_TRANSPARENT_APPEARANCE = FaceAppearance(
        textureId = FaceAppearance.NULL_ID,
        color = floatArrayOf(1.0f, 0.12f, 0.12f, 0.45f),
        repeatU = 1f,
        repeatV = 1f,
        rotation = 0f,
        glow = 0.15f,
        fullbright = true,
    )
    val AVATAR_HEAD_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.84f, 0.67f, 0.56f, 1f), 1f, 1f, 0f)
    val AVATAR_SILHOUETTE_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.24f, 0.56f, 0.78f, 0.38f), 1f, 1f, 0f)
    val AVATAR_UPPER_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.30f, 0.44f, 0.58f, 1f), 1f, 1f, 0f)
    val AVATAR_LOWER_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.22f, 0.26f, 0.34f, 1f), 1f, 1f, 0f)
    val AVATAR_EYES_FALLBACK = FaceAppearance(FaceAppearance.NULL_ID, floatArrayOf(0.92f, 0.93f, 0.95f, 1f), 1f, 1f, 0f)
}
