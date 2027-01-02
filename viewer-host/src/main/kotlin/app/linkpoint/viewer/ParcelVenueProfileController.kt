package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.core.scene.GovernorDegradationPriority
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfile
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.data.ParcelVenueSnapshot
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsPresetApplyScope
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.WorldRenderOptimization
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

/**
 * Snapshot of active device-level limits that a venue profile must never exceed.
 */
data class ParcelVenueRuntimeCaps(
    val cellularDataSaverActive: Boolean = false,
    val cellularDataSaverPreset: CellularDataSaverPreset = CellularDataSaverPreset.DEFAULT,
    val batterySaverActive: Boolean = false,
    val thermalProtectionActive: Boolean = false,
    val thermalPreThrottle: Boolean = false,
    val deviceTier: DeviceTier = DeviceTier.STANDARD,
) {
    val hasActiveLimits: Boolean
        get() = cellularDataSaverActive ||
            batterySaverActive ||
            thermalProtectionActive ||
            thermalPreThrottle ||
            deviceTier == DeviceTier.CONSTRAINED
}

/**
 * Effective settings to apply after clamping a saved [ParcelVenueSnapshot] against
 * [ParcelVenueRuntimeCaps].
 */
data class ParcelVenueResolvedApply(
    val requested: ParcelVenueSnapshot,
    val effective: ParcelVenueSnapshot,
    val effectiveGraphicsPreset: GraphicsPreset?,
    val effectivePresetSnapshot: GraphicsQualitySnapshot?,
    val clampedByDeviceLimits: Boolean,
    val applyScope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.WORLD_ONLY,
)

/**
 * Effective baseline settings to restore after clamping a saved [ParcelVenueBaseline] against
 * live [ParcelVenueRuntimeCaps].
 */
data class ParcelVenueResolvedRestore(
    val baseline: ParcelVenueBaseline,
    val effectiveGraphicsSnapshot: GraphicsQualitySnapshot,
    val effectiveVenueSnapshot: ParcelVenueSnapshot,
    val clampedByDeviceLimits: Boolean,
)

/**
 * Pure, JVM-testable clamping policy enforcing [CellularDataSaverPolicy], hardware tier
 * ([DeviceTier.CONSTRAINED]), thermal protection, and battery saver caps as hard upper bounds on
 * venue profile overrides and baseline restores.
 */
object ParcelVenueProfilePolicy {
    const val THERMAL_MAX_DRAW_DISTANCE_METERS: Float = 64f
    const val BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS: Float = 96f
    const val CONSTRAINED_MAX_DRAW_DISTANCE_METERS: Float = 64f
    const val THERMAL_MAX_AVATAR_COMPLEXITY: Int = 35_000
    const val BATTERY_SAVER_MAX_AVATAR_COMPLEXITY: Int = 60_000
    const val CONSTRAINED_MAX_AVATAR_COMPLEXITY: Int = 35_000

    private fun maxPresetLevelFor(caps: ParcelVenueRuntimeCaps): Int = when {
        caps.thermalProtectionActive || caps.deviceTier == DeviceTier.CONSTRAINED -> GraphicsPreset.LOW.level
        caps.batterySaverActive || caps.thermalPreThrottle -> GraphicsPreset.LOW_MID.level
        else -> Int.MAX_VALUE
    }

    private fun maxDrawDistanceFor(caps: ParcelVenueRuntimeCaps): Float = when {
        caps.thermalProtectionActive -> THERMAL_MAX_DRAW_DISTANCE_METERS
        caps.deviceTier == DeviceTier.CONSTRAINED -> CONSTRAINED_MAX_DRAW_DISTANCE_METERS
        caps.batterySaverActive || caps.thermalPreThrottle -> BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS
        else -> ParcelVenueSnapshot.MAX_DRAW_DISTANCE_METERS
    }

    private fun maxComplexityCapFor(caps: ParcelVenueRuntimeCaps): Int? = when {
        caps.thermalProtectionActive -> THERMAL_MAX_AVATAR_COMPLEXITY
        caps.deviceTier == DeviceTier.CONSTRAINED -> CONSTRAINED_MAX_AVATAR_COMPLEXITY
        caps.batterySaverActive || caps.thermalPreThrottle -> BATTERY_SAVER_MAX_AVATAR_COMPLEXITY
        else -> null
    }

    private fun clampAvatarComplexity(
        requested: Int,
        maxComplexityCap: Int?,
    ): Int = if (maxComplexityCap != null && (requested == 0 || requested > maxComplexityCap)) {
        maxComplexityCap
    } else {
        requested
    }

