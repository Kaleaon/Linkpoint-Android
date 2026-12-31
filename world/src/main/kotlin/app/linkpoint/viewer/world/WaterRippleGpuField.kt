package app.linkpoint.viewer.world

import app.linkpoint.core.env.AvatarWaterInteractionTracker
import app.linkpoint.core.env.WaterRippleSimulation
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WaterSplashEvent
import com.google.android.filament.Engine
import com.google.android.filament.Texture
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.Executor
import java.util.concurrent.atomic.AtomicBoolean

private val RIPPLE_DIRECT_CALLBACK_EXECUTOR = Executor { runnable -> runnable.run() }

/**
 * Triple-buffered direct [ByteBuffer] staging ring with per-slot in-flight guards for asynchronous
 * Filament texture uploads.
 *
 * Each acquired slot is marked in-flight via [AtomicBoolean] until Filament invokes its
 * [AcquiredUploadBuffer.onComplete] callback on the backend thread. When all slots are still in
 * flight, [tryAcquire] returns `null` so CPU packing never overwrites a buffer currently being read
 * by Filament.
 */
internal class WaterRippleUploadBufferRing(
    val byteSize: Int,
    val slotCount: Int = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
) {
    internal class AcquiredUploadBuffer(
        val slotIndex: Int,
        val buffer: ByteBuffer,
        val onComplete: Runnable,
    )

    private val buffers: Array<ByteBuffer>
    private val inFlight: Array<AtomicBoolean>
    private var nextSlot: Int = 0

    init {
        require(byteSize > 0) { "byteSize must be positive (was $byteSize)" }
        require(slotCount >= DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY) {
            "slotCount must be at least ${DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY} (was $slotCount)"
        }
        buffers = Array(slotCount) { ByteBuffer.allocateDirect(byteSize).order(ByteOrder.nativeOrder()) }
        inFlight = Array(slotCount) { AtomicBoolean(false) }
    }

    /** Number of slots currently owned by in-flight GPU uploads. */
    val inFlightCount: Int
        get() = inFlight.count { it.get() }

    /**
     * Acquire the next available direct [ByteBuffer] slot for CPU packing, or return `null` if all
     * slots are still in flight.
     */
    fun tryAcquire(): AcquiredUploadBuffer? {
        for (offset in 0 until slotCount) {
            val idx = (nextSlot + offset) % slotCount
            if (inFlight[idx].compareAndSet(false, true)) {
                nextSlot = (idx + 1) % slotCount
                val buf = buffers[idx]
                val _ = buf.clear()
                return AcquiredUploadBuffer(
                    slotIndex = idx,
                    buffer = buf,
                    onComplete = Runnable { inFlight[idx].set(false) },
                )
            }
        }
        return null
    }
}

/**
 * Pure-Kotlin lifecycle and upload controller for [WaterRippleGpuField], decoupled from native
 * Filament handles so deferred retirement and triple-buffered upload guards can be verified in
 * JVM unit tests.
 */
