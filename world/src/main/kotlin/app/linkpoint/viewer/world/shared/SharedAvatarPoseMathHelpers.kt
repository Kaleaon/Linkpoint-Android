package app.linkpoint.viewer.world.shared

import kotlin.math.sqrt

internal fun computeConservativeBoundingSphereRadius(
    cx: Float,
    cy: Float,
    cz: Float,
    hx: Float,
    hy: Float,
    hz: Float,
): Float {
    if (!cx.isFinite() || !cy.isFinite() || !cz.isFinite() ||
        !hx.isFinite() || !hy.isFinite() || !hz.isFinite()
    ) {
        return 0f
    }
    val centerDist = sqrt(cx * cx + cy * cy + cz * cz)
    val halfDiag = sqrt(hx * hx + hy * hy + hz * hz)
    val radius = centerDist + halfDiag
    return if (radius.isFinite() && radius > 0f) radius else 0f
}
