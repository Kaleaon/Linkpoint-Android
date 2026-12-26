package app.linkpoint.viewer.ui

import app.linkpoint.core.sim.OarLimitExceededException

internal fun findOarLimitExceededException(error: Throwable): OarLimitExceededException? {
    val visited = HashSet<Throwable>()
    var current: Throwable? = error
    var depth = 0
    while (current != null && depth < 6 && visited.add(current)) {
        if (current is OarLimitExceededException) return current
        current = current.cause
        depth++
    }
    return null
}
