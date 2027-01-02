package app.linkpoint.viewer.world

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.env.Env
import app.linkpoint.core.env.RegionWaterMeshConfig
import app.linkpoint.core.env.RegionWaterMeshPolicy
import app.linkpoint.core.env.WaterFog
import app.linkpoint.core.env.WaterTransitionEvaluator
import kotlin.math.abs

/**
 * Pure-Kotlin per-frame animation state for [EnvironmentRenderer].
 * Caches the latest 1 Hz [EnvSample] animation inputs and advances cloud scroll,
 * star twinkle/rotation, and underwater fog state transitions on every rendered
 * frame with zero per-frame heap allocations.
 */
internal class EnvironmentFrameAnimationState {
    var hasSample: Boolean = false
        private set
    val cloudScrollDelta = DoubleArray(2)
    var lastWaterHeight: Float = 20f
        private set
    var lastEyeUnderwater: Boolean = false
        private set
    var lastEffectiveFogDensity: Float = 0f
        private set

    private var lastCloudTimeSeconds: Float = Float.NaN
    private var hasCloudScrollRate: Boolean = false
    private var cloudScrollRateX: Double = 0.0
    private var cloudScrollRateY: Double = 0.0
    private var cloudPosDensity1X: Float = 0f
    private var cloudPosDensity1Y: Float = 0f
    private var cloudPosDensity1Z: Float = 0f
    private var waterFogDensity: Double = 0.0
    private var waterFogMod: Double = 0.0

    inline fun recordSync(
        cloudScrollRate: DoubleArray,
        cloudPosDensity1: DoubleArray,
        waterFogDensity: Double,
        waterFogMod: Double,
        waterHeight: Float,
        eyeUnderwater: Boolean,
        timeSeconds: Float,
        onUpdateCloudScroll: (x: Float, y: Float, z: Float) -> Unit,
        effectiveFogDensity: Float = WaterFog.modifiedWaterFogDensity(waterFogDensity, waterFogMod, eyeUnderwater).toFloat(),
        cloudsPaused: Boolean = false,
    ) {
        hasSample = true
        if (cloudScrollRate.size >= 2) {
            hasCloudScrollRate = true
            cloudScrollRateX = cloudScrollRate[0]
            cloudScrollRateY = cloudScrollRate[1]
        } else {
            hasCloudScrollRate = false
        }
        cloudPosDensity1X = cloudPosDensity1[0].toFloat()
        cloudPosDensity1Y = cloudPosDensity1[1].toFloat()
        cloudPosDensity1Z = cloudPosDensity1[2].toFloat()
        this.waterFogDensity = waterFogDensity
        this.waterFogMod = waterFogMod
        this.lastWaterHeight = waterHeight
        this.lastEyeUnderwater = eyeUnderwater
        this.lastEffectiveFogDensity = effectiveFogDensity

        advanceCloudScrollInPlace(timeSeconds, cloudsPaused)
        onUpdateCloudScroll(
            (cloudPosDensity1X - cloudScrollDelta[0]).toFloat(),
            (cloudPosDensity1Y + cloudScrollDelta[1]).toFloat(),
            cloudPosDensity1Z,
        )
    }

    inline fun stepFrame(
        waterHeight: Float,
        cameraZ: Float,
        timeSeconds: Float,
        cloudInScene: Boolean,
        starInScene: Boolean,
        onUpdateCloudScroll: (x: Float, y: Float, z: Float) -> Unit,
        onUpdateStars: (starTime: Float, starAngle: Float) -> Unit,
        onUpdateWater: (waterHeight: Float, eyeUnderwater: Boolean) -> Unit,
        onFogChanged: (modifiedFogDensity: Float, waterHeight: Float) -> Unit,
        onMeniscusChanged: (meniscusFactor: Float) -> Unit = {},
        cloudsPaused: Boolean = false,
    ): Boolean {
        if (!hasSample) return false
        advanceCloudScrollInPlace(timeSeconds, cloudsPaused)
        if (cloudInScene) {
            onUpdateCloudScroll(
                (cloudPosDensity1X - cloudScrollDelta[0]).toFloat(),
                (cloudPosDensity1Y + cloudScrollDelta[1]).toFloat(),
                cloudPosDensity1Z,
            )
        }
        if (starInScene) {
            onUpdateStars(timeSeconds, timeSeconds * 0.01f)
        }
        val transition = WaterTransitionEvaluator.evaluate(
            cameraZ = cameraZ,
            waterHeight = waterHeight,
            rawFogDensity = waterFogDensity.toFloat(),
            fogModifier = waterFogMod,
        )
        val eyeBelow = transition.isUnderwater
        val nextEffectiveFogDensity = transition.effectiveFogDensity
        onMeniscusChanged(transition.meniscusIntensity)
        onUpdateWater(waterHeight, eyeBelow)

        val waterHeightChanged = waterHeight != lastWaterHeight
        val underwaterChanged = eyeBelow != lastEyeUnderwater
        val fogDensityChanged = abs(nextEffectiveFogDensity - lastEffectiveFogDensity) >= FOG_DENSITY_EPSILON
        lastWaterHeight = waterHeight
        if (underwaterChanged || waterHeightChanged || fogDensityChanged) {
            lastEyeUnderwater = eyeBelow
            lastEffectiveFogDensity = nextEffectiveFogDensity
            onFogChanged(nextEffectiveFogDensity, waterHeight)
            return true
        }
        return false
    }

