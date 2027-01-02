package app.linkpoint.viewer.world.gles

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import java.nio.ByteBuffer
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Generation-gated background worker for GLES 3.0 sky IBL bootstrap (128x128 BRDF LUT + 32x32
 * neutral sky cubemap) and dynamic sky cubemap generation.
 *
 * The owned daemon thread (`linkpoint-gles-sky-ibl`) is created lazily on the first submitted job
 * and can be shut down when idle on disable or aggressive memory trim. Stale worker results are
 * dropped cleanly via monotonic [AtomicLong] generation counters.
 */
internal class GlesSkyIblWorker(
    executor: ExecutorService? = null,
    private val ownsExecutor: Boolean = executor == null,
    cubemapSize: Int = DynamicCubemap.BASE_SIZE,
    private val generator: ((Sky, SkyState) -> DynamicCubemap.Cubemap)? = null,
    private val bootstrapGenerator: (() -> ReadyBootstrap)? = null,
    private val executorFactory: () -> ExecutorService = DEFAULT_EXECUTOR_FACTORY,
) {
    internal class ReadySkyCubemap(
        val generation: Long,
        val fingerprint: Long,
        val packed: GlesCubemapPacker.PackedCubemap,
    )

    internal class ReadyBootstrap(
        val generation: Long,
        val brdfFloatData: FloatArray,
        val brdfRg16fBuffer: ByteBuffer,
        val brdfSize: Int,
        val neutralPacked: GlesCubemapPacker.PackedCubemap,
        val brdfRgba8BufferProvider: (() -> ByteBuffer)? = null,
    )

    private val externalExecutor: ExecutorService? = executor
    private val executorLock = Any()

    @Volatile private var ownedExecutor: ExecutorService? = null

    @Volatile private var shutdownWhenIdle: Boolean = false

    private val activeTasks = AtomicInteger(0)

    private val generation = AtomicLong(0L)
    private val bootstrapGeneration = AtomicLong(0L)
    private val pending = AtomicReference<ReadySkyCubemap?>(null)
    private val pendingBootstrap = AtomicReference<ReadyBootstrap?>(null)
    private val scratchHolder = AtomicReference<DynamicCubemap.Scratch?>(null)
    private val scratchEpoch = AtomicLong(0L)

    @Volatile private var targetCubemapSize: Int = cubemapSize

    @Volatile private var requestedFingerprint: Long? = null

    @Volatile private var installedFingerprint: Long? = null

    @Volatile private var bootstrapRequested: Boolean = false

    @Volatile private var bootstrapInstalled: Boolean = false

    @Volatile private var shutdownCalled: Boolean = false

    val currentGeneration: Long get() = generation.get()
    val hasPendingResult: Boolean get() = pending.get() != null
    val hasPendingBootstrap: Boolean get() = pendingBootstrap.get() != null
    val activeCubemapSize: Int get() = targetCubemapSize
    val hasRetainedScratch: Boolean get() = scratchHolder.get() != null
    val hasActiveExecutor: Boolean get() = ownedExecutor != null

    /**
     * Requests one-time asynchronous generation of the 128x128 BRDF LUT and 32x32 neutral
     * cubemap unless already installed or in flight. Returns `true` if submitted.
     */
    fun requestBootstrap(): Boolean {
        if (shutdownCalled || bootstrapInstalled || bootstrapRequested) return false
        val exec = acquireExecutorForTask() ?: return false
        val gen = bootstrapGeneration.incrementAndGet()
        bootstrapRequested = true
        pendingBootstrap.set(null)
        try {
            exec.execute {
                try {
                    if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                    val ready = try {
                        if (bootstrapGenerator != null) {
                            val custom = bootstrapGenerator.invoke()
                            ReadyBootstrap(
                                generation = gen,
                                brdfFloatData = custom.brdfFloatData,
                                brdfRg16fBuffer = custom.brdfRg16fBuffer,
                                brdfSize = custom.brdfSize,
                                neutralPacked = custom.neutralPacked,
                            )
                        } else {
                            val brdfData = GlesBrdfLutGenerator.cachedFloatData
                            if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                            val brdfRg16f = GlesBrdfLutGenerator.cachedRg16fBuffer()
                            if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                            val neutralPacked = GlesSkyIblManager.getOrCreateCachedNeutralPackedCubemap()
                            ReadyBootstrap(
                                generation = gen,
                                brdfFloatData = brdfData,
                                brdfRg16fBuffer = brdfRg16f,
                                brdfSize = GlesBrdfLutGenerator.LUT_SIZE,
                                neutralPacked = neutralPacked,
                                brdfRgba8BufferProvider = GlesBrdfLutGenerator::cachedRgba8Buffer,
                            )
                        }
                    } catch (_: Exception) {
                        if (bootstrapGeneration.get() == gen) {
                            bootstrapRequested = false
                        }
                        return@execute
                    }
                    if (shutdownCalled || bootstrapGeneration.get() != gen) return@execute
                    pendingBootstrap.set(ready)
                    if (shutdownCalled || bootstrapGeneration.get() != gen) {
                        val _ = pendingBootstrap.compareAndSet(ready, null)
                    }
                } finally {
                    onTaskFinished()
                }
            }
            return true
        } catch (_: Exception) {
            onTaskFinished()
            if (bootstrapGeneration.get() == gen) {
                bootstrapRequested = false
            }
            return false
        }
    }

    /** Non-blocking render-thread poll returning ready bootstrap data, or `null` if none. */
    fun takeReadyBootstrap(): ReadyBootstrap? {
        val ready = pendingBootstrap.getAndSet(null) ?: return null
        if (shutdownCalled || ready.generation != bootstrapGeneration.get()) return null
        return ready
    }

    /** Marks one-time bootstrap as uploaded on the GL thread. */
    fun markBootstrapInstalled() {
        bootstrapInstalled = true
    }

    /** Allows bootstrap retry on a later sync if GL upload failed. */
    fun clearBootstrapRequestedOnFailure() {
        bootstrapRequested = false
    }

    /** Resets bootstrap installation state so a later re-enable can re-upload static IBL textures. */
    fun resetBootstrap() {
        val _ = bootstrapGeneration.incrementAndGet()
        pendingBootstrap.set(null)
        bootstrapRequested = false
        bootstrapInstalled = false
    }

    /**
     * Requests an asynchronous cubemap build for [fingerprint] unless it is already installed or
     * in flight. Returns `true` if a new background task was submitted.
     */
    fun request(fingerprint: Long, sky: Sky, state: SkyState): Boolean {
        if (shutdownCalled) return false
        if (fingerprint == installedFingerprint || fingerprint == requestedFingerprint) return false
        val exec = acquireExecutorForTask() ?: return false
        val gen = generation.incrementAndGet()
        val sizeForBuild = targetCubemapSize
        val lookupGeneration = DynamicCubemap.captureLookupGeneration()
        requestedFingerprint = fingerprint
        pending.set(null)
        try {
            exec.execute {
                try {
                    if (shutdownCalled || generation.get() != gen) return@execute
                    var workerScratch: DynamicCubemap.Scratch? = null
                    var checkedOutEpoch = 0L
                    val packed = try {
                        val cubemap = if (generator != null) {
                            generator.invoke(sky, state)
                        } else {
                            checkedOutEpoch = scratchEpoch.get()
                            val existing = scratchHolder.getAndSet(null)
                            val scratch = if (existing != null && existing.size == sizeForBuild && !existing.level0Only) {
                                existing
                            } else {
                                DynamicCubemap.Scratch(size = sizeForBuild, level0Only = false)
                            }
                            workerScratch = scratch
                            DynamicCubemap.generate(sky, state, scratch, lookupGeneration)
                        }
                        if (shutdownCalled || generation.get() != gen) return@execute
                        GlesCubemapPacker.packR11G11B10F(cubemap)
                    } catch (_: Exception) {
                        if (generation.get() == gen && requestedFingerprint == fingerprint) {
                            requestedFingerprint = null
                        }
                        return@execute
                    } finally {
                        if (workerScratch != null && !shutdownCalled && scratchEpoch.get() == checkedOutEpoch) {
                            val _ = scratchHolder.compareAndSet(null, workerScratch)
                        }
                    }
                    if (shutdownCalled || generation.get() != gen) return@execute
                    val ready = ReadySkyCubemap(generation = gen, fingerprint = fingerprint, packed = packed)
                    pending.set(ready)
                    // Re-check generation after publishing to eliminate any race with invalidate()/shutdown().
                    if (shutdownCalled || generation.get() != gen) {
                        val _ = pending.compareAndSet(ready, null)
                    }
                } finally {
                    onTaskFinished()
                }
            }
            return true
        } catch (_: Exception) {
            onTaskFinished()
            if (generation.get() == gen && requestedFingerprint == fingerprint) {
                requestedFingerprint = null
            }
            return false
        }
    }

    /** Non-blocking render-thread poll returning the latest ready cubemap, or `null` if none. */
    fun takeReady(): ReadySkyCubemap? {
        val ready = pending.getAndSet(null) ?: return null
        if (shutdownCalled || ready.generation != generation.get()) return null
        return ready
    }

    /** Marks [fingerprint] as uploaded on the GL thread so redundant rebuilds are skipped. */
    fun markInstalled(fingerprint: Long) {
        installedFingerprint = fingerprint
    }

    /** Clears [installedFingerprint] so the next sync triggers a rebuild (e.g. after tier upgrade). */
    fun clearInstalledFingerprint() {
        installedFingerprint = null
    }

    /** Clears [requestedFingerprint] if an upload failed so the next sync can retry. */
    fun clearRequestedOnFailure(fingerprint: Long) {
        if (requestedFingerprint == fingerprint) {
            requestedFingerprint = null
        }
    }

    /**
     * Releases any retained [DynamicCubemap.Scratch] without racing an active worker task;
     * any in-flight worker checks out its scratch under the prior epoch and will not re-store it.
     */
    fun releaseScratch() {
        val _ = scratchEpoch.incrementAndGet()
        scratchHolder.set(null)
    }

    /**
     * Cancels pending dynamic cubemap builds and releases retained worker scratch arrays while
     * preserving [installedFingerprint] (used by non-aggressive memory trim and tier updates).
     */
    fun cancelPendingAndReleaseScratch() {
        val _ = generation.incrementAndGet()
        pending.set(null)
        requestedFingerprint = null
        releaseScratch()
    }

    /** Updates the target base cubemap resolution for subsequent builds and drops mismatched scratch. */
    fun setCubemapSize(size: Int) {
        val _ = DynamicCubemap.levelsFor(size)
        if (targetCubemapSize != size) {
            targetCubemapSize = size
            releaseScratch()
        }
    }

    /**
     * Invalidates any in-flight or pending background builds, cancels pending un-installed
     * bootstrap, clears retained scratch arrays, and resets fingerprints.
     */
    fun invalidate() {
        val _ = generation.incrementAndGet()
        pending.set(null)
        requestedFingerprint = null
        installedFingerprint = null
        if (!bootstrapInstalled) {
            val _ = bootstrapGeneration.incrementAndGet()
            pendingBootstrap.set(null)
            bootstrapRequested = false
        }
        releaseScratch()
    }

    /**
     * Shuts down the owned lazy worker thread if idle (or marks it to shut down as soon as the
     * active task completes), while allowing subsequent requests to lazily respawn it.
     */
    fun shutdownIfIdle() {
        if (!ownsExecutor || externalExecutor != null) return
        synchronized(executorLock) {
            val exec = ownedExecutor ?: return
            if (activeTasks.get() == 0) {
                ownedExecutor = null
                shutdownWhenIdle = false
                val _ = exec.shutdownNow()
            } else {
                shutdownWhenIdle = true
            }
        }
    }

    /** Permanently stops the background worker and drops all pending state on teardown or context loss. */
    fun shutdown() {
        shutdownCalled = true
        val _ = generation.incrementAndGet()
        val _ = bootstrapGeneration.incrementAndGet()
        pending.set(null)
        pendingBootstrap.set(null)
        requestedFingerprint = null
        installedFingerprint = null
        bootstrapRequested = false
        bootstrapInstalled = false
        releaseScratch()
        if (ownsExecutor) {
            synchronized(executorLock) {
                shutdownWhenIdle = false
                val exec = ownedExecutor ?: externalExecutor
                ownedExecutor = null
                if (exec != null) {
                    val _ = exec.shutdownNow()
                }
            }
        }
    }

    private fun acquireExecutorForTask(): ExecutorService? {
        if (externalExecutor != null) {
            if (shutdownCalled) return null
            val _ = activeTasks.incrementAndGet()
            return externalExecutor
        }
        synchronized(executorLock) {
            if (shutdownCalled) return null
            shutdownWhenIdle = false
            val exec = ownedExecutor ?: executorFactory().also { ownedExecutor = it }
            val _ = activeTasks.incrementAndGet()
            return exec
        }
    }

    private fun onTaskFinished() {
        val remaining = activeTasks.decrementAndGet()
        if (remaining == 0 && ownsExecutor && externalExecutor == null) {
            synchronized(executorLock) {
                if (shutdownWhenIdle && activeTasks.get() == 0) {
                    val exec = ownedExecutor
                    ownedExecutor = null
                    shutdownWhenIdle = false
                    if (exec != null) {
                        val _ = exec.shutdownNow()
                    }
                }
            }
        }
    }

    internal companion object {
        val DEFAULT_EXECUTOR_FACTORY: () -> ExecutorService = {
            Executors.newSingleThreadExecutor { r ->
                Thread(r, "linkpoint-gles-sky-ibl").apply { isDaemon = true }
            }
        }
    }
}
