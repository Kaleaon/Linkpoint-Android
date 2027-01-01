package app.linkpoint.viewer.ui

import app.linkpoint.core.image.LocalTextureRegistry

/**
 * Resolves the largest power-of-two sketchpad canvas dimension in `[64, 512]` bounded by
 * [maxDimension] and [LocalTextureRegistry.MAX_DIMENSION].
 */
fun resolveSketchpadCanvasDimension(maxDimension: Int): Int {
    val capped = maxDimension.coerceIn(64, LocalTextureRegistry.MAX_DIMENSION)
    val preferred = minOf(512, capped)
    var pot = 64
    while (pot * 2 <= preferred) {
        pot *= 2
    }
    return pot
}