internal class WaterRippleFieldController<T : Any>(
    private val createTexture: (dim: Int) -> T,
    private val uploadTexture: (texture: T, buffer: ByteBuffer, callbackExecutor: Executor, onComplete: Runnable) -> Unit,
    private val retireTextureDeferred: (texture: T) -> Unit,
    private val destroyTextureImmediately: (texture: T) -> Unit,
    private val isPendingDestroy: (texture: T) -> Boolean = { false },
    private val callbackExecutor: Executor = RIPPLE_DIRECT_CALLBACK_EXECUTOR,
    private val uploadSlotCount: Int = DeferredTextureDestroyQueue.DEFAULT_FRAME_DELAY,
) {
    private val tracker = AvatarWaterInteractionTracker()
    private var simulation: WaterRippleSimulation? = null
    private var texture: T? = null
    private var packScratch: ByteArray? = null
    private var uploadRing: WaterRippleUploadBufferRing? = null
    private var allocatedGridSize: Int = 0
    private var allocatedWorldSize: Float = 0f

    /** Estimated GPU bytes for the resident `RGBA8` ripple texture, or `0L` when unallocated. */
    val estimatedGpuTextureBytes: Long
        get() = if (texture != null && allocatedGridSize > 0) {
            allocatedGridSize.toLong() * allocatedGridSize.toLong() * 4L
        } else {
            0L
        }

    /** True while a GPU ripple texture is allocated, not pending destroy, and has active wave energy. */
    val isActive: Boolean
        get() {
            val tex = texture ?: return false
            if (isPendingDestroy(tex)) return false
            return simulation?.isActive == true
        }

    val activeTexture: T?
        get() {
            val tex = texture ?: return null
            if (!isActive || isPendingDestroy(tex)) return null
            return tex
        }

    val centerX: Float
        get() = simulation?.centerX ?: 0f

    val centerY: Float
        get() = simulation?.centerY ?: 0f

    val invWorldSize: Float
        get() = simulation?.invWorldSizeMeters ?: 0f

    internal val activeUploadRing: WaterRippleUploadBufferRing?
        get() = uploadRing

    fun update(
        avatarX: Float,
        avatarY: Float,
        avatarZ: Float,
        waterHeight: Float,
        dtSeconds: Float,
        config: WaterRippleTierConfig,
        onBeforeDestroyTexture: (T) -> Unit = {},
    ): WaterSplashEvent? {
        if (!config.enabled || config.gridSize <= 0) {
            if (texture != null) {
                releaseResources(onBeforeDestroyTexture, deferred = true)
            }
            return null
        }

        ensureAllocated(config, onBeforeDestroyTexture)
        val sim = simulation ?: return null
        val prevCenterX = sim.centerX
        val prevCenterY = sim.centerY
        val wasActive = sim.isActive
        val splash = tracker.update(
            avatarX = avatarX,
            avatarY = avatarY,
            avatarZ = avatarZ,
            waterHeight = waterHeight,
            dtSeconds = dtSeconds,
            simulation = sim,
        )
        val anchorShifted = sim.centerX != prevCenterX || sim.centerY != prevCenterY
        val wakeActivated = !wasActive && sim.isActive
        val stepped = sim.advance(dtSeconds, config.stepIntervalSeconds)
        if ((stepped || splash != null || anchorShifted || wakeActivated) && sim.isActive) {
            uploadCurrentSlope(sim)
        }
        return splash
    }

    fun injectImpulse(worldX: Float, worldY: Float, radiusMeters: Float, strength: Float) {
        val sim = simulation ?: return
        sim.injectImpulse(worldX, worldY, radiusMeters, strength)
        if (sim.isActive) {
            uploadCurrentSlope(sim)
        }
    }

    fun release(onBeforeDestroyTexture: (T) -> Unit = {}) {
        releaseResources(onBeforeDestroyTexture, deferred = true)
    }

    fun destroy(onBeforeDestroyTexture: (T) -> Unit = {}) {
        releaseResources(onBeforeDestroyTexture, deferred = false)
    }

    private fun ensureAllocated(
        config: WaterRippleTierConfig,
        onBeforeDestroyTexture: (T) -> Unit,
    ) {
        if (
            texture != null &&
            allocatedGridSize == config.gridSize &&
            allocatedWorldSize == config.worldSizeMeters
        ) {
            return
        }
        releaseResources(onBeforeDestroyTexture, deferred = true)
        val dim = config.gridSize
        val sim = WaterRippleSimulation(gridSize = dim, worldSizeMeters = config.worldSizeMeters)
        val byteSize = dim * dim * 4
        val scratch = ByteArray(byteSize)
        val ring = WaterRippleUploadBufferRing(byteSize = byteSize, slotCount = uploadSlotCount)
        val tex = createTexture(dim)

        simulation = sim
        packScratch = scratch
        uploadRing = ring
        texture = tex
        allocatedGridSize = dim
        allocatedWorldSize = config.worldSizeMeters
        // Initialize neutral slope (0, 0) so first bind never reads uninitialized GPU memory.
        uploadCurrentSlope(sim)
    }

    private fun uploadCurrentSlope(sim: WaterRippleSimulation) {
        val tex = texture ?: return
        if (isPendingDestroy(tex)) return
        val scratch = packScratch ?: return
        val ring = uploadRing ?: return
        val acquired = ring.tryAcquire() ?: return
        sim.packSlopeRgba8(scratch)
        val buf = acquired.buffer
        val _ = buf.put(scratch)
        val _ = buf.flip()
        try {
            uploadTexture(tex, buf, callbackExecutor, acquired.onComplete)
        } catch (e: RuntimeException) {
            acquired.onComplete.run()
            throw e
        }
    }

    private fun releaseResources(
        onBeforeDestroyTexture: (T) -> Unit,
        deferred: Boolean,
    ) {
        val old = texture
        if (old != null) {
            onBeforeDestroyTexture(old)
            if (deferred) {
                retireTextureDeferred(old)
            } else {
                destroyTextureImmediately(old)
            }
        }
        texture = null
        simulation?.reset()
        simulation = null
        packScratch = null
        // Drop reference to the ring without mutating buffers so any in-flight upload finishes safely.
        uploadRing = null
        allocatedGridSize = 0
        allocatedWorldSize = 0f
        tracker.reset()
    }
}

