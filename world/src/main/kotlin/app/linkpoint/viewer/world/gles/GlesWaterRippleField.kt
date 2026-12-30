package app.linkpoint.viewer.world.gles

import android.opengl.GLES20
import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.AvatarWaterInteractionTracker
import app.linkpoint.core.env.WaterRipplePolicy
import app.linkpoint.core.env.WaterRippleSimulation
import app.linkpoint.core.env.WaterRippleTierConfig
import app.linkpoint.core.env.WaterSplashEvent
import app.linkpoint.viewer.world.EffectsBudgetTier
import app.linkpoint.viewer.world.ThermalHeadroomTier
import app.linkpoint.viewer.world.shared.AdaptiveFrameGovernor
import app.linkpoint.viewer.world.toFilamentQualityLevel
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Low-level portable OpenGL ES 2.0/3.0 texture operations for [GlesWaterRippleField], injectable for JVM tests. */
internal interface GlesWaterRippleGlOps {
    fun createTexture(dim: Int, initialRgba: ByteBuffer): Int
    fun uploadSubImage(textureId: Int, dim: Int, rgba: ByteBuffer)
    fun deleteTexture(textureId: Int)
}

internal object DefaultGlesWaterRippleGlOps : GlesWaterRippleGlOps {
    override fun createTexture(dim: Int, initialRgba: ByteBuffer): Int {
        val ids = IntArray(1)
        GLES20.glGenTextures(1, ids, 0)
        val texId = ids[0]
        if (texId == 0) return 0
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, texId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MIN_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_MAG_FILTER, GLES20.GL_LINEAR)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_S, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexParameteri(GLES20.GL_TEXTURE_2D, GLES20.GL_TEXTURE_WRAP_T, GLES20.GL_CLAMP_TO_EDGE)
        GLES20.glTexImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            GLES20.GL_RGBA,
            dim,
            dim,
            0,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            initialRgba,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
        return texId
    }

    override fun uploadSubImage(textureId: Int, dim: Int, rgba: ByteBuffer) {
        if (textureId == 0) return
        GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, textureId)
        GLES20.glPixelStorei(GLES20.GL_UNPACK_ALIGNMENT, 1)
        GLES20.glTexSubImage2D(
            GLES20.GL_TEXTURE_2D,
            0,
            0,
            0,
            dim,
            dim,
            GLES20.GL_RGBA,
            GLES20.GL_UNSIGNED_BYTE,
            rgba,
        )
        GLES20.glBindTexture(GLES20.GL_TEXTURE_2D, 0)
    }

    override fun deleteTexture(textureId: Int) {
        if (textureId != 0) {
            GLES20.glDeleteTextures(1, intArrayOf(textureId), 0)
        }
    }
}

/**
 * Resolves the active [WaterRippleTierConfig] for the OpenGL ES renderer, matching Filament's
 * tier, effects budget, battery-saver, thermal, conserve-budget, and debug-filter gating.
 */
internal fun resolveGlesWaterRippleConfig(
    deviceTier: DeviceTier,
    presetLevel: Int = 2,
    batterySaverEnabled: Boolean,
    thermalThrottling: Boolean,
    appliedThermalTier: ThermalHeadroomTier,
    budgetTier: AdaptiveFrameGovernor.BudgetTier,
    showWater: Boolean = true,
    isolatedLocalId: Long? = null,
    effectsBudgetTier: EffectsBudgetTier = EffectsBudgetTier.DEFAULT,
): WaterRippleTierConfig {
    if (!showWater || isolatedLocalId != null) {
        return WaterRippleTierConfig.DISABLED
    }
    return WaterRipplePolicy.resolve(
        deviceTier = deviceTier,
        presetLevel = presetLevel,
        batterySaverEnabled = batterySaverEnabled,
        thermalThrottling = thermalThrottling || appliedThermalTier != ThermalHeadroomTier.NORMAL,
        conserveMode = budgetTier == AdaptiveFrameGovernor.BudgetTier.CONSERVE,
        effectsBudgetTier = effectsBudgetTier.toFilamentQualityLevel(),
    )
}

/**
 * Portable OpenGL ES 2.0/3.0 bridge wrapping [WaterRippleSimulation] and
 * [AvatarWaterInteractionTracker].
 *
 * Lazily allocates a single bounded `GL_RGBA` / `GL_UNSIGNED_BYTE` 2D texture (`32x32` on Standard
 * tier, `64x64` on High-End tier) with a single reusable direct [ByteBuffer] and [ByteArray]
 * scratch buffer, uploads packed slope data via `glTexSubImage2D` only when awake/active, and
 * releases GPU memory immediately when disabled or destroyed.
 */
