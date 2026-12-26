package app.linkpoint.viewer.ui

/**
 * Pure helper computing clamped `[0f, 1f]` prim usage ratio for [ParcelAdminScreen].
 */
internal fun computePrimUsageFraction(totalPrims: Int?, maxPrims: Int?): Float {
    if (totalPrims == null || maxPrims == null || maxPrims <= 0) return 0f
    return (totalPrims.toFloat() / maxPrims.toFloat()).coerceIn(0f, 1f)
}

/**
 * Pure helper computing remaining prim capacity clamped at zero for [ParcelAdminScreen],
 * or `null` when either [totalPrims] or [maxPrims] is unavailable.
 */
internal fun computeRemainingPrims(totalPrims: Int?, maxPrims: Int?): Int? {
    if (totalPrims == null || maxPrims == null) return null
    return (maxPrims - totalPrims).coerceAtLeast(0)
}