/**
 * Filament GPU bridge for [WaterRippleSimulation] and [AvatarWaterInteractionTracker].
 *
 * Lazily allocates a single bounded `RGBA8` slope texture (`32x32` = 4 KiB on Standard,
 * `64x64` = 16 KiB on High-End) only when [WaterRippleTierConfig.enabled] is `true`, and
 * retires it through [FilamentTextureDestroyer] when downgraded to a disabled tier (Constrained /
 * Low / Battery Saver / Thermal throttling / Conserve) or resized during live frames.
 *
 * Uses a triple-buffered direct [ByteBuffer] ring with per-slot in-flight completion callbacks so
 * asynchronous Filament texture uploads never race with CPU packing, and skips both simulation
 * stepping and GPU uploads whenever the ripple field decays to sleep.
 */
internal class WaterRippleGpuField(
    private val engine: Engine,
    private val textureDestroyer: FilamentTextureDestroyer? = null,
) {
    private val controller = WaterRippleFieldController<Texture>(
        createTexture = { dim ->
            Texture.Builder()
                .width(dim)
                .height(dim)
                .levels(1)
                .sampler(Texture.Sampler.SAMPLER_2D)
                .format(Texture.InternalFormat.RGBA8)
                .build(engine)
        },
        uploadTexture = { tex, buf, callbackExecutor, onComplete ->
            val descriptor = pixelBufferDescriptor(
                buffer = buf,
                format = Texture.Format.RGBA,
                type = Texture.Type.UBYTE,
                callbackExecutor = callbackExecutor,
                callback = onComplete,
            )
            tex.setImage(engine, 0, descriptor)
        },
        retireTextureDeferred = { old ->
            if (textureDestroyer != null) {
                textureDestroyer.enqueue(old)
            } else if (safeTextureNativeObject(old) != 0L) {
                engine.destroyTexture(old)
            }
        },
        destroyTextureImmediately = { old ->
            if (textureDestroyer != null) {
                textureDestroyer.destroyImmediately(old)
            } else if (safeTextureNativeObject(old) != 0L) {
                engine.destroyTexture(old)
            }
        },
        isPendingDestroy = { tex -> textureDestroyer?.isPendingDestroy(tex) == true },
    )

    /** Estimated GPU bytes for the resident `RGBA8` ripple texture, or `0L` when unallocated. */
    val estimatedGpuTextureBytes: Long
        get() = controller.estimatedGpuTextureBytes

    /** True while a GPU ripple texture is allocated and has active wave energy. */
    val isActive: Boolean
        get() = controller.isActive

    val activeTexture: Texture?
        get() = controller.activeTexture

    val centerX: Float
        get() = controller.centerX

    val centerY: Float
        get() = controller.centerY

    val invWorldSize: Float
        get() = controller.invWorldSize

    /**
     * Advances the interactive ripple field for one frame, returning any throttled
     * [WaterSplashEvent] emitted on avatar water entry.
     *
     * When [config] is disabled, any previously allocated GPU texture is unbound cleanly via
     * [onBeforeDestroyTexture] and enqueued for deferred retirement after in-flight frames finish.
     */
    fun update(
        avatarX: Float,
        avatarY: Float,
        avatarZ: Float,
        waterHeight: Float,
        dtSeconds: Float,
        config: WaterRippleTierConfig,
        onBeforeDestroyTexture: (Texture) -> Unit = {},
    ): WaterSplashEvent? = controller.update(
        avatarX = avatarX,
        avatarY = avatarY,
        avatarZ = avatarZ,
        waterHeight = waterHeight,
        dtSeconds = dtSeconds,
        config = config,
        onBeforeDestroyTexture = onBeforeDestroyTexture,
    )

    /** Injects an external splash/ripple impulse in world space (no-op if disabled). */
    fun injectImpulse(worldX: Float, worldY: Float, radiusMeters: Float, strength: Float) {
        controller.injectImpulse(worldX, worldY, radiusMeters, strength)
    }

    /**
     * Unbinds and retires the resident GPU ripple texture via deferred destruction and drops the
     * native staging ring so mid-session trims and tier downgrades reclaim memory without racing
     * in-flight frames.
     */
    fun release(onBeforeDestroyTexture: (Texture) -> Unit = {}) {
        controller.release(onBeforeDestroyTexture)
    }

    fun destroy(onBeforeDestroyTexture: (Texture) -> Unit = {}) {
        controller.destroy(onBeforeDestroyTexture)
    }
}
