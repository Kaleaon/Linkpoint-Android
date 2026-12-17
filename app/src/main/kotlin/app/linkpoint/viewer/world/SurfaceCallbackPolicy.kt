package app.linkpoint.viewer.world

/**
 * Pure-JVM coordinator for `SurfaceHolder.Callback` reattach cleanup, duplicate-callback
 * prevention, and holder-identity gating across surface replacement transitions.
 */
internal object SurfaceCallbackPolicy {
    inline fun <V : Any, H : Any> attach(
        previousSurface: V?,
        newSurface: V,
        holderOf: (V) -> H,
        removeCallback: (H) -> Unit,
        addCallback: (H) -> Unit,
        onReplaceSurface: () -> Unit,
        onAttachSurface: (V) -> Unit,
    ) {
        if (previousSurface != null && previousSurface !== newSurface) {
            removeCallback(holderOf(previousSurface))
            onReplaceSurface()
        }
        onAttachSurface(newSurface)
        val newHolder = holderOf(newSurface)
        removeCallback(newHolder)
        addCallback(newHolder)
    }

    fun <H : Any> shouldHandleCallback(
        destroyed: Boolean,
        callbackHolder: H,
        attachedHolder: H?,
    ): Boolean = !destroyed && callbackHolder === attachedHolder
}
