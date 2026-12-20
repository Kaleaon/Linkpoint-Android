package app.linkpoint.viewer.world

/**
 * Process-wide lifecycle status of native Filament (`libfilament-jni.so`) initialization.
 *
 * Tracked independently of [app.linkpoint.viewer.LinkpointApp] so pure-Kotlin probes and
 * downstream 3D renderer entry points (`RenderBackendProbe`, `WorldScreen`, `PlanetScreen`)
 * can degrade gracefully to OpenGL ES or a safe UI fallback if `Filament.init()` failed
 * during `Application.onCreate`.
 */
enum class FilamentInitStatus {
    /** `Filament.init()` has not been attempted in this process (e.g., JVM unit tests). */
    NOT_ATTEMPTED,

    /** `Filament.init()` completed successfully. */
    INITIALIZED,

    /** `Filament.init()` threw an error or exception (e.g., `UnsatisfiedLinkError`). */
    FAILED,
}

object FilamentRuntimeState {
    @Volatile
    var status: FilamentInitStatus = FilamentInitStatus.NOT_ATTEMPTED
        private set

    @Volatile
    var initError: Throwable? = null
        private set

    val isInitialized: Boolean
        get() = status == FilamentInitStatus.INITIALIZED

    val hasFailed: Boolean
        get() = status == FilamentInitStatus.FAILED

    fun markInitialized() {
        initError = null
        status = FilamentInitStatus.INITIALIZED
    }

    fun markFailed(error: Throwable) {
        initError = error
        status = FilamentInitStatus.FAILED
    }

    internal fun resetForTesting() {
        initError = null
        status = FilamentInitStatus.NOT_ATTEMPTED
    }
}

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