    companion object {
        const val FOG_DENSITY_EPSILON = 1e-4f
    }

    /**
     * In-place equivalent of [Env.accumulateCloudScroll] so per-frame cloud
     * scrolling never allocates a `DoubleArray`. When [cloudsPaused] is true,
     * [lastCloudTimeSeconds] still tracks [timeSeconds] so unpausing resumes
     * smoothly without jumping forward across elapsed wall-clock time.
     */
    private fun advanceCloudScrollInPlace(timeSeconds: Float, cloudsPaused: Boolean = false) {
        val dt = if (lastCloudTimeSeconds.isNaN()) 0.0 else (timeSeconds - lastCloudTimeSeconds).toDouble()
        lastCloudTimeSeconds = timeSeconds
        if (cloudsPaused || !hasCloudScrollRate) return
        if (cloudScrollRateX == 0.0 && cloudScrollRateY == 0.0) {
            cloudScrollDelta[0] = 0.0
            cloudScrollDelta[1] = 0.0
            return
        }
        if (dt.isFinite() && dt > 0.0) {
            cloudScrollDelta[0] += dt * cloudScrollRateX / 100.0
            cloudScrollDelta[1] += dt * cloudScrollRateY / 100.0
        }
    }
}

/**
 * Pure-Kotlin tier-gating and GPU buffer swap state for region water geometry in
 * [EnvironmentRenderer], generic over buffer handle [B] so pure-JVM unit tests can verify
 * flat-quad vs. LOD-grid selection, `uWaterCameraFollow` syncing, and leak-free swap failure
 * recovery without Filament JNI.
 */