    private fun clampGraphicsSnapshotToPresetCeiling(
        base: GraphicsQualitySnapshot,
        ceiling: GraphicsQualitySnapshot,
    ): GraphicsQualitySnapshot = base.copy(
        drawDistanceMeters = minOf(base.drawDistanceMeters, ceiling.drawDistanceMeters),
        maxDrawnObjects = minOf(base.maxDrawnObjects, ceiling.maxDrawnObjects),
        lodFactor = minOf(base.lodFactor, ceiling.lodFactor),
        dynamicResolutionEnabled = base.dynamicResolutionEnabled || ceiling.dynamicResolutionEnabled,
        shadowDetail = minOf(base.shadowDetail, ceiling.shadowDetail),
        shadowResolutionScale = minOf(base.shadowResolutionScale, ceiling.shadowResolutionScale),
        glowOn = base.glowOn && ceiling.glowOn,
        bounceLightLevel = minOf(base.bounceLightLevel, ceiling.bounceLightLevel),
        adaptiveExposure = base.adaptiveExposure && ceiling.adaptiveExposure,
        dynamicSkyIbl = base.dynamicSkyIbl && ceiling.dynamicSkyIbl,
        vramBudgetMb = minOf(base.vramBudgetMb, ceiling.vramBudgetMb),
        maxTextureDimension = minOf(base.maxTextureDimension, ceiling.maxTextureDimension),
        maxAvatarComplexity = clampAvatarComplexity(base.maxAvatarComplexity, ceiling.maxAvatarComplexity),
        antiAliasingMode = if (base.antiAliasingMode.ordinal > ceiling.antiAliasingMode.ordinal) {
            ceiling.antiAliasingMode
        } else {
            base.antiAliasingMode
        },
        ssaoQuality = if (base.ssaoQuality.ordinal > ceiling.ssaoQuality.ordinal) {
            ceiling.ssaoQuality
        } else {
            base.ssaoQuality
        },
        ssrEnabled = base.ssrEnabled && ceiling.ssrEnabled,
        keepWorldSceneInBackground = base.keepWorldSceneInBackground && ceiling.keepWorldSceneInBackground,
        predictiveTexturePreloading = base.predictiveTexturePreloading && ceiling.predictiveTexturePreloading,
        auroraGodRaysEnabled = base.auroraGodRaysEnabled && ceiling.auroraGodRaysEnabled,
        auroraSkyEnabled = base.auroraSkyEnabled && ceiling.auroraSkyEnabled,
        pbrMaterialsEnabled = base.pbrMaterialsEnabled && ceiling.pbrMaterialsEnabled,
        avatarPhysicsDetail = minOf(base.avatarPhysicsDetail, ceiling.avatarPhysicsDetail),
        basePresetLevel = minOf(base.basePresetLevel, ceiling.basePresetLevel),
        anisotropyLevel = minOf(base.anisotropyLevel, ceiling.anisotropyLevel),
        terrainTriplanarEnabled = base.terrainTriplanarEnabled && ceiling.terrainTriplanarEnabled,
        volumetricCloudsEnabled = base.volumetricCloudsEnabled && ceiling.volumetricCloudsEnabled,
        softShadowPcssEnabled = base.softShadowPcssEnabled && ceiling.softShadowPcssEnabled,
        effectsBudgetTier = if (base.effectsBudgetTier.ordinal > ceiling.effectsBudgetTier.ordinal) {
            ceiling.effectsBudgetTier
        } else {
            base.effectsBudgetTier
        },
        avatarLodFactor = if (
            ceiling.avatarLodFactor > 0f &&
            (base.avatarLodFactor <= 0f || base.avatarLodFactor > ceiling.avatarLodFactor)
        ) {
            ceiling.avatarLodFactor
        } else {
            base.avatarLodFactor
        },
        avatarPbrMaterialsMode = if (base.avatarPbrMaterialsMode.ordinal < ceiling.avatarPbrMaterialsMode.ordinal) {
            ceiling.avatarPbrMaterialsMode
        } else {
            base.avatarPbrMaterialsMode
        },
        avatarDrawDistanceMeters = if (
            ceiling.avatarDrawDistanceMeters > 0f &&
            (base.avatarDrawDistanceMeters <= 0f || base.avatarDrawDistanceMeters > ceiling.avatarDrawDistanceMeters)
        ) {
            ceiling.avatarDrawDistanceMeters
        } else {
            base.avatarDrawDistanceMeters
        },
        maxAttachmentsPerAvatar = if (
            ceiling.maxAttachmentsPerAvatar > 0 &&
            (base.maxAttachmentsPerAvatar <= 0 || base.maxAttachmentsPerAvatar > ceiling.maxAttachmentsPerAvatar)
        ) {
            ceiling.maxAttachmentsPerAvatar
        } else {
            base.maxAttachmentsPerAvatar
        },
        maxNonImpostorAvatars = if (
            ceiling.maxNonImpostorAvatars > 0 &&
            (base.maxNonImpostorAvatars <= 0 || base.maxNonImpostorAvatars > ceiling.maxNonImpostorAvatars)
        ) {
            ceiling.maxNonImpostorAvatars
        } else {
            base.maxNonImpostorAvatars
        },
    )

