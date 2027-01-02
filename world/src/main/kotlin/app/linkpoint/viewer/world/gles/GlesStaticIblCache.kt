package app.linkpoint.viewer.world.gles

import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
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
 * Runs [prepareAssets] at most once per generation on a background worker thread and publishes the
 * packed buffers via a lock-free [AtomicReference] so [GlesSkyIblManager.initGlResources] never
 * blocks the UI/GL thread on BRDF LUT integration or neutral cubemap synthesis. [clear] advances
 * the monotonic generation counter so any in-flight worker task cannot repopulate [ready] after
 * eviction.
 */
internal class GlesStaticIblCache(
    private val executor: Executor = defaultStaticIblExecutor,
    private val prepareAssets: () -> PreparedStaticIblAssets = GlesSkyIblManager::prepareDefaultStaticIblAssets,
) {
    private val stateLock = Any()
    private val generation = AtomicLong(0L)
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
        val gen: Long
        synchronized(stateLock) {
            if (ready.get() != null || !started.compareAndSet(false, true)) return false
            gen = generation.get()
        }
        try {
            executor.execute {
                try {
                    if (generation.get() != gen) return@execute
                    val prepared = prepareAssets()
                    synchronized(stateLock) {
                        if (generation.get() == gen) {
                            ready.set(prepared)
                        }
                    }
                } catch (t: Throwable) {
                    synchronized(stateLock) {
                        if (generation.get() == gen) {
                            started.set(false)
                        }
                    }
                    if (t is Error) throw t
                }
            }
            return true
        } catch (t: Throwable) {
            synchronized(stateLock) {
                if (generation.get() == gen) {
                    started.set(false)
                }
            }
            if (t is Error) throw t
            return false
        }
    }

    /**
     * Evicts cached static IBL assets and advances the generation counter so an in-flight
     * background task cannot repopulate [ready] after eviction.
     */
    fun clear() {
        synchronized(stateLock) {
            val _ = generation.incrementAndGet()
            ready.set(null)
            started.set(false)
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