internal class RegionWaterMeshTierState<B : Any>(
    initialTier: DeviceTier = DeviceTier.STANDARD,
    initialConfig: RegionWaterMeshConfig = RegionWaterMeshPolicy.resolve(deviceTier = initialTier),
    private val upgradeHysteresisFrames: Int = DEFAULT_UPGRADE_HYSTERESIS_FRAMES,
) {
    init {
        require(upgradeHysteresisFrames >= 1) {
            "upgradeHysteresisFrames must be >= 1, got $upgradeHysteresisFrames"
        }
    }

    var currentDeviceTier: DeviceTier = initialTier
        private set

    var activeConfig: RegionWaterMeshConfig = initialConfig
        private set

    var usesLodGrid: Boolean = initialConfig.usesLodGrid
        private set

    var buffers: B? = null
        private set

    var indexCount: Int = 0
        private set

    private var pendingUpgradeFrames: Int = 0

    val waterCameraFollow: Boolean get() = usesLodGrid

    val waveDisplacementScale: Float
        get() = if (usesLodGrid) activeConfig.waveDisplacementScale else 0f

    fun initialize(upload: (WaterLodGrid.Mesh) -> B): B {
        val nextUsesLodGrid = activeConfig.usesLodGrid
        val mesh = meshForConfig(activeConfig)
        val uploaded = upload(mesh)
        usesLodGrid = nextUsesLodGrid
        buffers = uploaded
        indexCount = mesh.indexCount
        pendingUpgradeFrames = 0
        return uploaded
    }

    fun updateDeviceTier(
        tier: DeviceTier,
        canSwapGeometry: Boolean,
        upload: (WaterLodGrid.Mesh) -> B,
        bindGeometry: (buffers: B, indexCount: Int) -> Unit,
        destroy: (B) -> Unit,
    ): Boolean {
        if (currentDeviceTier == tier) return false
        val nextConfig = RegionWaterMeshPolicy.resolve(deviceTier = tier)
        val swappedOrUpdated = applyConfig(
            config = nextConfig,
            canSwapGeometry = canSwapGeometry,
            applyUpgradeImmediately = true,
            upload = upload,
            bindGeometry = bindGeometry,
            destroy = destroy,
        )
        currentDeviceTier = tier
        return swappedOrUpdated || true
    }

    /**
     * Applies a per-frame resolved [RegionWaterMeshConfig].
     *
     * Downgrades to [RegionWaterMeshConfig.FLAT_QUAD] apply immediately and reset the upgrade
     * cooldown. Upgrades back to [app.linkpoint.core.env.RegionWaterMeshMode.LOD_GRID] wait for
     * [upgradeHysteresisFrames] consecutive unconstrained frames so transient load spikes do not
     * cause repeated GPU buffer uploads.
     *
     * Returns `true` only when the active mesh mode or wave displacement scale changed.
     */
    fun updatePolicy(
        config: RegionWaterMeshConfig,
        canSwapGeometry: Boolean,
        upload: (WaterLodGrid.Mesh) -> B,
        bindGeometry: (buffers: B, indexCount: Int) -> Unit,
        destroy: (B) -> Unit,
    ): Boolean = applyConfig(
        config = config,
        canSwapGeometry = canSwapGeometry,
        applyUpgradeImmediately = false,
        upload = upload,
        bindGeometry = bindGeometry,
        destroy = destroy,
    )

    private fun applyConfig(
        config: RegionWaterMeshConfig,
        canSwapGeometry: Boolean,
        applyUpgradeImmediately: Boolean,
        upload: (WaterLodGrid.Mesh) -> B,
        bindGeometry: (buffers: B, indexCount: Int) -> Unit,
        destroy: (B) -> Unit,
    ): Boolean {
        val nextUsesLodGrid = config.usesLodGrid
        if (!nextUsesLodGrid) {
            pendingUpgradeFrames = 0
            if (!usesLodGrid && activeConfig == config) return false
            if (usesLodGrid && canSwapGeometry) {
                swapGeometry(config, upload, bindGeometry, destroy)
                return true
            }
            if (buffers == null) {
                usesLodGrid = false
                activeConfig = config
                return true
            }
            return false
        }

        if (usesLodGrid) {
            pendingUpgradeFrames = 0
            if (activeConfig == config) return false
            activeConfig = config
            return true
        }

        if (!applyUpgradeImmediately) {
            if (pendingUpgradeFrames < upgradeHysteresisFrames) {
                pendingUpgradeFrames++
            }
            if (pendingUpgradeFrames < upgradeHysteresisFrames) {
                return false
            }
        }

        if (canSwapGeometry) {
            try {
                swapGeometry(config, upload, bindGeometry, destroy)
            } catch (e: Throwable) {
                pendingUpgradeFrames = 0
                throw e
            }
            pendingUpgradeFrames = 0
            return true
        }

        if (buffers == null) {
            usesLodGrid = true
            activeConfig = config
            pendingUpgradeFrames = 0
            return true
        }
        return false
    }

    private fun swapGeometry(
        config: RegionWaterMeshConfig,
        upload: (WaterLodGrid.Mesh) -> B,
        bindGeometry: (buffers: B, indexCount: Int) -> Unit,
        destroy: (B) -> Unit,
    ) {
        val mesh = meshForConfig(config)
        val nextBuffers = upload(mesh)
        try {
            bindGeometry(nextBuffers, mesh.indexCount)
        } catch (e: Throwable) {
            destroy(nextBuffers)
            throw e
        }
        val oldBuffers = buffers
        buffers = nextBuffers
        indexCount = mesh.indexCount
        usesLodGrid = config.usesLodGrid
        activeConfig = config
        oldBuffers?.let(destroy)
    }

    companion object {
        /** Consecutive unconstrained frames required before upgrading from flat quad back to LOD grid. */
        const val DEFAULT_UPGRADE_HYSTERESIS_FRAMES: Int = 60

        fun usesLodGridForTier(deviceTier: DeviceTier): Boolean = RegionWaterMeshPolicy.resolve(deviceTier = deviceTier).usesLodGrid

        fun meshForTier(deviceTier: DeviceTier): WaterLodGrid.Mesh = meshForConfig(RegionWaterMeshPolicy.resolve(deviceTier = deviceTier))

        fun meshForConfig(config: RegionWaterMeshConfig): WaterLodGrid.Mesh = if (config.usesLodGrid) WaterLodGrid.build() else WaterLodGrid.buildFlatQuad()
    }
}