    fun resolveApply(
        requested: ParcelVenueSnapshot,
        caps: ParcelVenueRuntimeCaps,
        currentSettings: ParcelVenueSnapshot,
    ): ParcelVenueResolvedApply {
        val clean = requested.sanitized()
        var clamped = false

        val requestedPreset = clean.graphicsPresetKey?.let { key ->
            GraphicsPreset.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
        }
        val maxPresetLevel = maxPresetLevelFor(caps)
        val ceilingPreset = if (maxPresetLevel != Int.MAX_VALUE) {
            GraphicsPreset.entries.firstOrNull { it.level == maxPresetLevel } ?: GraphicsPreset.LOW
        } else {
            null
        }
        val effectivePreset = requestedPreset?.let { preset ->
            if (preset.level > maxPresetLevel) {
                clamped = true
                ceilingPreset ?: GraphicsPreset.LOW
            } else {
                preset
            }
        }

        val maxDrawDistance = maxDrawDistanceFor(caps)
        val maxComplexityCap = maxComplexityCapFor(caps)

        val effectiveMusicOn = if (caps.cellularDataSaverActive && clean.musicOn && !currentSettings.musicOn) {
            clamped = true
            false
        } else {
            clean.musicOn
        }
        val effectiveMediaOn = if (caps.cellularDataSaverActive && clean.mediaOn && !currentSettings.mediaOn) {
            clamped = true
            false
        } else {
            clean.mediaOn
        }

        val embeddedGraphics = clean.graphicsSnapshot
        val applyScope: GraphicsPresetApplyScope
        val effectiveDrawDistance: Float
        val effectiveComplexity: Int
        val effectivePresetSnapshot: GraphicsQualitySnapshot?

        if (embeddedGraphics != null) {
            applyScope = GraphicsPresetApplyScope.ALL
            var effectiveGraphics = embeddedGraphics
            if (ceilingPreset != null) {
                val presetCapped = clampGraphicsSnapshotToPresetCeiling(
                    base = effectiveGraphics,
                    ceiling = ceilingPreset.toSnapshot(),
                )
                if (presetCapped != effectiveGraphics) {
                    clamped = true
                    effectiveGraphics = presetCapped
                }
            }
            val graphicsDrawDistance = minOf(effectiveGraphics.drawDistanceMeters, maxDrawDistance)
            val graphicsComplexity = clampAvatarComplexity(effectiveGraphics.maxAvatarComplexity, maxComplexityCap)
            val cappedTextureDim = CellularDataSaverPolicy.effectiveMaxTextureDimension(
                savedDimension = effectiveGraphics.maxTextureDimension,
                saverActive = caps.cellularDataSaverActive,
                preset = caps.cellularDataSaverPreset,
            )
            val cappedPreload = CellularDataSaverPolicy.effectivePredictivePreloading(
                savedEnabled = effectiveGraphics.predictiveTexturePreloading,
                saverActive = caps.cellularDataSaverActive,
            )
            if (
                graphicsDrawDistance != effectiveGraphics.drawDistanceMeters ||
                graphicsComplexity != effectiveGraphics.maxAvatarComplexity ||
                cappedTextureDim != effectiveGraphics.maxTextureDimension ||
                cappedPreload != effectiveGraphics.predictiveTexturePreloading
            ) {
                clamped = true
                effectiveGraphics = effectiveGraphics.copy(
                    drawDistanceMeters = graphicsDrawDistance,
                    maxAvatarComplexity = graphicsComplexity,
                    maxTextureDimension = cappedTextureDim,
                    predictiveTexturePreloading = cappedPreload,
                )
            }
            effectiveGraphics = effectiveGraphics.clamped()
            effectiveDrawDistance = effectiveGraphics.drawDistanceMeters
            effectiveComplexity = effectiveGraphics.maxAvatarComplexity
            effectivePresetSnapshot = effectiveGraphics
        } else {
            applyScope = GraphicsPresetApplyScope.WORLD_ONLY
            effectiveDrawDistance = minOf(clean.drawDistanceMeters, maxDrawDistance)
            if (effectiveDrawDistance < clean.drawDistanceMeters) {
                clamped = true
            }
            effectiveComplexity = clampAvatarComplexity(clean.maxAvatarComplexity, maxComplexityCap)
            if (effectiveComplexity != clean.maxAvatarComplexity) {
                clamped = true
            }
            effectivePresetSnapshot = effectivePreset?.toSnapshot()?.let { base ->
                val cappedTextureDim = CellularDataSaverPolicy.effectiveMaxTextureDimension(
                    savedDimension = base.maxTextureDimension,
                    saverActive = caps.cellularDataSaverActive,
                    preset = caps.cellularDataSaverPreset,
                )
                val cappedPreload = CellularDataSaverPolicy.effectivePredictivePreloading(
                    savedEnabled = base.predictiveTexturePreloading,
                    saverActive = caps.cellularDataSaverActive,
                )
                if (cappedTextureDim < base.maxTextureDimension || cappedPreload != base.predictiveTexturePreloading) {
                    clamped = true
                }
                base.copy(
                    drawDistanceMeters = effectiveDrawDistance,
                    maxAvatarComplexity = effectiveComplexity,
                    maxTextureDimension = cappedTextureDim,
                    predictiveTexturePreloading = cappedPreload,
                ).clamped()
            }
        }

        val effective = clean.copy(
            graphicsPresetKey = effectivePreset?.key,
            drawDistanceMeters = effectiveDrawDistance,
            maxAvatarComplexity = effectiveComplexity,
            musicOn = effectiveMusicOn,
            mediaOn = effectiveMediaOn,
            graphicsSnapshot = if (embeddedGraphics != null) effectivePresetSnapshot else null,
        )

        return ParcelVenueResolvedApply(
            requested = clean,
            effective = effective,
            effectiveGraphicsPreset = effectivePreset,
            effectivePresetSnapshot = effectivePresetSnapshot,
            clampedByDeviceLimits = clamped,
            applyScope = applyScope,
        )
    }

