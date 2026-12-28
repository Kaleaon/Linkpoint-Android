package app.linkpoint.viewer.world

/** Tracks the one attached holder and fences deferred swapchain creation after a surface loss. */
internal class ArInspectorSurfaceLease<T : Any> {
    var holder: T? = null
        private set
    var ready: Boolean = false
        private set
    private var generation: Long = 0L

    fun attach(next: T) {
        if (holder === next) return
        holder = next
        ready = false
        generation++
    }

    fun created(candidate: T): Long? {
        if (holder !== candidate) return null
        if (!ready) {
            ready = true
            generation++
        }
        return generation
    }

    fun destroyed(candidate: T): Boolean {
        if (holder !== candidate || !ready) return false
        ready = false
        generation++
        return true
    }

    fun currentGeneration(candidate: T): Long? = generation.takeIf { holder === candidate && ready }

    fun isCurrentReady(candidate: T, token: Long): Boolean = holder === candidate && ready && generation == token

    fun clear() {
        holder = null
        ready = false
        generation++
    }
}

/** Only restore SurfaceViews this renderer itself concealed, including reattachment. */
internal class ArInspectorSurfaceVisibilityLease<T : Any> {
    private val concealed = java.util.WeakHashMap<T, Unit>()

    fun conceal(surface: T, wasVisible: Boolean): Boolean {
        if (!wasVisible) return false
        concealed[surface] = Unit
        return true
    }

    fun restore(surface: T, isInvisible: Boolean): Boolean = concealed.remove(surface) != null && isInvisible

    fun clear() = concealed.clear()
}

/** Probe the backend before native hide/destroy and propagate the actual stream flush result. */
internal inline fun tryRetireArInspectorCameraLayer(
    hideLayer: () -> Unit,
    backendDrained: () -> Boolean,
    destroyLayer: () -> Boolean,
): Boolean {
    if (!backendDrained()) return false
    hideLayer()
    return destroyLayer()
}
