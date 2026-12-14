package app.linkpoint.viewer.world

import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import com.google.android.filament.Engine
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Dynamic-sky IBL, step 3 — the reflections cubemap and the skybox, regenerated from the
 * resolved sky asynchronously on a background worker thread.
 *
 * Owns the scene's cubemap Texture and the Skybox built from it. [update] dispatches
 * [DynamicCubemap.generate] (GGX importance-sampled roughness prefiltered cubemap) onto a
 * dedicated single-thread background executor whenever [DynamicSH.fingerprint] moves,
 * returning without blocking the Filament render thread. Once the worker finishes,
 * [pollAndInstall] (called on the render thread) uploads the packed R11F_G11F_B10F faces
 * using pooled native-order direct [ByteBuffer] slabs from [NativeBufferPool] released via
 * Filament upload completion callbacks, and swaps the Texture + Skybox atomically.
 *
 * Stale worker results (superseded by a newer sky fingerprint, [uninstall], or [destroy])
 * are dropped cleanly via monotonic generation gating. All Filament Engine/Texture/Skybox
 * calls remain strictly on the Filament render thread.
 */
class ReflectionsManager(
    initialSkybox: Skybox?,
    private val stagingPool: NativeBufferPool = NativeBufferPool(
        minSlabBytes = NativeBufferPool.DEFAULT_MIN_SLAB_BYTES,
        maxRetainedSlabBytes = 64 * 1024,
        maxTotalRetainedBytes = 512L * 1024L,
    ),
    workerExecutor: ExecutorService? = null,
) {
    /** Environment snapshot paired with a newly installed cubemap for atomic IndirectLight sync. */
    data class InstalledReflections(
        val sample: EnvSample,
        val ambient: FloatArray,
    )

    private val scheduler = AsyncCubemapScheduler(
        executor = workerExecutor ?: Executors.newSingleThreadExecutor { r ->
            Thread(r, "linkpoint-ibl-cubemap").apply { isDaemon = true }
        },
        ownsExecutor = workerExecutor == null,
    )
    private var texture: Texture? = null
    private var retiredTexture: Texture? = null
    private var retiredSkybox: Skybox? = null
    private var skybox: Skybox? = initialSkybox
    private var lastFingerprint: Long? = null
    private var formatChecked = false
    private var formatSupported = false

    /** The live world skybox currently owned by this manager (flat-colour or cubemap), or null after [destroy]. */
    val activeSkybox: Skybox? get() = skybox

    /** The cubemap texture feeding IndirectLight.reflections, or null while unavailable. */
    val reflections: Texture? get() = texture

    /** True once a cubemap skybox has replaced the initial flat-colour skybox. */
    val installed: Boolean get() = texture != null

    /** Cubemap rebuilds since creation (surfaced as WorldStats.reflectionsRebuilds). */
    var rebuilds: Int = 0
        private set

    /**
     * Dispatches asynchronous cubemap generation when the sky fingerprint changes and installs
     * any ready background cubemap on the render thread. Returns true only when a new cubemap
     * and skybox were installed during this call; never blocks the render thread on
     * [DynamicCubemap.generate].
     */
    fun update(
        engine: Engine,
        scene: Scene,
        sample: EnvSample,
        ambient: FloatArray,
        attachToScene: Boolean = true,
    ): Boolean {
        val fp = DynamicSH.fingerprint(
            sample.shIrradiance,
            DynamicSH.iblIntensity(ambient, sample.sky.reflectionProbeAmbiance),
        )
        if (!formatChecked) {
            formatSupported = Texture.isTextureFormatSupported(engine, Texture.InternalFormat.R11F_G11F_B10F)
            formatChecked = true
        }
        if (!formatSupported) return false
        if (fp != lastFingerprint) {
            val _ = scheduler.request(fp, sample, ambient)
        }
        return pollAndInstall(engine, scene, attachToScene = attachToScene) != null
    }

    /**
     * Polls for a completed background cubemap matching the latest requested generation and
     * installs it atomically on the Filament render thread. Returns [InstalledReflections]
     * when a new Texture + Skybox was installed so the caller can update water bindings and
     * [IndirectLightManager] on the same frame before calling [destroyRetired]. When
     * [attachToScene] is false (e.g. while a studio backdrop overrides the world sky),
     * `scene.skybox` is left untouched while [activeSkybox] still tracks the live world skybox.
     */
    fun pollAndInstall(
        engine: Engine,
        scene: Scene,
        attachToScene: Boolean = true,
    ): InstalledReflections? {
        val ready = scheduler.takeReady() ?: return null
        val newTexture = buildTexture(engine, ready.cubemap)
        if (newTexture == null) {
            scheduler.clearRequestedOnFailure(ready.fingerprint)
            return null
        }
        val newSkybox = try {
            Skybox.Builder().environment(newTexture).showSun(false).build(engine)
        } catch (_: Exception) {
            engine.destroyTexture(newTexture)
            scheduler.clearRequestedOnFailure(ready.fingerprint)
            return null
        }
        // Install: point the scene at the new skybox first (when not overridden by
        // Studio Backdrop), then retire the old skybox + texture pair. Destruction
        // is deferred until consumers (water, IndirectLight) have switched to the
        // new texture and the caller runs destroyRetired(engine); a further
        // install flushes the previously retired pair first (mirror cycle 575,
        // Apple D93.2 retired-skybox contract).
        val oldSkybox = skybox
        val oldTexture = texture
        skybox = newSkybox
        texture = newTexture
        if (attachToScene) scene.skybox = newSkybox
        retiredSkybox?.let { engine.destroySkybox(it) }
        retiredTexture?.let { engine.destroyTexture(it) }
        retiredSkybox = oldSkybox
        retiredTexture = oldTexture
        lastFingerprint = ready.fingerprint
        scheduler.markInstalled(ready.fingerprint)
        rebuilds++
        return InstalledReflections(ready.sample, ready.ambient)
    }

    /** Destroys a replaced reflections skybox + cubemap once all consumers have rebound. */
    fun destroyRetired(engine: Engine) {
        retiredSkybox?.let { engine.destroySkybox(it) }
        retiredSkybox = null
        retiredTexture?.let { engine.destroyTexture(it) }
        retiredTexture = null
    }

    /**
     * Flag-off path (design §6 "Dynamic sky lighting"): invalidates any in-flight background
     * cubemap build, tears the cubemap skybox and its texture down, and installs a fresh
     * flat-colour skybox from [sky] (Lighting.sky), exposed via [activeSkybox] so the caller
     * can keep calling setColor on it while the flag is off. Resets the fingerprint, so the
     * next [update] after the flag comes back on rebuilds from scratch. The manager keeps
     * owning the flat skybox: a later [update] retires it when the first cubemap skybox
     * installs, exactly as it did the WorldRenderer's original flat skybox. When
     * [attachToScene] is false (e.g. while a studio backdrop overrides the world sky),
     * `scene.skybox` is left untouched.
     */
    fun uninstall(engine: Engine, scene: Scene, sky: FloatArray, attachToScene: Boolean = true) {
        scheduler.invalidate()
        val flat = Skybox.Builder().color(sky[0], sky[1], sky[2], 1f).build(engine)
        val oldSkybox = skybox
        val oldTexture = texture
        skybox = flat
        texture = null
        if (attachToScene) scene.skybox = flat
        oldSkybox?.let { engine.destroySkybox(it) }
        oldTexture?.let { engine.destroyTexture(it) }
        destroyRetired(engine)
        lastFingerprint = null
    }

    /**
     * Uploads one generated cubemap as a mip-mapped SAMPLER_CUBEMAP texture, acquiring
     * reusable direct [ByteBuffer] slabs from [stagingPool] and releasing each slab through
     * Filament's upload completion callback. Returns null on any failure, destroying a
     * half-built texture first; never throws.
     */
    private fun buildTexture(engine: Engine, cubemap: DynamicCubemap.Cubemap): Texture? {
        val texture = try {
            Texture.Builder()
                .width(cubemap.size).height(cubemap.size).levels(cubemap.levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.R11F_G11F_B10F)
                .usage(Texture.Usage.SAMPLEABLE)
                .build(engine)
        } catch (_: Exception) {
            return null
        }
        try {
            uploadCubemapFaces(cubemap, stagingPool) { level, face, size, buf, onComplete ->
                texture.uploadImage(
                    engine, level, 0, 0, face, size, size, 1,
                    buf,
                    Texture.Format.RGB, Texture.Type.UINT_10F_11F_11F_REV,
                    callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                    callback = onComplete,
                )
            }
        } catch (_: Exception) {
            engine.destroyTexture(texture)
            return null
        }
        return texture
    }

    fun destroy(engine: Engine, scene: Scene) {
        scheduler.shutdown()
        scene.skybox = null
        skybox?.let { engine.destroySkybox(it) }
        skybox = null
        texture?.let { engine.destroyTexture(it) }
        texture = null
        destroyRetired(engine)
        lastFingerprint = null
    }

    companion object {
        private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

        /**
         * Packs and uploads every mip/face of [cubemap] using slabs borrowed from [stagingPool],
         * releasing each slab when [uploadFace]'s completion callback fires (or immediately on
         * throw). Pure JVM helper so unit tests can verify zero-allocation slab reuse after warmup.
         */
        internal fun uploadCubemapFaces(
            cubemap: DynamicCubemap.Cubemap,
            stagingPool: NativeBufferPool,
            uploadFace: (level: Int, face: Int, size: Int, buffer: ByteBuffer, onComplete: Runnable) -> Unit,
        ) {
            for (level in 0 until cubemap.levels) {
                val size = cubemap.levelSize(level)
                val bytes = cubemap.faceBytes(level)
                for (face in 0 until DynamicCubemap.FACE_COUNT) {
                    val buf = stagingPool.acquire(bytes)
                    var handedOff = false
                    try {
                        val _ = cubemap.packFaceInto(level, face, buf)
                        val releaseCallback = Runnable { stagingPool.release(buf) }
                        uploadFace(level, face, size, buf, releaseCallback)
                        handedOff = true
                    } finally {
                        if (!handedOff) stagingPool.release(buf)
                    }
                }
            }
        }
    }
}

