package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.DynamicCubemap
import app.linkpoint.core.env.DynamicSH
import app.linkpoint.core.env.EnvSample
import app.linkpoint.core.env.Sky
import app.linkpoint.core.env.SkyState
import app.linkpoint.core.scene.RenderTierPolicy
import com.google.android.filament.Engine
import com.google.android.filament.Renderer
import com.google.android.filament.Scene
import com.google.android.filament.Skybox
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.util.concurrent.Executor
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * Dynamic-sky IBL, step 3 — the reflections cubemap and the skybox, regenerated from the
 * resolved sky asynchronously on a background worker thread.
 *
 * Owns the scene's cubemap Texture and the Skybox built from it. [update] dispatches
 * [DynamicCubemap.generate] (GGX importance-sampled roughness prefiltered cubemap) onto a
 * dedicated single-thread background executor whenever [DynamicSH.fingerprint] moves,
 * returning without blocking the Filament render thread. On the worker thread, all 7 mip
 * levels are packed contiguously (6 faces per level) into pooled native-order direct
 * [ByteBuffer] slabs from [NativeBufferPool]. Once the worker finishes, [pollAndInstall]
 * (called on the render thread) submits one contiguous 6-face upload per mip level (7 total)
 * with Filament upload completion callbacks returning each slab to [NativeBufferPool], and
 * swaps the Texture + Skybox atomically.
 *
 * Stale worker results (superseded by a newer sky fingerprint, [uninstall], or [destroy])
 * are dropped cleanly via monotonic generation gating and immediately return their pooled
 * slabs. All Filament Engine/Texture/Skybox calls remain strictly on the Filament render thread.
 */
