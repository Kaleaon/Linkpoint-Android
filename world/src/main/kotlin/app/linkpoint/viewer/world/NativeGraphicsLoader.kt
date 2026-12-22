package app.linkpoint.viewer.world

/**
 * Thread-safe, idempotent lazy initializer for native Filament (`libfilament-jni.so`).
 *
 * Keeps 2D-only launches (Login, Chat, Friends, Radar, Map, Inventory) free of native 3D
 * library loading until the user enters a 3D viewport (`WorldScreen` or `PlanetScreen`).
 * `filamat-android` (`MobileMaterialCompiler.ensureInitialized()`) remains separately lazy
 * and is only loaded if runtime `.mat` shader compilation is actually needed.
 */
object NativeGraphicsLoader {
    private val initLock = Any()

    @Volatile
    private var attempted: Boolean = false

    @Volatile
    private var appInitializer: (() -> Unit)? = null

    /**
     * Registers the [app.linkpoint.viewer.LinkpointApp] hook invoked on first 3D entry.
     * Routing through `LinkpointApp.initNativeGraphics()` preserves Robolectric test
     * applications (such as `TestLinkpointApp`) that override `initNativeGraphics()` as a no-op.
     */
    fun registerAppInitializer(initializer: () -> Unit) {
        synchronized(initLock) {
            appInitializer = initializer
            attempted = false
        }
    }

    /**
     * Ensures native Filament has been initialized at most once in this process.
     * Safe to call from any thread; subsequent calls after the first attempt are no-ops.
     */
    fun ensureInitialized(bugReporter: WorldErrorReporter? = null) {
        if (attempted || FilamentRuntimeState.status != FilamentInitStatus.NOT_ATTEMPTED) return
        synchronized(initLock) {
            if (attempted || FilamentRuntimeState.status != FilamentInitStatus.NOT_ATTEMPTED) return
            attempted = true
            val delegate = appInitializer
            if (delegate != null) {
                delegate()
            } else {
                val _ = initializeFilament(
                    initFilament = { com.google.android.filament.Filament.init() },
                    onFilamentFailure = { error ->
                        bugReporter?.captureRendererError(
                            throwable = error,
                            title = "Filament native init failed",
                            syncToDisk = true,
                        )
                    },
                )
            }
        }
    }

    /**
     * Pure-Kotlin/JVM-testable Filament initializer that updates [FilamentRuntimeState] and
     * catches [Throwable] (including [UnsatisfiedLinkError] and [LinkageError]) so callers can
     * degrade gracefully to OpenGL ES without crashing.
     */
    fun initializeFilament(
        initFilament: () -> Unit,
        onFilamentFailure: (Throwable) -> Unit,
    ): Throwable? = try {
        initFilament()
        FilamentRuntimeState.markInitialized()
        null
    } catch (t: Throwable) {
        FilamentRuntimeState.markFailed(t)
        onFilamentFailure(t)
        t
    }

    fun resetForTesting() {
        synchronized(initLock) {
            attempted = false
            appInitializer = null
            FilamentRuntimeState.resetForTesting()
        }
    }
}