/**
 * Generation-gated background scheduler for [DynamicCubemap.generate], separated from Filament
 * handles so JVM unit tests can verify non-blocking dispatch and stale-result dropping.
 */
internal class AsyncCubemapScheduler(
    private val executor: ExecutorService,
    private val ownsExecutor: Boolean = false,
    private val generator: (Sky, SkyState) -> DynamicCubemap.Cubemap = { sky, state ->
        DynamicCubemap.generate(sky, state)
    },
) {
    internal data class ReadyCubemap(
        val generation: Long,
        val fingerprint: Long,
        val cubemap: DynamicCubemap.Cubemap,
        val sample: EnvSample,
        val ambient: FloatArray,
    )

    private val generation = AtomicLong(0L)
    private val pendingResult = AtomicReference<ReadyCubemap?>(null)

    @Volatile private var requestedFingerprint: Long? = null

    @Volatile private var installedFingerprint: Long? = null

    /**
     * Submits a background cubemap build for [fingerprint] unless it is already installed or
     * in flight. Returns true when a new worker job was enqueued.
     */
    fun request(fingerprint: Long, sample: EnvSample, ambient: FloatArray): Boolean {
        if (fingerprint == installedFingerprint || fingerprint == requestedFingerprint) return false
        val gen = generation.incrementAndGet()
        requestedFingerprint = fingerprint
        pendingResult.set(null)
        val ambientCopy = ambient.copyOf()
        try {
            executor.execute {
                if (generation.get() != gen) return@execute
                val cubemap = try {
                    generator(sample.sky, sample.state)
                } catch (_: Exception) {
                    if (generation.get() == gen && requestedFingerprint == fingerprint) {
                        requestedFingerprint = null
                    }
                    return@execute
                }
                if (generation.get() != gen) return@execute
                pendingResult.set(ReadyCubemap(gen, fingerprint, cubemap, sample, ambientCopy))
            }
        } catch (_: Exception) {
            if (requestedFingerprint == fingerprint) requestedFingerprint = null
            return false
        }
        return true
    }

    /**
     * Atomically consumes a completed worker result if and only if its generation and
     * fingerprint still match the latest request; stale results are dropped cleanly.
     */
    fun takeReady(): ReadyCubemap? {
        val ready = pendingResult.getAndSet(null) ?: return null
        if (ready.generation != generation.get() || ready.fingerprint != requestedFingerprint) {
            return null
        }
        return ready
    }

    fun markInstalled(fingerprint: Long) {
        installedFingerprint = fingerprint
    }

    fun clearRequestedOnFailure(fingerprint: Long) {
        if (requestedFingerprint == fingerprint) {
            requestedFingerprint = null
        }
    }

    fun invalidate() {
        val _ = generation.incrementAndGet()
        pendingResult.set(null)
        requestedFingerprint = null
        installedFingerprint = null
    }

    fun shutdown() {
        invalidate()
        if (ownsExecutor) {
            val _ = executor.shutdownNow()
        }
    }
}