internal class ReflectionsManager(
    initialSkybox: Skybox?,
    private val stagingPool: NativeBufferPool = NativeBufferPool(
        minSlabBytes = NativeBufferPool.DEFAULT_MIN_SLAB_BYTES,
        maxRetainedSlabBytes = DEFAULT_MAX_RETAINED_SLAB_BYTES,
        maxTotalRetainedBytes = 512L * 1024L,
    ),
    workerExecutor: ExecutorService? = null,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
    private val gpuPrefilterPass: CubemapGgxPrefilterPass? = null,
    private val allowGpuPrefilter: Boolean = true,
    initialCubemapSize: Int = DynamicCubemap.BASE_SIZE,
    private val onAbortPendingPrefilter: (() -> Unit)? = null,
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
        stagingPool = stagingPool,
        ownsExecutor = workerExecutor == null,
        initialCubemapSize = initialCubemapSize,
    )

    internal val cubemapScheduler: AsyncCubemapScheduler get() = scheduler
    internal val activeCubemapSize: Int get() = scheduler.activeCubemapSize
    internal val hasRetainedScratch: Boolean get() = scheduler.hasRetainedScratch
    internal val hasPendingResult: Boolean get() = scheduler.hasPendingResult
    internal val hasPendingGpuPrefilterWork: Boolean
        get() = pendingPrefilter != null || scheduler.hasPendingLevel0Result
    private var texture: Texture? = null
    private var activeTextureBytes: Long = 0L
    private var retiredTexture: Texture? = null
    private var retiredTextureBytes: Long = 0L
    private var retiredSkybox: Skybox? = null
    private var skybox: Skybox? = initialSkybox
    private var lastFingerprint: Long? = null
    private var formatChecked = false
    private var formatSupported = false
    private var formatMipmappable = false
    private var gpuPrefilterFailed = false

    private fun canUseGpuPrefilter(): Boolean = shouldUseGpuPrefilter(
        allowGpuPrefilter = allowGpuPrefilter,
        gpuPrefilterFailed = gpuPrefilterFailed,
        formatMipmappable = formatMipmappable,
        passAvailable = gpuPrefilterPass?.isAvailable == true,
    )

    /** The live world skybox currently owned by this manager (flat-colour or cubemap), or null after [destroy]. */
    val activeSkybox: Skybox? get() = skybox

    /** The cubemap texture feeding IndirectLight.reflections, or null while unavailable. */
    val reflections: Texture? get() = texture

    /** True once a cubemap skybox has replaced the initial flat-colour skybox. */
    val installed: Boolean get() = texture != null

    /** Estimated GPU bytes for currently resident live and retired sky reflection cubemaps. */
    val estimatedGpuBytes: Long
        get() = (activeTextureBytes + retiredTextureBytes).coerceAtLeast(0L)

    /** Cubemap rebuilds since creation (surfaced as WorldStats.reflectionsRebuilds). */
    var rebuilds: Int = 0
        private set

    /**
     * Dispatches asynchronous cubemap generation when the sky fingerprint changes and installs
     * any ready background cubemap on the render thread. Returns true only when a new cubemap
     * and skybox were installed during this call; never blocks the render thread on
     * [DynamicCubemap.generate]. When [allowRebuild] is false (e.g. Battery Saver, GPU overload,
     * thermal throttling, or `CONSERVE` budget tier), returns false immediately without dispatching
     * new worker rebuilds or 7-mip uploads while keeping the last installed cubemap and skybox
     * bound.
     */
    fun update(
        engine: Engine,
        scene: Scene,
        sample: EnvSample,
        ambient: FloatArray,
        attachToScene: Boolean = true,
        allowRebuild: Boolean = true,
    ): Boolean {
        if (!allowRebuild) return false
        val fp = DynamicSH.fingerprint(
            sample.shIrradiance,
            DynamicSH.iblIntensity(ambient, sample.sky.reflectionProbeAmbiance),
        )
        if (!formatChecked) {
            formatSupported = Texture.isTextureFormatSupported(engine, Texture.InternalFormat.R11F_G11F_B10F)
            formatMipmappable = formatSupported &&
                runCatching {
                    Texture.isTextureFormatMipmappable(engine, Texture.InternalFormat.R11F_G11F_B10F)
                }.getOrDefault(false)
            formatChecked = true
        }
        if (!formatSupported) return false
        if (fp != lastFingerprint) {
            val _ = scheduler.request(
                fp,
                sample,
                ambient,
                allowRebuild = allowRebuild,
                level0Only = canUseGpuPrefilter(),
            )
        }
        return pollAndInstall(engine, scene, attachToScene = attachToScene) != null
    }

    private class PendingSkyPrefilter(
        val fingerprint: Long,
        val sample: EnvSample,
        val ambient: FloatArray,
        val sourceTexture: Texture,
        val session: CubemapGgxPrefilterPass.PrefilterSession,
        var nextLevel: Int = 0,
    )

    private var pendingPrefilter: PendingSkyPrefilter? = null

    /**
     * Polls for a completed background cubemap matching the latest requested generation and
     * installs it atomically on the Filament render thread. Returns [InstalledReflections]
     * when a new Texture + Skybox was installed so the caller can update water bindings and
     * [IndirectLightManager] on the same frame before calling [destroyRetired]. When
     * [attachToScene] is false (e.g. while a studio backdrop overrides the world sky),
     * `scene.skybox` is left untouched while [activeSkybox] still tracks the live world skybox.
     *
     * When [renderer] is non-null (called inside `renderer.beginFrame` / `renderer.endFrame`),
     * level-0-only worker results are uploaded into a temporary `GEN_MIPMAPPABLE` source cubemap
     * and GPU GGX-prefiltered incrementally (1 mip level / 6 faces per frame) via
     * [CubemapGgxPrefilterPass] so sky rebuilds never saturate a single GPU command buffer; when
     * [renderer] is null, level-0-only results remain queued until the render-frame pass runs.
     */
    fun pollAndInstall(
        engine: Engine,
        scene: Scene,
        attachToScene: Boolean = true,
        renderer: Renderer? = null,
    ): InstalledReflections? {
        val ready = scheduler.takeReady(allowLevel0Only = renderer != null)
        val installedFingerprint: Long
        val installedSample: EnvSample
        val installedAmbient: FloatArray
        val newTexture: Texture
        val newTextureBytes: Long
        if (ready != null && !ready.level0Only) {
            abortPendingPrefilter(engine)
            newTexture = buildTexture(engine, ready, renderer) ?: run {
                scheduler.clearRequestedOnFailure(ready.fingerprint)
                return null
            }
            newTextureBytes = estimateCubemapGpuBytes(ready.size, ready.levels)
            installedFingerprint = ready.fingerprint
            installedSample = ready.sample
            installedAmbient = ready.ambient
        } else {
            if (ready != null && ready.level0Only) {
                abortPendingPrefilter(engine)
                val started = startGpuPrefilterSession(engine, ready, renderer)
                if (started == null) {
                    scheduler.clearRequestedOnFailure(ready.fingerprint)
                    val _ = scheduler.request(
                        ready.fingerprint,
                        ready.sample,
                        ready.ambient,
                        allowRebuild = true,
                        level0Only = false,
                    )
                    return null
                }
                pendingPrefilter = started
            }
            val activePrefilter = pendingPrefilter ?: return null
            if (renderer == null) return null
            val prefilterPass = gpuPrefilterPass
            if (!allowGpuPrefilter || prefilterPass == null || !prefilterPass.isAvailable || gpuPrefilterFailed) {
                abortPendingPrefilter(engine)
                scheduler.clearRequestedOnFailure(activePrefilter.fingerprint)
                val _ = scheduler.request(
                    activePrefilter.fingerprint,
                    activePrefilter.sample,
                    activePrefilter.ambient,
                    allowRebuild = true,
                    level0Only = false,
                )
                return null
            }
            val rendered = prefilterPass.renderMipLevel(
                renderer = renderer,
                session = activePrefilter.session,
                level = activePrefilter.nextLevel,
            )
            if (!rendered) {
                abortPendingPrefilter(engine)
                gpuPrefilterFailed = true
                scheduler.clearRequestedOnFailure(activePrefilter.fingerprint)
                val _ = scheduler.request(
                    activePrefilter.fingerprint,
                    activePrefilter.sample,
                    activePrefilter.ambient,
                    allowRebuild = true,
                    level0Only = false,
                )
                return null
            }
            activePrefilter.nextLevel++
            if (activePrefilter.nextLevel < activePrefilter.session.levels) {
                return null
            }
            pendingPrefilter = null
            prefilterPass.finishSession(activePrefilter.session)
            // Always defer-retire the temporary source cubemap because uploadImage / generateMipmaps /
            // prefilter draws have queued GPU work referencing it on recent frames.
            retireTexture(engine, activePrefilter.sourceTexture)
            newTexture = activePrefilter.session.destCubemap
            newTextureBytes = estimateCubemapGpuBytes(activePrefilter.session.size, activePrefilter.session.levels)
            installedFingerprint = activePrefilter.fingerprint
            installedSample = activePrefilter.sample
            installedAmbient = activePrefilter.ambient
        }
        val newSkybox = buildSkyboxOrRetire(
            newTexture = newTexture,
            buildSkybox = { Skybox.Builder().environment(it).showSun(false).build(engine) },
            retireTexture = { retireTexture(engine, it) },
            onFailure = { scheduler.clearRequestedOnFailure(installedFingerprint) },
        ) ?: return null
        // Install: point the scene at the new skybox first (when not overridden by
        // Studio Backdrop), then retire the old skybox + texture pair. Destruction
        // is deferred until consumers (water, IndirectLight) have switched to the
        // new texture and the caller runs destroyRetired(engine); a further
        // install flushes the previously retired pair first (mirror cycle 575,
        // Apple D93.2 retired-skybox contract).
        val oldSkybox = skybox
        val oldTexture = texture
        val oldTextureBytes = activeTextureBytes
        skybox = newSkybox
        texture = newTexture
        activeTextureBytes = newTextureBytes
        if (attachToScene) scene.skybox = newSkybox
        retiredSkybox?.let { engine.destroySkybox(it) }
        retiredTexture?.let {
            if (textureDestroyer != null) {
                textureDestroyer.enqueue(it)
            } else {
                engine.destroyTexture(it)
            }
        }
        retiredSkybox = oldSkybox
        retiredTexture = oldTexture
        retiredTextureBytes = if (oldTexture != null) oldTextureBytes else 0L
        lastFingerprint = installedFingerprint
        scheduler.markInstalled(installedFingerprint)
        rebuilds++
        return InstalledReflections(installedSample, installedAmbient)
    }

    /**
     * Aborts any in-flight GPU GGX sky prefilter session, drops queued worker staging slabs,
     * and releases worker [DynamicCubemap.Scratch] arrays. When [aggressive] is true, also clears
     * retained slabs in [stagingPool]. Keeps the currently installed skybox and cubemap bound.
     */
    fun trimMemory(engine: Engine?, aggressive: Boolean) {
        abortPendingPrefilter(engine)
        scheduler.cancelPendingAndReleaseScratch()
        DynamicCubemap.trimMemory(aggressive)
        if (aggressive) {
            stagingPool.clear()
        }
    }

    /**
     * Applies a runtime [DeviceTier] transition on the Filament render thread: aborts any
     * in-flight GPU GGX sky prefilter session, drops queued worker results, releases worker
     * [DynamicCubemap.Scratch] arrays, drops oversized [DynamicCubemap] static lookup tables,
     * and updates the active sky cubemap base resolution from [RenderTierPolicy.forTier].
     */
    fun updateDeviceTier(engine: Engine?, tier: DeviceTier) {
        abortPendingPrefilter(engine)
        scheduler.cancelPendingAndReleaseScratch()
        val nextSize = RenderTierPolicy.forTier(tier).skyCubemapSize
        scheduler.setCubemapSize(nextSize)
        DynamicCubemap.trimForMaxCubemapSize(nextSize)
    }

    /** Abort any in-flight GPU GGX sky prefilter session (e.g., before unloading `probe_ggx_prefilter`). */
    internal fun abortPendingGpuPrefilter(engine: Engine) {
        abortPendingPrefilter(engine)
    }

    private fun abortPendingPrefilter(engine: Engine?) {
        onAbortPendingPrefilter?.invoke()
        val active = pendingPrefilter ?: return
        pendingPrefilter = null
        gpuPrefilterPass?.finishSession(active.session)
        if (engine != null) {
            retireTexture(engine, active.sourceTexture)
            if (active.session.renderSubmitted) {
                retireTexture(engine, active.session.destCubemap)
            } else {
                destroyTextureImmediately(engine, active.session.destCubemap)
            }
        }
    }

    /** Destroys a replaced reflections skybox + cubemap once all consumers have rebound. */
    fun destroyRetired(engine: Engine) {
        retiredSkybox?.let { engine.destroySkybox(it) }
        retiredSkybox = null
        retiredTexture?.let {
            if (textureDestroyer != null) {
                textureDestroyer.enqueue(it)
            } else {
                engine.destroyTexture(it)
            }
        }
        retiredTexture = null
        retiredTextureBytes = 0L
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
        abortPendingPrefilter(engine)
        val flat = Skybox.Builder().color(sky[0], sky[1], sky[2], 1f).build(engine)
        val oldSkybox = skybox
        val oldTexture = texture
        skybox = flat
        texture = null
        activeTextureBytes = 0L
        if (attachToScene) scene.skybox = flat
        oldSkybox?.let { engine.destroySkybox(it) }
        oldTexture?.let {
            if (textureDestroyer != null) {
                textureDestroyer.enqueue(it)
            } else {
                engine.destroyTexture(it)
            }
        }
        destroyRetired(engine)
        lastFingerprint = null
    }

    /**
     * Uploads one worker-packed cubemap as a mip-mapped SAMPLER_CUBEMAP texture, submitting
     * one contiguous 6-face direct [ByteBuffer] slab per mip level (`zOffset = 0`, `depth = 6`)
     * and releasing each slab through Filament's upload completion callback. When [ready] is
     * level-0-only and [renderer] is provided inside a frame window, uploads level 0 into a
     * temporary `GEN_MIPMAPPABLE` source cubemap, generates its box mip chain, runs GPU GGX
     * prefiltering via [CubemapGgxPrefilterPass], and retires the temporary source cubemap.
     * Returns null on any failure, releasing unsubmitted slabs and cleaning up textures; never throws.
     */
    private fun buildTexture(
        engine: Engine,
        ready: AsyncCubemapScheduler.ReadyCubemap,
        renderer: Renderer? = null,
    ): Texture? {
        if (ready.level0Only) {
            return buildGpuPrefilteredTexture(engine, ready, renderer)
        }
        val texture = try {
            Texture.Builder()
                .width(ready.size).height(ready.size).levels(ready.levels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.R11F_G11F_B10F)
                .usage(Texture.Usage.DEFAULT)
                .build(engine)
        } catch (_: Exception) {
            ready.releaseBuffers(stagingPool)
            return null
        }
        try {
            uploadCubemapLevels(ready.size, ready.levels, ready.levelBuffers, stagingPool) { level, levelSize, buf, onComplete ->
                texture.uploadImage(
                    engine, level, 0, 0, 0, levelSize, levelSize, DynamicCubemap.FACE_COUNT,
                    buf,
                    Texture.Format.RGB, Texture.Type.UINT_10F_11F_11F_REV,
                    callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                    callback = onComplete,
                )
            }
        } catch (_: Exception) {
            destroyTextureImmediately(engine, texture)
            return null
        }
        return texture
    }

    private fun startGpuPrefilterSession(
        engine: Engine,
        ready: AsyncCubemapScheduler.ReadyCubemap,
        renderer: Renderer?,
    ): PendingSkyPrefilter? {
        val prefilterPass = gpuPrefilterPass
        if (!allowGpuPrefilter || renderer == null || prefilterPass == null || !prefilterPass.isAvailable || gpuPrefilterFailed) {
            ready.releaseBuffers(stagingPool)
            return null
        }
        val targetLevels = DynamicCubemap.levelsFor(ready.size)
        val sourceTexture = try {
            Texture.Builder()
                .width(ready.size).height(ready.size).levels(targetLevels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.R11F_G11F_B10F)
                .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE)
                .build(engine)
        } catch (_: Exception) {
            ready.releaseBuffers(stagingPool)
            gpuPrefilterFailed = true
            return null
        }
        try {
            uploadCubemapLevels(ready.size, 1, ready.levelBuffers, stagingPool) { level, levelSize, buf, onComplete ->
                sourceTexture.uploadImage(
                    engine, level, 0, 0, 0, levelSize, levelSize, DynamicCubemap.FACE_COUNT,
                    buf,
                    Texture.Format.RGB, Texture.Type.UINT_10F_11F_11F_REV,
                    callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                    callback = onComplete,
                )
            }
        } catch (_: Exception) {
            destroyTextureImmediately(engine, sourceTexture)
            gpuPrefilterFailed = true
            return null
        }
        val session = try {
            sourceTexture.generateMipmaps(engine)
            prefilterPass.beginSession(
                sourceCubemap = sourceTexture,
                size = ready.size,
                levels = targetLevels,
                format = Texture.InternalFormat.R11F_G11F_B10F,
            )
        } catch (_: Exception) {
            null
        }
        if (session == null) {
            retireTexture(engine, sourceTexture)
            gpuPrefilterFailed = true
            return null
        }
        return PendingSkyPrefilter(
            fingerprint = ready.fingerprint,
            sample = ready.sample,
            ambient = ready.ambient,
            sourceTexture = sourceTexture,
            session = session,
        )
    }

    private fun buildGpuPrefilteredTexture(
        engine: Engine,
        ready: AsyncCubemapScheduler.ReadyCubemap,
        renderer: Renderer?,
    ): Texture? {
        val prefilterPass = gpuPrefilterPass
        if (!allowGpuPrefilter || renderer == null || prefilterPass == null || !prefilterPass.isAvailable || gpuPrefilterFailed) {
            ready.releaseBuffers(stagingPool)
            return null
        }
        val targetLevels = DynamicCubemap.levelsFor(ready.size)
        val sourceTexture = try {
            Texture.Builder()
                .width(ready.size).height(ready.size).levels(targetLevels)
                .sampler(Texture.Sampler.SAMPLER_CUBEMAP)
                .format(Texture.InternalFormat.R11F_G11F_B10F)
                .usage(Texture.Usage.DEFAULT or Texture.Usage.GEN_MIPMAPPABLE)
                .build(engine)
        } catch (_: Exception) {
            ready.releaseBuffers(stagingPool)
            gpuPrefilterFailed = true
            return null
        }
        try {
            uploadCubemapLevels(ready.size, 1, ready.levelBuffers, stagingPool) { level, levelSize, buf, onComplete ->
                sourceTexture.uploadImage(
                    engine, level, 0, 0, 0, levelSize, levelSize, DynamicCubemap.FACE_COUNT,
                    buf,
                    Texture.Format.RGB, Texture.Type.UINT_10F_11F_11F_REV,
                    callbackExecutor = DIRECT_CALLBACK_EXECUTOR,
                    callback = onComplete,
                )
            }
        } catch (_: Exception) {
            destroyTextureImmediately(engine, sourceTexture)
            gpuPrefilterFailed = true
            return null
        }
        val prefiltered = try {
            sourceTexture.generateMipmaps(engine)
            prefilterPass.prefilter(
                renderer = renderer,
                sourceCubemap = sourceTexture,
                size = ready.size,
                levels = targetLevels,
                format = Texture.InternalFormat.R11F_G11F_B10F,
            )
        } catch (_: Exception) {
            null
        }
        // Always defer-retire the temporary source cubemap because uploadImage / generateMipmaps /
        // prefilter draws have queued GPU work referencing it on the current frame.
        retireTexture(engine, sourceTexture)
        if (prefiltered == null) {
            gpuPrefilterFailed = true
            return null
        }
        return prefiltered
    }

    private fun retireTexture(engine: Engine, texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.enqueue(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    private fun destroyTextureImmediately(engine: Engine, texture: Texture) {
        if (textureDestroyer != null) {
            textureDestroyer.destroyImmediately(texture)
        } else {
            engine.destroyTexture(texture)
        }
    }

    fun destroy(engine: Engine, scene: Scene) {
        scheduler.shutdown()
        abortPendingPrefilter(engine)
        scene.skybox = null
        skybox?.let { engine.destroySkybox(it) }
        skybox = null
        texture?.let {
            if (textureDestroyer != null) {
                textureDestroyer.destroyImmediately(it)
            } else {
                engine.destroyTexture(it)
            }
        }
        texture = null
        activeTextureBytes = 0L
        retiredSkybox?.let { engine.destroySkybox(it) }
        retiredSkybox = null
        retiredTexture?.let {
            if (textureDestroyer != null) {
                textureDestroyer.destroyImmediately(it)
            } else {
                engine.destroyTexture(it)
            }
        }
        retiredTexture = null
        retiredTextureBytes = 0L
        lastFingerprint = null
    }

    /**
     * Emergency teardown used when Filament's backend thread is wedged (`flushAndWait` timed out):
     * stops the background cubemap worker thread and clears Kotlin references without enqueuing
     * native `Engine.destroy*` commands onto the stalled Filament command stream.
     */
    fun shutdownWorkerOnly() {
        scheduler.shutdown()
        pendingPrefilter = null
        skybox = null
        texture = null
        activeTextureBytes = 0L
        retiredSkybox = null
        retiredTexture = null
        retiredTextureBytes = 0L
        lastFingerprint = null
    }

    companion object {
        internal const val DEFAULT_MAX_RETAINED_SLAB_BYTES = 128 * 1024
        private val DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

        /**
         * Estimates resident GPU bytes for a 6-face `R11F_G11F_B10F` (4 bytes/texel) mipmapped
         * cubemap with base edge [size] and [levels] mip levels.
         */
        internal fun estimateCubemapGpuBytes(size: Int, levels: Int): Long {
            if (size <= 0 || levels <= 0) return 0L
            var total = 0L
            var dim = size
            repeat(levels) {
                total += dim.toLong() * dim.toLong() * DynamicCubemap.FACE_COUNT.toLong() * 4L
                dim = (dim shr 1).coerceAtLeast(1)
            }
            return total
        }

        /**
         * Builds a skybox from [newTexture] via [buildSkybox], or on any [Exception] defers
         * retirement of [newTexture] via [retireTexture] (so in-flight GPU prefilter passes or
         * async uploads finish before native destruction) and invokes [onFailure] before returning
         * `null`.
         */
        internal inline fun <T : Any, S : Any> buildSkyboxOrRetire(
            newTexture: T,
            buildSkybox: (T) -> S,
            retireTexture: (T) -> Unit,
            onFailure: () -> Unit,
        ): S? = try {
            buildSkybox(newTexture)
        } catch (_: Exception) {
            retireTexture(newTexture)
            onFailure()
            null
        }

        /**
         * Pure-Kotlin gate for whether [ReflectionsManager] may run GPU-side
         * `Texture.generateMipmaps` + [CubemapGgxPrefilterPass.prefilter] on the active backend.
         * Software OpenGL ES renderers pass [allowGpuPrefilter] = `false` so sky reflections fall
         * back to the async CPU `DynamicCubemap.generate` worker instead of executing 42
         * floating-point cubemap prefilter passes in one frame on SwiftShader.
         */
        internal fun shouldUseGpuPrefilter(
            allowGpuPrefilter: Boolean,
            gpuPrefilterFailed: Boolean,
            formatMipmappable: Boolean,
            passAvailable: Boolean,
        ): Boolean = allowGpuPrefilter && !gpuPrefilterFailed && formatMipmappable && passAvailable

        /**
         * Submits pre-packed per-level contiguous 6-face slabs to [uploadLevel], releasing each
         * slab back to [stagingPool] when its completion callback fires (or immediately in
         * `finally` for any slabs not yet handed off if [uploadLevel] throws). Pure JVM helper
         * so unit tests can verify 7-upload batching and zero-allocation slab reuse after warmup.
         */
        internal fun uploadCubemapLevels(
            size: Int,
            levels: Int,
            levelBuffers: Array<ByteBuffer>,
            stagingPool: NativeBufferPool,
            uploadLevel: (level: Int, levelSize: Int, buffer: ByteBuffer, onComplete: Runnable) -> Unit,
        ) {
            var uploadedCount = 0
            try {
                for (level in 0 until levels) {
                    val levelSize = size shr level
                    val buf = levelBuffers[level]
                    val releaseCallback = Runnable { stagingPool.release(buf) }
                    uploadLevel(level, levelSize, buf, releaseCallback)
                    uploadedCount = level + 1
                }
            } finally {
                for (level in uploadedCount until levels) {
                    stagingPool.release(levelBuffers[level])
                }
            }
        }
    }
}

/**
 * Generation-gated background scheduler for [DynamicCubemap.generate] and contiguous per-level
 * R11F_G11F_B10F packing, separated from Filament handles so JVM unit tests can verify
 * non-blocking dispatch, worker-thread packing, pooled slab reuse, and stale-result dropping.
 */
internal class AsyncCubemapScheduler(
    private val executor: ExecutorService,
    private val stagingPool: NativeBufferPool = NativeBufferPool(
        minSlabBytes = NativeBufferPool.DEFAULT_MIN_SLAB_BYTES,
        maxRetainedSlabBytes = ReflectionsManager.DEFAULT_MAX_RETAINED_SLAB_BYTES,
        maxTotalRetainedBytes = 512L * 1024L,
    ),
    private val ownsExecutor: Boolean = false,
    private val generator: ((Sky, SkyState) -> DynamicCubemap.Cubemap)? = null,
    private val level0Generator: ((Sky, SkyState) -> DynamicCubemap.Cubemap)? = null,
    initialCubemapSize: Int = DynamicCubemap.BASE_SIZE,
) {
    internal class ReadyCubemap(
        val generation: Long,
        val fingerprint: Long,
        val size: Int,
        val levels: Int,
        val levelBuffers: Array<ByteBuffer>,
        val sample: EnvSample,
        val ambient: FloatArray,
        val level0Only: Boolean = false,
    ) {
        private val released = AtomicBoolean(false)

        fun releaseBuffers(pool: NativeBufferPool) {
            if (released.compareAndSet(false, true)) {
                for (buf in levelBuffers) {
                    pool.release(buf)
                }
            }
        }
    }

    private val generation = AtomicLong(0L)
    private val pendingResult = AtomicReference<ReadyCubemap?>(null)
    private val scratchHolder = AtomicReference<DynamicCubemap.Scratch?>(null)
    private val scratchEpoch = AtomicLong(0L)

    @Volatile private var cubemapSize: Int = initialCubemapSize

    @Volatile private var requestedFingerprint: Long? = null

    @Volatile private var installedFingerprint: Long? = null

    internal val activeCubemapSize: Int get() = cubemapSize
    internal val hasRetainedScratch: Boolean get() = scratchHolder.get() != null
    internal val retainedScratchSize: Int? get() = scratchHolder.get()?.size
    internal val retainedScratchLevel0Only: Boolean? get() = scratchHolder.get()?.level0Only
    internal val hasPendingResult: Boolean get() = pendingResult.get() != null
    internal val hasPendingLevel0Result: Boolean get() = pendingResult.get()?.level0Only == true

    /**
     * Submits a background cubemap build + per-level pack for [fingerprint] unless [allowRebuild]
     * is false or it is already installed or in flight. Returns true when a new worker job was
     * enqueued.
     */
    fun request(
        fingerprint: Long,
        sample: EnvSample,
        ambient: FloatArray,
        allowRebuild: Boolean = true,
        level0Only: Boolean = false,
    ): Boolean {
        if (!allowRebuild) return false
        if (fingerprint == installedFingerprint || fingerprint == requestedFingerprint) return false
        val gen = generation.incrementAndGet()
        val targetSize = cubemapSize
        val lookupGeneration = DynamicCubemap.captureLookupGeneration()
        requestedFingerprint = fingerprint
        pendingResult.getAndSet(null)?.releaseBuffers(stagingPool)
        val ambientCopy = ambient.copyOf()
        try {
            executor.execute {
                if (generation.get() != gen) return@execute
                val customGenerator = if (level0Only) level0Generator else generator
                var workerScratch: DynamicCubemap.Scratch? = null
                var checkedOutEpoch = 0L
                val ready = try {
                    val cubemap = try {
                        if (customGenerator != null) {
                            customGenerator(sample.sky, sample.state)
                        } else {
                            checkedOutEpoch = scratchEpoch.get()
                            val existing = scratchHolder.getAndSet(null)
                            val scratch = if (
                                existing != null &&
                                existing.size == targetSize &&
                                existing.level0Only == level0Only
                            ) {
                                existing
                            } else {
                                DynamicCubemap.Scratch(size = targetSize, level0Only = level0Only)
                            }
                            workerScratch = scratch
                            if (level0Only) {
                                DynamicCubemap.generateLevel0(sample.sky, sample.state, scratch, lookupGeneration)
                            } else {
                                DynamicCubemap.generate(sample.sky, sample.state, scratch, lookupGeneration)
                            }
                        }
                    } catch (_: Exception) {
                        if (generation.get() == gen && requestedFingerprint == fingerprint) {
                            requestedFingerprint = null
                        }
                        return@execute
                    }
                    if (generation.get() != gen) return@execute
                    val packedBuffers = arrayOfNulls<ByteBuffer>(cubemap.levels)
                    var packedCount = 0
                    try {
                        for (level in 0 until cubemap.levels) {
                            if (generation.get() != gen) {
                                releasePartial(packedBuffers, packedCount)
                                return@execute
                            }
                            val buf = stagingPool.acquire(cubemap.levelBytes(level))
                            packedBuffers[level] = buf
                            packedCount++
                            val _ = cubemap.packLevelInto(level, buf)
                        }
                    } catch (e: Throwable) {
                        releasePartial(packedBuffers, packedCount)
                        if (e is Exception) {
                            if (generation.get() == gen && requestedFingerprint == fingerprint) {
                                requestedFingerprint = null
                            }
                            return@execute
                        }
                        throw e
                    }
                    ReadyCubemap(
                        generation = gen,
                        fingerprint = fingerprint,
                        size = cubemap.size,
                        levels = cubemap.levels,
                        levelBuffers = Array(cubemap.levels) { packedBuffers[it]!! },
                        sample = sample,
                        ambient = ambientCopy,
                        level0Only = level0Only,
                    )
                } finally {
                    if (workerScratch != null && scratchEpoch.get() == checkedOutEpoch) {
                        val _ = scratchHolder.compareAndSet(null, workerScratch)
                    }
                }
                if (generation.get() != gen) {
                    ready.releaseBuffers(stagingPool)
                    return@execute
                }
                val previous = pendingResult.getAndSet(ready)
                previous?.releaseBuffers(stagingPool)
                if (generation.get() != gen && pendingResult.compareAndSet(ready, null)) {
                    ready.releaseBuffers(stagingPool)
                }
            }
        } catch (_: Exception) {
            if (requestedFingerprint == fingerprint) requestedFingerprint = null
            return false
        }
        return true
    }

    /**
     * Atomically consumes a completed worker result if and only if its generation and
     * fingerprint still match the latest request; stale results release their pooled slabs
     * and are dropped cleanly. When [allowLevel0Only] is false, a level-0-only result stays
     * queued until a render-frame caller can run GPU GGX prefiltering.
     */
    fun takeReady(allowLevel0Only: Boolean = true): ReadyCubemap? {
        if (!allowLevel0Only) {
            val peeked = pendingResult.get() ?: return null
            if (peeked.level0Only) return null
        }
        val ready = pendingResult.getAndSet(null) ?: return null
        if (ready.generation != generation.get() || ready.fingerprint != requestedFingerprint) {
            ready.releaseBuffers(stagingPool)
            return null
        }
        if (!allowLevel0Only && ready.level0Only) {
            if (ready.generation == generation.get() && pendingResult.compareAndSet(null, ready)) {
                return null
            }
            ready.releaseBuffers(stagingPool)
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

    /**
     * Releases any retained worker [DynamicCubemap.Scratch] reference without racing an in-flight
     * worker call; any active worker checks out its scratch exclusively and will not re-store it
     * once the epoch advances.
     */
    fun releaseScratch() {
        val _ = scratchEpoch.incrementAndGet()
        scratchHolder.set(null)
    }

    /**
     * Cancels in-flight and queued worker results, returns queued staging slabs to [stagingPool],
     * and releases retained worker scratch arrays while preserving [installedFingerprint].
     */
    fun cancelPendingAndReleaseScratch() {
        val _ = generation.incrementAndGet()
        pendingResult.getAndSet(null)?.releaseBuffers(stagingPool)
        requestedFingerprint = null
        releaseScratch()
    }

    /** Updates the target base cubemap size for subsequent worker builds and releases mismatched scratch. */
    fun setCubemapSize(size: Int) {
        val _ = DynamicCubemap.levelsFor(size)
        if (cubemapSize != size) {
            cubemapSize = size
            releaseScratch()
        }
    }

    fun invalidate() {
        val _ = generation.incrementAndGet()
        pendingResult.getAndSet(null)?.releaseBuffers(stagingPool)
        requestedFingerprint = null
        installedFingerprint = null
        releaseScratch()
    }

    fun shutdown() {
        invalidate()
        if (ownsExecutor) {
            val _ = executor.shutdownNow()
        }
    }

    private fun releasePartial(buffers: Array<ByteBuffer?>, count: Int) {
        for (i in 0 until count) {
            stagingPool.release(buffers[i])
        }
    }
}