    fun resolveRestore(
        baseline: ParcelVenueBaseline,
        caps: ParcelVenueRuntimeCaps,
        currentSettings: ParcelVenueSnapshot? = null,
    ): ParcelVenueResolvedRestore {
        val cleanVenue = baseline.venueSnapshot.sanitized()
        if (!caps.hasActiveLimits) {
            return ParcelVenueResolvedRestore(
                baseline = baseline,
                effectiveGraphicsSnapshot = baseline.graphicsSnapshot,
                effectiveVenueSnapshot = cleanVenue,
                clampedByDeviceLimits = false,
            )
        }

        var clamped = false

        val maxPresetLevel = maxPresetLevelFor(caps)
        val ceilingPreset = if (maxPresetLevel != Int.MAX_VALUE) {
            GraphicsPreset.entries.firstOrNull { it.level == maxPresetLevel } ?: GraphicsPreset.LOW
        } else {
            null
        }
        val maxDrawDistance = maxDrawDistanceFor(caps)
        val maxComplexityCap = maxComplexityCapFor(caps)

        val baselinePreset = cleanVenue.graphicsPresetKey?.let { key ->
            GraphicsPreset.entries.firstOrNull { it.key.equals(key, ignoreCase = true) }
        }
        val effectivePreset = baselinePreset?.let { preset ->
            if (preset.level > maxPresetLevel) {
                clamped = true
                ceilingPreset ?: GraphicsPreset.LOW
            } else {
                preset
            }
        }

        val effectiveDrawDistance = minOf(cleanVenue.drawDistanceMeters, maxDrawDistance)
        if (effectiveDrawDistance < cleanVenue.drawDistanceMeters) {
            clamped = true
        }

        val effectiveComplexity = clampAvatarComplexity(cleanVenue.maxAvatarComplexity, maxComplexityCap)
        if (effectiveComplexity != cleanVenue.maxAvatarComplexity) {
            clamped = true
        }

        val effectiveMusicOn = if (
            caps.cellularDataSaverActive &&
            cleanVenue.musicOn &&
            currentSettings != null &&
            !currentSettings.musicOn
        ) {
            clamped = true
            false
        } else {
            cleanVenue.musicOn
        }
        val effectiveMediaOn = if (
            caps.cellularDataSaverActive &&
            cleanVenue.mediaOn &&
            currentSettings != null &&
            !currentSettings.mediaOn
        ) {
            clamped = true
            false
        } else {
            cleanVenue.mediaOn
        }

        var effectiveGraphics = baseline.graphicsSnapshot
        if (ceilingPreset != null) {
            val presetCapped = clampGraphicsSnapshotToPresetCeiling(
                base = effectiveGraphics,
                ceiling = ceilingPreset.toSnapshot(),
            )
            if (presetCapped != effectiveGraphics) {
                clamped = true
                effectiveGraphics = presetCapped
            }
        }

        val graphicsDrawDistance = minOf(effectiveGraphics.drawDistanceMeters, maxDrawDistance)
        val graphicsComplexity = clampAvatarComplexity(effectiveGraphics.maxAvatarComplexity, maxComplexityCap)
        val cappedTextureDim = CellularDataSaverPolicy.effectiveMaxTextureDimension(
            savedDimension = effectiveGraphics.maxTextureDimension,
            saverActive = caps.cellularDataSaverActive,
            preset = caps.cellularDataSaverPreset,
        )
        val cappedPreload = CellularDataSaverPolicy.effectivePredictivePreloading(
            savedEnabled = effectiveGraphics.predictiveTexturePreloading,
            saverActive = caps.cellularDataSaverActive,
        )
        if (
            graphicsDrawDistance != effectiveGraphics.drawDistanceMeters ||
            graphicsComplexity != effectiveGraphics.maxAvatarComplexity ||
            cappedTextureDim != effectiveGraphics.maxTextureDimension ||
            cappedPreload != effectiveGraphics.predictiveTexturePreloading
        ) {
            clamped = true
            effectiveGraphics = effectiveGraphics.copy(
                drawDistanceMeters = graphicsDrawDistance,
                maxAvatarComplexity = graphicsComplexity,
                maxTextureDimension = cappedTextureDim,
                predictiveTexturePreloading = cappedPreload,
            )
        }
        if (clamped) {
            effectiveGraphics = effectiveGraphics.clamped()
        }

        val effectiveVenue = cleanVenue.copy(
            graphicsPresetKey = effectivePreset?.key,
            drawDistanceMeters = effectiveDrawDistance,
            maxAvatarComplexity = effectiveComplexity,
            musicOn = effectiveMusicOn,
            mediaOn = effectiveMediaOn,
        )

        return ParcelVenueResolvedRestore(
            baseline = baseline,
            effectiveGraphicsSnapshot = effectiveGraphics,
            effectiveVenueSnapshot = effectiveVenue,
            clampedByDeviceLimits = clamped,
        )
    }
}

/**
 * In-memory pre-entry baseline captured before applying the first venue profile in a chain.
 */
data class ParcelVenueBaseline(
    val graphicsSnapshot: GraphicsQualitySnapshot,
    val venueSnapshot: ParcelVenueSnapshot,
    val restoreScope: GraphicsPresetApplyScope = GraphicsPresetApplyScope.ALL,
)

/**
 * Live parcel and connection location fed into [ParcelVenueProfileController].
 */
data class ParcelVenueLocation(
    val gridScope: String,
    val regionHandle: Long?,
    val regionName: String,
    val parcel: ParcelInfo?,
    val isConnected: Boolean,
)

/**
 * Observable UI state for the World HUD Venue chip, bottom sheet, and Quick-Prefs card.
 */
data class ParcelVenueUiState(
    val currentLocation: ParcelVenueLocation? = null,
    val currentKey: ParcelVenueKey? = null,
    val savedProfile: ParcelVenueProfile? = null,
    val isProfileApplied: Boolean = false,
    val hasActiveBaseline: Boolean = false,
    val clampedByDeviceLimits: Boolean = false,
    val gridProfiles: List<ParcelVenueProfile> = emptyList(),
)

private sealed interface PendingVenueBannerAction {
    data class UndoApply(
        val appliedProfileKey: ParcelVenueKey,
        val baseline: ParcelVenueBaseline,
    ) : PendingVenueBannerAction

