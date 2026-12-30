package app.linkpoint.viewer.world.gles

import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Immutable bundle of process-cached static GLES 3.0 IBL upload buffers (128x128 BRDF LUT +
 * 32x32 6-mip neutral sky cubemap).
 */
internal class PreparedStaticIblAssets(
    private val rg16fBrdfBufferProvider: () -> ByteBuffer,
    private val rgba8BrdfBufferProvider: () -> ByteBuffer,
    val neutralCubemap: GlesCubemapPacker.PackedCubemap,
) {
    fun rg16fBrdfBufferView(): ByteBuffer = rg16fBrdfBufferProvider()

    fun rgba8BrdfBufferView(): ByteBuffer = rgba8BrdfBufferProvider()
}

/**
 * Process-wide asynchronous cache for static GLES 3.0 IBL assets.
 *
 * Runs [prepareAssets] at most once on a background worker thread and publishes the packed buffers
 * via a lock-free [AtomicReference] so [GlesSkyIblManager.initGlResources] never blocks the UI/GL
 * thread on BRDF LUT integration or neutral cubemap synthesis.
 */
internal class GlesStaticIblCache(
    private val executor: Executor = defaultStaticIblExecutor,
    private val prepareAssets: () -> PreparedStaticIblAssets = GlesSkyIblManager::prepareDefaultStaticIblAssets,
) {
    private val started = AtomicBoolean(false)
    private val ready = AtomicReference<PreparedStaticIblAssets?>(null)

    val isReady: Boolean
        get() = ready.get() != null

    fun getIfReady(): PreparedStaticIblAssets? = ready.get()

    /**
     * Submits the one-time background preparation task if not already ready or in flight.
     * Returns `true` when a new background task was submitted.
     */
    fun ensureStarted(): Boolean {
        if (ready.get() != null) return false
        if (!started.compareAndSet(false, true)) return false
        try {
            executor.execute {
                try {
                    val prepared = prepareAssets()
                    ready.set(prepared)
                } catch (t: Throwable) {
                    started.set(false)
                    if (t is Error) throw t
                }
            }
            return true
        } catch (t: Throwable) {
            started.set(false)
            if (t is Error) throw t
            return false
        }
    }

    companion object {
        private val defaultStaticIblExecutor: Executor = Executor { command ->
            Thread(command, "linkpoint-gles-static-ibl").apply {
                isDaemon = true
                start()
            }
        }
    }
}