internal class GlesWaterRippleField(
    private val glOps: GlesWaterRippleGlOps = DefaultGlesWaterRippleGlOps,
) {
    private val tracker = AvatarWaterInteractionTracker()
    private var simulation: WaterRippleSimulation? = null
    private var textureId: Int = 0
    private var packScratch: ByteArray? = null
    private var uploadBuffer: ByteBuffer? = null
    private var allocatedWorldSize: Float = 0f

    var allocatedGridSize: Int = 0
        private set

    var normalStrength: Float = 0f
        private set

    /** True while a GL ripple texture is allocated, enabled, and has active wave energy. */
    val isActive: Boolean
        get() = textureId != 0 &&
            simulation?.isActive == true &&
            normalStrength > 0.001f &&
            invWorldSize > 0f

    /** GL texture ID when [isActive] is true, or `0` when sleeping/disabled. */
    val activeTextureId: Int
        get() = if (isActive) textureId else 0

    val centerX: Float
        get() = simulation?.centerX ?: 0f

    val centerY: Float
        get() = simulation?.centerY ?: 0f

    val invWorldSize: Float
        get() = simulation?.invWorldSizeMeters ?: 0f

    val allocatedBytes: Long
        get() = if (textureId != 0) allocatedGridSize.toLong() * allocatedGridSize.toLong() * 4L else 0L

    fun update(
        avatarX: Float,
        avatarY: Float,
        avatarZ: Float,
        waterHeight: Float,
        dtSeconds: Float,
        config: WaterRippleTierConfig,
    ): WaterSplashEvent? {
        if (!config.enabled || config.gridSize <= 0) {
            if (textureId != 0 || simulation != null) {
                destroy()
            }
            return null
        }

        ensureAllocated(config)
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

    /** Injects an external splash/ripple impulse in world space (no-op if disabled/unallocated). */
    fun injectImpulse(worldX: Float, worldY: Float, radiusMeters: Float, strength: Float) {
        val sim = simulation ?: return
        sim.injectImpulse(worldX, worldY, radiusMeters, strength)
        if (sim.isActive) {
            uploadCurrentSlope(sim)
        }
    }

    /** Detaches GL handle and resets simulation state after `EGL_CONTEXT_LOST` without calling `glDeleteTextures`. */
    fun handleContextLost() {
        textureId = 0
        clearCpuState()
    }

    /** Deletes the resident GL ripple texture (if any) and clears simulation/staging buffers. */
    fun destroy() {
        val oldTex = textureId
        textureId = 0
        if (oldTex != 0) {
            glOps.deleteTexture(oldTex)
        }
        clearCpuState()
    }

    private fun ensureAllocated(config: WaterRippleTierConfig) {
        if (
            textureId != 0 &&
            allocatedGridSize == config.gridSize &&
            allocatedWorldSize == config.worldSizeMeters
        ) {
            normalStrength = config.normalStrength
            return
        }
        destroy()
        val dim = config.gridSize
        val sim = WaterRippleSimulation(gridSize = dim, worldSizeMeters = config.worldSizeMeters)
        val byteSize = dim * dim * 4
        val scratch = ByteArray(byteSize)
        val directBuf = ByteBuffer.allocateDirect(byteSize).order(ByteOrder.nativeOrder())
        sim.packSlopeRgba8(scratch)
        val _ = directBuf.clear()
        val _ = directBuf.put(scratch)
        val _ = directBuf.flip()
        val texId = glOps.createTexture(dim, directBuf)
        if (texId == 0) {
            return
        }
        simulation = sim
        packScratch = scratch
        uploadBuffer = directBuf
        textureId = texId
        allocatedGridSize = dim
        allocatedWorldSize = config.worldSizeMeters
        normalStrength = config.normalStrength
    }

    private fun uploadCurrentSlope(sim: WaterRippleSimulation) {
        val texId = textureId
        if (texId == 0) return
        val scratch = packScratch ?: return
        val buf = uploadBuffer ?: return
        sim.packSlopeRgba8(scratch)
        val _ = buf.clear()
        val _ = buf.put(scratch)
        val _ = buf.flip()
        glOps.uploadSubImage(texId, allocatedGridSize, buf)
    }

    private fun clearCpuState() {
        simulation?.reset()
        simulation = null
        packScratch = null
        uploadBuffer = null
        allocatedGridSize = 0
        allocatedWorldSize = 0f
        normalStrength = 0f
        tracker.reset()
    }
}