    data class KeepReverted(
        val exitedProfile: ParcelVenueProfile,
    ) : PendingVenueBannerAction
}

/**
 * Manages automatic per-parcel venue profile matching, device-cap clamping, baseline capture,
 * automatic exit/disconnect revert, and one-tap HUD/Quick-Prefs CRUD operations.
 */
class ParcelVenueProfileController(
    private val store: ParcelVenueProfileStore,
    private val captureBaseline: () -> ParcelVenueBaseline,
    private val captureRuntimeCaps: () -> ParcelVenueRuntimeCaps,
    private val applyProfileSnapshot: (ParcelVenueResolvedApply) -> Unit,
    private val restoreBaseline: (ParcelVenueBaseline, ParcelVenueRuntimeCaps) -> Unit,
    private val emitBanner: (AutomationBannerState?) -> Unit,
    private val clockMs: () -> Long = System::currentTimeMillis,
) {
    private val lock = Any()
    private val bannerIdCounter = AtomicLong(1L)

    private var activeBaseline: ParcelVenueBaseline? = null
    private var activeAppliedProfile: ParcelVenueProfile? = null
    private var lastLocationKey: ParcelVenueKey? = null
    private var lastGridScope: String? = null
    private var skippedKeyForCurrentVisit: ParcelVenueKey? = null
    private var pendingBannerAction: PendingVenueBannerAction? = null

    private val _uiState = MutableStateFlow(ParcelVenueUiState())
    val uiState: StateFlow<ParcelVenueUiState> = _uiState.asStateFlow()

    fun onLocationChanged(location: ParcelVenueLocation) {
        synchronized(lock) {
            val cleanScope = location.gridScope.trim()
            val gridChanged = lastGridScope != null && lastGridScope != cleanScope
            if (gridChanged) {
                if (activeBaseline != null) {
                    revertActiveBaselineLocked(emitRevertBanner = false)
                }
                activeAppliedProfile = null
                lastLocationKey = null
                skippedKeyForCurrentVisit = null
                pendingBannerAction = null
                emitBanner(null)
            }
            lastGridScope = cleanScope

            if (!location.isConnected) {
                if (activeBaseline != null) {
                    revertActiveBaselineLocked(emitRevertBanner = false)
                }
                activeAppliedProfile = null
                lastLocationKey = null
                skippedKeyForCurrentVisit = null
                pendingBannerAction = null
                emitBanner(null)
                publishStateLocked(
                    location = location,
                    currentKey = null,
                    savedProfile = null,
                    clamped = false,
                    gridScope = cleanScope,
                )
                return
            }

            val parcel = location.parcel
            val currentKey = parcel?.let {
                ParcelVenueKey.fromParcel(
                    gridScope = cleanScope,
                    regionHandle = location.regionHandle,
                    parcel = it,
                )
            }

            if (currentKey != null && lastLocationKey != null && currentKey.matches(lastLocationKey!!)) {
                val saved = store.findMatch(
                    gridScope = cleanScope,
                    parcelId = parcel.parcelId,
                    regionHandle = location.regionHandle,
                    parcelLocalId = parcel.localId,
                )
                publishStateLocked(
                    location = location,
                    currentKey = currentKey,
                    savedProfile = saved,
                    clamped = _uiState.value.clampedByDeviceLimits,
                    gridScope = cleanScope,
                )
                return
            }

            // Parcel transitioned (or arrived for first time in session).
            lastLocationKey = currentKey
            skippedKeyForCurrentVisit = null

            val matched = if (parcel != null) {
                store.findMatch(
                    gridScope = cleanScope,
                    parcelId = parcel.parcelId,
                    regionHandle = location.regionHandle,
                    parcelLocalId = parcel.localId,
                )
            } else {
                null
            }

            if (matched != null && !matched.paused) {
                // Entering a profiled venue: capture baseline only if this is the first venue in a chain.
                val caps = captureRuntimeCaps()
                val liveSnapshot = captureBaseline()
                val resolved = ParcelVenueProfilePolicy.resolveApply(
                    requested = matched.snapshot,
                    caps = caps,
                    currentSettings = liveSnapshot.venueSnapshot,
                )
                val targetScope = requiredRestoreScope(resolved)
                val baseline = activeBaseline?.let { existing ->
                    if (targetScope == GraphicsPresetApplyScope.ALL && existing.restoreScope != GraphicsPresetApplyScope.ALL) {
                        existing.copy(restoreScope = GraphicsPresetApplyScope.ALL)
                    } else {
                        existing
                    }
                } ?: liveSnapshot.copy(restoreScope = targetScope)
                activeBaseline = baseline
                applyProfileSnapshot(resolved)
                activeAppliedProfile = matched
                pendingBannerAction = PendingVenueBannerAction.UndoApply(
                    appliedProfileKey = matched.key,
                    baseline = baseline,
                )
                val parcelName = matched.parcelName.trim()
                    .ifEmpty { parcel?.name?.trim().orEmpty() }
                    .takeIf { it.isNotEmpty() }
                emitBanner(
                    AutomationBannerState(
                        executionId = bannerIdCounter.incrementAndGet(),
                        event = AutomationBannerEvent.VenueProfileApplied(parcelName = parcelName),
                        canUndo = true,
                        isRunning = false,
                        action = AutomationBannerAction.UNDO,
                    ),
                )
                publishStateLocked(
                    location = location,
                    currentKey = currentKey,
                    savedProfile = matched,
                    clamped = resolved.clampedByDeviceLimits,
                    gridScope = cleanScope,
                )
                return
            }

            // Entering an unprofiled parcel (or a paused parcel) while a venue profile was active.
            if (activeBaseline != null) {
                val exited = activeAppliedProfile
                if (exited == null || exited.autoRevertOnExit) {
                    revertActiveBaselineLocked(emitRevertBanner = exited != null)
                } else {
                    activeBaseline = null
                    activeAppliedProfile = null
                    pendingBannerAction = null
                }
            }

            publishStateLocked(
                location = location,
                currentKey = currentKey,
                savedProfile = matched,
                clamped = false,
                gridScope = cleanScope,
            )
        }
    }

    fun saveCurrentParcelProfile(autoRevertOnExit: Boolean? = null): ParcelVenueProfile? {
        synchronized(lock) {
            val location = _uiState.value.currentLocation ?: return null
            val parcel = location.parcel ?: return null
            val key = ParcelVenueKey.fromParcel(
                gridScope = location.gridScope,
                regionHandle = location.regionHandle,
                parcel = parcel,
            ) ?: return null
            val existing = store.findMatch(
                gridScope = location.gridScope,
                parcelId = parcel.parcelId,
                regionHandle = location.regionHandle,
                parcelLocalId = parcel.localId,
            )
            val current = captureBaseline().venueSnapshot
            val profile = ParcelVenueProfile(
                key = key,
                parcelName = parcel.name.trim().ifEmpty { existing?.parcelName?.trim().orEmpty() },
                regionName = location.regionName.ifBlank { existing?.regionName.orEmpty() },
                snapshot = current,
                autoRevertOnExit = autoRevertOnExit ?: existing?.autoRevertOnExit ?: true,
                paused = false,
                updatedAtEpochMs = clockMs(),
            )
            val _ = store.upsert(profile)
            activeAppliedProfile = profile
            skippedKeyForCurrentVisit = null
            publishStateLocked(
                location = location,
                currentKey = key,
                savedProfile = profile,
                clamped = false,
                gridScope = location.gridScope,
            )
            return profile
        }
    }

    fun setCurrentParcelPaused(paused: Boolean) {
        synchronized(lock) {
            val state = _uiState.value
            val profile = state.savedProfile ?: return
            val _ = store.setPaused(profile.key, paused)
            val updated = profile.copy(paused = paused)
            val clamped = if (paused) {
                if (activeAppliedProfile?.key?.matches(profile.key) == true && activeBaseline != null) {
                    revertActiveBaselineLocked(emitRevertBanner = false)
                }
                skippedKeyForCurrentVisit = profile.key
                false
            } else {
                skippedKeyForCurrentVisit = null
                val caps = captureRuntimeCaps()
                val liveSnapshot = captureBaseline()
                val resolved = ParcelVenueProfilePolicy.resolveApply(
                    requested = updated.snapshot,
                    caps = caps,
                    currentSettings = liveSnapshot.venueSnapshot,
                )
                val targetScope = requiredRestoreScope(resolved)
                val baseline = activeBaseline?.let { existing ->
                    if (targetScope == GraphicsPresetApplyScope.ALL && existing.restoreScope != GraphicsPresetApplyScope.ALL) {
                        existing.copy(restoreScope = GraphicsPresetApplyScope.ALL)
                    } else {
                        existing
                    }
                } ?: liveSnapshot.copy(restoreScope = targetScope)
                activeBaseline = baseline
                applyProfileSnapshot(resolved)
                activeAppliedProfile = updated
                pendingBannerAction = PendingVenueBannerAction.UndoApply(
                    appliedProfileKey = updated.key,
                    baseline = baseline,
                )
                resolved.clampedByDeviceLimits
            }
            val location = state.currentLocation
            publishStateLocked(
                location = location,
                currentKey = state.currentKey,
                savedProfile = updated,
                clamped = clamped,
                gridScope = location?.gridScope ?: profile.key.gridScope,
            )
        }
    }

    fun setCurrentParcelAutoRevert(autoRevertOnExit: Boolean) {
        synchronized(lock) {
            val state = _uiState.value
            val profile = state.savedProfile ?: return
            val _ = store.setAutoRevert(profile.key, autoRevertOnExit)
            val updated = profile.copy(autoRevertOnExit = autoRevertOnExit)
            if (activeAppliedProfile?.key?.matches(profile.key) == true) {
                activeAppliedProfile = updated
            }
            val location = state.currentLocation
            publishStateLocked(
                location = location,
                currentKey = state.currentKey,
                savedProfile = updated,
                clamped = state.clampedByDeviceLimits,
                gridScope = location?.gridScope ?: profile.key.gridScope,
            )
        }
    }

    fun deleteCurrentParcelProfile() {
        synchronized(lock) {
            val state = _uiState.value
            val profile = state.savedProfile ?: return
            val _ = store.delete(profile.key)
            if (activeAppliedProfile?.key?.matches(profile.key) == true && activeBaseline != null) {
                revertActiveBaselineLocked(emitRevertBanner = false)
            } else if (activeAppliedProfile?.key?.matches(profile.key) == true) {
                activeAppliedProfile = null
            }
            val location = state.currentLocation
            publishStateLocked(
                location = location,
                currentKey = state.currentKey,
                savedProfile = null,
                clamped = false,
                gridScope = location?.gridScope ?: profile.key.gridScope,
            )
        }
    }

    /**
     * Executes the Undo (after apply) or Keep (after auto-revert) action from the
     * non-blocking [ViewerHost.automationBannerState] banner.
     */
    fun undoOrKeepBannerAction(): Boolean {
        synchronized(lock) {
            val action = pendingBannerAction ?: return false
            pendingBannerAction = null
            val actionGridScope = when (action) {
                is PendingVenueBannerAction.UndoApply -> action.appliedProfileKey.gridScope
                is PendingVenueBannerAction.KeepReverted -> action.exitedProfile.key.gridScope
            }.trim()
            if (lastGridScope != null && lastGridScope != actionGridScope) {
                emitBanner(null)
                return false
            }
            when (action) {
                is PendingVenueBannerAction.UndoApply -> {
                    val caps = captureRuntimeCaps()
                    restoreBaseline(action.baseline, caps)
                    activeBaseline = null
                    activeAppliedProfile = null
                    skippedKeyForCurrentVisit = action.appliedProfileKey
                    emitBanner(null)
                    val state = _uiState.value
                    publishStateLocked(
                        location = state.currentLocation,
                        currentKey = state.currentKey,
                        savedProfile = state.savedProfile,
                        clamped = false,
                        gridScope = state.currentLocation?.gridScope ?: action.appliedProfileKey.gridScope,
                    )
                }

                is PendingVenueBannerAction.KeepReverted -> {
                    val caps = captureRuntimeCaps()
                    val currentSettings = captureBaseline().venueSnapshot
                    val resolved = ParcelVenueProfilePolicy.resolveApply(
                        requested = action.exitedProfile.snapshot,
                        caps = caps,
                        currentSettings = currentSettings,
                    )
                    applyProfileSnapshot(resolved)
                    activeBaseline = null
                    activeAppliedProfile = null
                    emitBanner(null)
                    val state = _uiState.value
                    publishStateLocked(
                        location = state.currentLocation,
                        currentKey = state.currentKey,
                        savedProfile = state.savedProfile,
                        clamped = resolved.clampedByDeviceLimits,
                        gridScope = state.currentLocation?.gridScope ?: action.exitedProfile.key.gridScope,
                    )
                }
            }
            return true
        }
    }

    fun reloadForGrid(gridScope: String) {
        synchronized(lock) {
            val cleanScope = gridScope.trim()
            val location = _uiState.value.currentLocation
            val gridMismatch = (location != null && location.gridScope.trim() != cleanScope) ||
                (lastGridScope != null && lastGridScope != cleanScope)
            if (gridMismatch) {
                if (activeBaseline != null) {
                    revertActiveBaselineLocked(emitRevertBanner = false)
                }
                activeAppliedProfile = null
                lastLocationKey = null
                lastGridScope = cleanScope
                skippedKeyForCurrentVisit = null
                pendingBannerAction = null
                emitBanner(null)
                publishStateLocked(
                    location = null,
                    currentKey = null,
                    savedProfile = null,
                    clamped = false,
                    gridScope = cleanScope,
                )
                return
            }
            val matched = if (location != null && location.parcel != null && location.gridScope.trim() == cleanScope) {
                store.findMatch(
                    gridScope = cleanScope,
                    parcelId = location.parcel.parcelId,
                    regionHandle = location.regionHandle,
                    parcelLocalId = location.parcel.localId,
                )
            } else {
                null
            }
            publishStateLocked(
                location = location,
                currentKey = _uiState.value.currentKey,
                savedProfile = matched,
                clamped = _uiState.value.clampedByDeviceLimits,
                gridScope = cleanScope,
            )
        }
    }

    fun resetTransientState() {
        synchronized(lock) {
            if (activeBaseline != null) {
                revertActiveBaselineLocked(emitRevertBanner = false)
            }
            activeAppliedProfile = null
            lastLocationKey = null
            lastGridScope = null
            skippedKeyForCurrentVisit = null
            pendingBannerAction = null
            emitBanner(null)
            publishStateLocked(
                location = null,
                currentKey = null,
                savedProfile = null,
                clamped = false,
                gridScope = "",
            )
        }
    }

    private fun requiredRestoreScope(resolved: ParcelVenueResolvedApply): GraphicsPresetApplyScope = if (
        resolved.applyScope == GraphicsPresetApplyScope.ALL ||
        resolved.effective.governorDegradationPriorityKey != null ||
        resolved.effective.renderFriendsOnly != null
    ) {
        GraphicsPresetApplyScope.ALL
    } else {
        GraphicsPresetApplyScope.WORLD_ONLY
    }

    private fun revertActiveBaselineLocked(emitRevertBanner: Boolean) {
        val baseline = activeBaseline ?: return
        val exited = activeAppliedProfile
        val caps = captureRuntimeCaps()
        restoreBaseline(baseline, caps)
        activeBaseline = null
        activeAppliedProfile = null
        if (emitRevertBanner && exited != null) {
            pendingBannerAction = PendingVenueBannerAction.KeepReverted(exited)
            val parcelName = exited.parcelName.trim().takeIf { it.isNotEmpty() }
            emitBanner(
                AutomationBannerState(
                    executionId = bannerIdCounter.incrementAndGet(),
                    event = AutomationBannerEvent.VenueProfileReverted(parcelName = parcelName),
                    canUndo = true,
                    isRunning = false,
                    action = AutomationBannerAction.KEEP,
                ),
            )
        } else {
            pendingBannerAction = null
        }
    }

    private fun publishStateLocked(
        location: ParcelVenueLocation?,
        currentKey: ParcelVenueKey?,
        savedProfile: ParcelVenueProfile?,
        clamped: Boolean,
        gridScope: String,
    ) {
        val isApplied = activeAppliedProfile != null &&
            currentKey != null &&
            activeAppliedProfile?.key?.matches(currentKey) == true &&
            savedProfile?.paused != true
        _uiState.value = ParcelVenueUiState(
            currentLocation = location,
            currentKey = currentKey,
            savedProfile = savedProfile,
            isProfileApplied = isApplied,
            hasActiveBaseline = activeBaseline != null,
            clampedByDeviceLimits = clamped,
            gridProfiles = if (gridScope.isNotBlank()) store.loadAll(gridScope) else emptyList(),
        )
    }

    companion object {
        internal fun captureViewerBaseline(host: ViewerHost): ParcelVenueBaseline {
            val graphics = host.currentGraphicsSnapshot().clamped()
            val matchedPreset = WorldRenderOptimization.matchingWorldPreset(
                snapshot = graphics,
                activeBackend = host.renderBackendStatus.value.activeBackend,
                maxAllowedTextureDimension = host.maxAllowedTextureDimension,
            )
            val audio = host.audioSettings.value
            val venueSnapshot = ParcelVenueSnapshot(
                graphicsPresetKey = matchedPreset?.key,
                drawDistanceMeters = graphics.drawDistanceMeters,
                maxAvatarComplexity = graphics.maxAvatarComplexity,
                musicOn = audio.musicOn,
                musicVolume = audio.musicVolume,
                mediaOn = audio.mediaOn,
                voiceMuted = host.session.voice.microphoneMuted.value,
                miniMapVisible = host.miniMapState.value.visible,
                graphicsSnapshot = graphics,
                governorDegradationPriorityKey = host.governorDegradationPriority.value.key,
                renderFriendsOnly = host.renderFriendsOnly.value,
            ).sanitized()
            return ParcelVenueBaseline(
                graphicsSnapshot = graphics,
                venueSnapshot = venueSnapshot,
            )
        }

        internal fun captureViewerRuntimeCaps(host: ViewerHost): ParcelVenueRuntimeCaps {
            val power = host.displayPowerMonitor.telemetry.value.powerState
            return ParcelVenueRuntimeCaps(
                cellularDataSaverActive = host.cellularDataSaverActive.value,
                cellularDataSaverPreset = host.effectiveCellularDataSaverPreset.value,
                batterySaverActive = power.isEffectiveBatterySaver(host.batterySaverEnabled.value),
                thermalProtectionActive = power.isThermalProtectionActive,
                thermalPreThrottle = power.isThermalPreThrottle,
                deviceTier = host.deviceTier,
            )
        }

        internal fun applyResolvedToViewer(
            host: ViewerHost,
            resolved: ParcelVenueResolvedApply,
        ) {
            val effective = resolved.effective
            resolved.effectivePresetSnapshot?.let { presetSnap ->
                host.applyGraphicsSnapshot(presetSnap, scope = resolved.applyScope)
            }
            if (resolved.effectivePresetSnapshot == null || resolved.applyScope == GraphicsPresetApplyScope.WORLD_ONLY) {
                host.setDrawDistanceMeters(effective.drawDistanceMeters)
                host.setMaxAvatarComplexity(effective.maxAvatarComplexity)
            }
            effective.governorDegradationPriorityKey?.let { key ->
                host.setGovernorDegradationPriority(GovernorDegradationPriority.byKey(key))
            }
            effective.renderFriendsOnly?.let { friendsOnly ->
                host.setRenderFriendsOnly(friendsOnly)
            }
            host.setAudio { current ->
                current.copy(
                    musicOn = effective.musicOn,
                    musicVolume = effective.musicVolume,
                    mediaOn = effective.mediaOn,
                )
            }
            host.session.voice.setMicrophoneMuted(effective.voiceMuted)
            host.setMiniMapVisible(effective.miniMapVisible)
            host.syncCellularDataSaverRuntime()
        }

        internal fun restoreBaselineToViewer(
            host: ViewerHost,
            baseline: ParcelVenueBaseline,
            caps: ParcelVenueRuntimeCaps,
        ) {
            val currentAudio = host.audioSettings.value
            val resolved = ParcelVenueProfilePolicy.resolveRestore(
                baseline = baseline,
                caps = caps,
                currentSettings = baseline.venueSnapshot.copy(
                    musicOn = currentAudio.musicOn,
                    mediaOn = currentAudio.mediaOn,
                ),
            )
            host.applyGraphicsSnapshot(
                resolved.effectiveGraphicsSnapshot,
                scope = baseline.restoreScope,
            )
            val snap = resolved.effectiveVenueSnapshot
            if (baseline.restoreScope == GraphicsPresetApplyScope.WORLD_ONLY) {
                host.setDrawDistanceMeters(snap.drawDistanceMeters)
                host.setMaxAvatarComplexity(snap.maxAvatarComplexity)
            } else {
                snap.governorDegradationPriorityKey?.let { key ->
                    host.setGovernorDegradationPriority(GovernorDegradationPriority.byKey(key))
                }
                snap.renderFriendsOnly?.let { friendsOnly ->
                    host.setRenderFriendsOnly(friendsOnly)
                }
            }
            host.setAudio { current ->
                current.copy(
                    musicOn = if (caps.cellularDataSaverActive && !current.musicOn) false else snap.musicOn,
                    musicVolume = snap.musicVolume,
                    mediaOn = if (caps.cellularDataSaverActive && !current.mediaOn) false else snap.mediaOn,
                )
            }
            host.session.voice.setMicrophoneMuted(snap.voiceMuted)
            host.setMiniMapVisible(snap.miniMapVisible)
            host.syncCellularDataSaverRuntime()
        }
    }
}
