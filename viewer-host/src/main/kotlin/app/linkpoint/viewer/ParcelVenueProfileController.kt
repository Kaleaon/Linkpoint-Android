package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.DeviceTierDefaults
import app.linkpoint.core.model.ParcelInfo
import app.linkpoint.viewer.data.ParcelVenueKey
import app.linkpoint.viewer.data.ParcelVenueProfile
import app.linkpoint.viewer.data.ParcelVenueProfileStore
import app.linkpoint.viewer.data.ParcelVenueSnapshot
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.net.CellularDataSaverPreset
import app.linkpoint.viewer.world.AntiAliasingMode
import app.linkpoint.viewer.world.GraphicsPreset
import app.linkpoint.viewer.world.GraphicsQualitySnapshot
import app.linkpoint.viewer.world.SsaoQuality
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
)

/**
 * Pure, JVM-testable clamping policy enforcing [CellularDataSaverPolicy], thermal protection,
 * and battery saver caps as hard upper bounds on venue profile overrides.
 */
object ParcelVenueProfilePolicy {
    const val THERMAL_MAX_DRAW_DISTANCE_METERS: Float = 64f
    const val BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS: Float = 96f
    const val THERMAL_MAX_AVATAR_COMPLEXITY: Int = 35_000
    const val BATTERY_SAVER_MAX_AVATAR_COMPLEXITY: Int = 60_000

    data class ClampedGraphicsSnapshot(
        val snapshot: GraphicsQualitySnapshot,
        val clamped: Boolean,
    )

    internal fun maxPresetLevelForCaps(caps: ParcelVenueRuntimeCaps): Int = when {
        caps.thermalProtectionActive || caps.deviceTier == DeviceTier.CONSTRAINED -> GraphicsPreset.LOW.level
        caps.batterySaverActive || caps.thermalPreThrottle -> GraphicsPreset.LOW_MID.level
        else -> Int.MAX_VALUE
    }

    internal fun maxDrawDistanceForCaps(caps: ParcelVenueRuntimeCaps): Float {
        var limit = ParcelVenueSnapshot.MAX_DRAW_DISTANCE_METERS
        if (caps.deviceTier == DeviceTier.CONSTRAINED) {
            limit = minOf(limit, DeviceTierDefaults.CONSTRAINED.drawDistanceMeters)
        }
        if (caps.thermalProtectionActive) {
            limit = minOf(limit, THERMAL_MAX_DRAW_DISTANCE_METERS)
        }
        if (caps.batterySaverActive || caps.thermalPreThrottle) {
            limit = minOf(limit, BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS)
        }
        return limit
    }

    internal fun maxAvatarComplexityForCaps(caps: ParcelVenueRuntimeCaps): Int? {
        var limit: Int? = null
        if (caps.deviceTier == DeviceTier.CONSTRAINED) {
            limit = DeviceTierDefaults.CONSTRAINED.maxAvatarComplexity
        }
        if (caps.thermalProtectionActive) {
            limit = minOf(limit ?: Int.MAX_VALUE, THERMAL_MAX_AVATAR_COMPLEXITY)
        }
        if (caps.batterySaverActive || caps.thermalPreThrottle) {
            limit = minOf(limit ?: Int.MAX_VALUE, BATTERY_SAVER_MAX_AVATAR_COMPLEXITY)
        }
        return limit
    }

    internal fun clampDrawDistance(drawDistanceMeters: Float, caps: ParcelVenueRuntimeCaps): Float = minOf(drawDistanceMeters, maxDrawDistanceForCaps(caps))

    internal fun clampAvatarComplexity(maxAvatarComplexity: Int, caps: ParcelVenueRuntimeCaps): Int {
        val cap = maxAvatarComplexityForCaps(caps) ?: return maxAvatarComplexity
        return if (maxAvatarComplexity == 0 || maxAvatarComplexity > cap) cap else maxAvatarComplexity
    }

    internal fun clampGraphicsSnapshot(
        snapshot: GraphicsQualitySnapshot,
        caps: ParcelVenueRuntimeCaps,
    ): ClampedGraphicsSnapshot {
        val normalizedInput = snapshot.clamped()
        var current = normalizedInput

        val presetCeiling = when {
            caps.thermalProtectionActive || caps.deviceTier == DeviceTier.CONSTRAINED -> GraphicsPreset.LOW.toSnapshot()
            caps.batterySaverActive || caps.thermalPreThrottle -> GraphicsPreset.LOW_MID.toSnapshot()
            else -> null
        }
        if (presetCeiling != null) {
            current = clampSnapshotToUpperBound(current, presetCeiling)
        }

        if (caps.deviceTier == DeviceTier.CONSTRAINED) {
            val constrained = DeviceTierDefaults.CONSTRAINED
            val constrainedAa = AntiAliasingMode.byKey(constrained.antiAliasingModeKey)
            val constrainedSsao = SsaoQuality.byKey(constrained.ssaoQualityKey)
            current = current.copy(
                drawDistanceMeters = minOf(current.drawDistanceMeters, constrained.drawDistanceMeters),
                maxDrawnObjects = minOf(current.maxDrawnObjects, constrained.maxDrawnObjects),
                lodFactor = minOf(current.lodFactor, constrained.lodFactor),
                shadowDetail = minOf(current.shadowDetail, constrained.shadowDetail),
                shadowResolutionScale = minOf(current.shadowResolutionScale, constrained.shadowResolutionScale),
                glowOn = current.glowOn && constrained.glowOn,
                dynamicSkyIbl = current.dynamicSkyIbl && constrained.dynamicSkyIbl,
                vramBudgetMb = minOf(current.vramBudgetMb, constrained.vramBudgetMb),
                maxTextureDimension = minOf(current.maxTextureDimension, constrained.maxTextureDimension),
                maxAvatarComplexity = if (current.maxAvatarComplexity == 0 || current.maxAvatarComplexity > constrained.maxAvatarComplexity) {
                    constrained.maxAvatarComplexity
                } else {
                    current.maxAvatarComplexity
                },
                antiAliasingMode = if (current.antiAliasingMode.ordinal > constrainedAa.ordinal) {
                    constrainedAa
                } else {
                    current.antiAliasingMode
                },
                ssaoQuality = if (current.ssaoQuality.ordinal > constrainedSsao.ordinal) {
                    constrainedSsao
                } else {
                    current.ssaoQuality
                },
                keepWorldSceneInBackground = current.keepWorldSceneInBackground && constrained.keepWorldSceneInBackground,
                predictiveTexturePreloading = current.predictiveTexturePreloading && constrained.predictiveTexturePreloading,
                auroraGodRaysEnabled = current.auroraGodRaysEnabled && constrained.auroraGodRaysEnabled,
                auroraSkyEnabled = current.auroraSkyEnabled && constrained.auroraSkyEnabled,
                pbrMaterialsEnabled = current.pbrMaterialsEnabled && constrained.pbrMaterialsEnabled,
                avatarPhysicsDetail = minOf(current.avatarPhysicsDetail, constrained.avatarPhysicsDetail),
            )
        }

        val cappedDrawDistance = clampDrawDistance(current.drawDistanceMeters, caps)
        val cappedComplexity = clampAvatarComplexity(current.maxAvatarComplexity, caps)
        val cappedTextureDim = CellularDataSaverPolicy.effectiveMaxTextureDimension(
            savedDimension = current.maxTextureDimension,
            saverActive = caps.cellularDataSaverActive,
            preset = caps.cellularDataSaverPreset,
        )
        val cappedPreload = CellularDataSaverPolicy.effectivePredictivePreloading(
            savedEnabled = current.predictiveTexturePreloading,
            saverActive = caps.cellularDataSaverActive,
        )
        val result = current.copy(
            drawDistanceMeters = cappedDrawDistance,
            maxAvatarComplexity = cappedComplexity,
            maxTextureDimension = cappedTextureDim,
            predictiveTexturePreloading = cappedPreload,
        ).clamped()
        return ClampedGraphicsSnapshot(
            snapshot = result,
            clamped = result != normalizedInput,
        )
    }

    private fun clampSnapshotToUpperBound(
        snapshot: GraphicsQualitySnapshot,
        ceiling: GraphicsQualitySnapshot,
    ): GraphicsQualitySnapshot = snapshot.copy(
        drawDistanceMeters = minOf(snapshot.drawDistanceMeters, ceiling.drawDistanceMeters),
        maxDrawnObjects = minOf(snapshot.maxDrawnObjects, ceiling.maxDrawnObjects),
        lodFactor = minOf(snapshot.lodFactor, ceiling.lodFactor),
        shadowDetail = minOf(snapshot.shadowDetail, ceiling.shadowDetail),
        shadowResolutionScale = minOf(snapshot.shadowResolutionScale, ceiling.shadowResolutionScale),
        glowOn = snapshot.glowOn && ceiling.glowOn,
        bounceLightLevel = minOf(snapshot.bounceLightLevel, ceiling.bounceLightLevel),
        adaptiveExposure = snapshot.adaptiveExposure && ceiling.adaptiveExposure,
        dynamicSkyIbl = snapshot.dynamicSkyIbl && ceiling.dynamicSkyIbl,
        vramBudgetMb = minOf(snapshot.vramBudgetMb, ceiling.vramBudgetMb),
        maxTextureDimension = minOf(snapshot.maxTextureDimension, ceiling.maxTextureDimension),
        maxAvatarComplexity = if (snapshot.maxAvatarComplexity == 0 || snapshot.maxAvatarComplexity > ceiling.maxAvatarComplexity) {
            ceiling.maxAvatarComplexity
        } else {
            snapshot.maxAvatarComplexity
        },
        antiAliasingMode = if (snapshot.antiAliasingMode.ordinal > ceiling.antiAliasingMode.ordinal) {
            ceiling.antiAliasingMode
        } else {
            snapshot.antiAliasingMode
        },
        ssaoQuality = if (snapshot.ssaoQuality.ordinal > ceiling.ssaoQuality.ordinal) {
            ceiling.ssaoQuality
        } else {
            snapshot.ssaoQuality
        },
        ssrEnabled = snapshot.ssrEnabled && ceiling.ssrEnabled,
        keepWorldSceneInBackground = snapshot.keepWorldSceneInBackground && ceiling.keepWorldSceneInBackground,
        predictiveTexturePreloading = snapshot.predictiveTexturePreloading && ceiling.predictiveTexturePreloading,
        auroraGodRaysEnabled = snapshot.auroraGodRaysEnabled && ceiling.auroraGodRaysEnabled,
        auroraSkyEnabled = snapshot.auroraSkyEnabled && ceiling.auroraSkyEnabled,
        pbrMaterialsEnabled = snapshot.pbrMaterialsEnabled && ceiling.pbrMaterialsEnabled,
        avatarPhysicsDetail = minOf(snapshot.avatarPhysicsDetail, ceiling.avatarPhysicsDetail),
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
        val maxPresetLevel = maxPresetLevelForCaps(caps)
        val effectivePreset = requestedPreset?.let { preset ->
            if (preset.level > maxPresetLevel) {
                clamped = true
                GraphicsPreset.entries.firstOrNull { it.level == maxPresetLevel } ?: GraphicsPreset.LOW
            } else {
                preset
            }
        }

        val maxDrawDistance = maxDrawDistanceForCaps(caps)
        val effectiveDrawDistance = minOf(clean.drawDistanceMeters, maxDrawDistance)
        if (effectiveDrawDistance < clean.drawDistanceMeters) {
            clamped = true
        }

        val maxComplexityCap = maxAvatarComplexityForCaps(caps)
        val effectiveComplexity = if (maxComplexityCap != null) {
            if (clean.maxAvatarComplexity == 0 || clean.maxAvatarComplexity > maxComplexityCap) {
                clamped = true
                maxComplexityCap
            } else {
                clean.maxAvatarComplexity
            }
        } else {
            clean.maxAvatarComplexity
        }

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

        val effectivePresetSnapshot = effectivePreset?.toSnapshot()?.let { base ->
            val withOverrides = base.copy(
                drawDistanceMeters = effectiveDrawDistance,
                maxAvatarComplexity = effectiveComplexity,
            )
            val clampedResult = clampGraphicsSnapshot(withOverrides, caps)
            if (clampedResult.clamped) {
                clamped = true
            }
            clampedResult.snapshot
        }

        val effective = clean.copy(
            graphicsPresetKey = effectivePreset?.key,
            drawDistanceMeters = effectiveDrawDistance,
            maxAvatarComplexity = effectiveComplexity,
            musicOn = effectiveMusicOn,
            mediaOn = effectiveMediaOn,
        )

        return ParcelVenueResolvedApply(
            requested = clean,
            effective = effective,
            effectiveGraphicsPreset = effectivePreset,
            effectivePresetSnapshot = effectivePresetSnapshot,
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
            if (gridChanged && activeBaseline != null) {
                revertActiveBaselineLocked(emitRevertBanner = false)
            }
            lastGridScope = cleanScope

            if (!location.isConnected) {
                if (activeBaseline != null) {
                    revertActiveBaselineLocked(emitRevertBanner = false)
                }
                lastLocationKey = null
                skippedKeyForCurrentVisit = null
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
                val baseline = activeBaseline ?: captureBaseline().also { activeBaseline = it }
                val caps = captureRuntimeCaps()
                val currentSettings = captureBaseline().venueSnapshot
                val resolved = ParcelVenueProfilePolicy.resolveApply(
                    requested = matched.snapshot,
                    caps = caps,
                    currentSettings = currentSettings,
                )
                applyProfileSnapshot(resolved)
                activeAppliedProfile = matched
                pendingBannerAction = PendingVenueBannerAction.UndoApply(
                    appliedProfileKey = matched.key,
                    baseline = baseline,
                )
                val parcelLabel = matched.parcelName.ifBlank { parcel?.name.orEmpty().ifBlank { DEFAULT_VENUE_LABEL } }
                emitBanner(
                    AutomationBannerState(
                        executionId = bannerIdCounter.incrementAndGet(),
                        ruleName = VENUE_BANNER_TITLE,
                        routineName = parcelLabel,
                        message = "Applied venue profile for $parcelLabel",
                        canUndo = true,
                        isRunning = false,
                        actionLabel = ACTION_UNDO,
                        isVenueProfile = true,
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
                parcelName = parcel.name.ifBlank { existing?.parcelName.orEmpty().ifBlank { DEFAULT_VENUE_LABEL } },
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
            if (paused) {
                if (activeAppliedProfile?.key?.matches(profile.key) == true && activeBaseline != null) {
                    revertActiveBaselineLocked(emitRevertBanner = false)
                }
                skippedKeyForCurrentVisit = profile.key
            } else {
                skippedKeyForCurrentVisit = null
                val baseline = activeBaseline ?: captureBaseline().also { activeBaseline = it }
                val caps = captureRuntimeCaps()
                val currentSettings = captureBaseline().venueSnapshot
                val resolved = ParcelVenueProfilePolicy.resolveApply(
                    requested = updated.snapshot,
                    caps = caps,
                    currentSettings = currentSettings,
                )
                applyProfileSnapshot(resolved)
                activeAppliedProfile = updated
                pendingBannerAction = PendingVenueBannerAction.UndoApply(
                    appliedProfileKey = updated.key,
                    baseline = baseline,
                )
            }
            val location = state.currentLocation
            publishStateLocked(
                location = location,
                currentKey = state.currentKey,
                savedProfile = updated,
                clamped = _uiState.value.clampedByDeviceLimits,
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
            val matched = if (location != null && location.parcel != null && location.gridScope == cleanScope) {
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

    private fun revertActiveBaselineLocked(emitRevertBanner: Boolean) {
        val baseline = activeBaseline ?: return
        val exited = activeAppliedProfile
        val caps = captureRuntimeCaps()
        restoreBaseline(baseline, caps)
        activeBaseline = null
        activeAppliedProfile = null
        if (emitRevertBanner && exited != null) {
            pendingBannerAction = PendingVenueBannerAction.KeepReverted(exited)
            val parcelLabel = exited.parcelName.ifBlank { DEFAULT_VENUE_LABEL }
            emitBanner(
                AutomationBannerState(
                    executionId = bannerIdCounter.incrementAndGet(),
                    ruleName = VENUE_BANNER_TITLE,
                    routineName = parcelLabel,
                    message = "Restored settings after leaving $parcelLabel",
                    canUndo = true,
                    isRunning = false,
                    actionLabel = ACTION_KEEP,
                    isVenueProfile = true,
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
        const val VENUE_BANNER_TITLE: String = "Venue Profile"
        const val ACTION_UNDO: String = "Undo"
        const val ACTION_KEEP: String = "Keep"
        private const val DEFAULT_VENUE_LABEL: String = "Parcel"

        internal fun captureViewerBaseline(host: ViewerHost): ParcelVenueBaseline {
            val graphics = host.currentGraphicsSnapshot()
            val matchedPreset = WorldRenderOptimization.matchingPreset(graphics)
            val audio = host.audioSettings.value
            val venueSnapshot = ParcelVenueSnapshot(
                graphicsPresetKey = matchedPreset?.key,
                drawDistanceMeters = host.drawDistanceMeters.value,
                maxAvatarComplexity = host.maxAvatarComplexity.value,
                musicOn = audio.musicOn,
                musicVolume = audio.musicVolume,
                mediaOn = audio.mediaOn,
                voiceMuted = host.session.voice.microphoneMuted.value,
                miniMapVisible = host.miniMapState.value.visible,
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
                cellularDataSaverPreset = host.cellularDataSaverPreset.value,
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
            val presetSnap = resolved.effectivePresetSnapshot
            if (presetSnap != null) {
                host.applyRuntimeGraphicsSnapshotImpl(presetSnap)
            } else {
                host.applyRuntimeDrawDistanceAndComplexityImpl(
                    drawDistanceMeters = effective.drawDistanceMeters,
                    maxAvatarComplexity = effective.maxAvatarComplexity,
                )
                host.syncCellularDataSaverRuntime()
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
        }

        internal fun restoreBaselineToViewer(
            host: ViewerHost,
            baseline: ParcelVenueBaseline,
            caps: ParcelVenueRuntimeCaps,
        ) {
            val snap = baseline.venueSnapshot
            val clampedDrawDistance = ParcelVenueProfilePolicy.clampDrawDistance(snap.drawDistanceMeters, caps)
            val clampedComplexity = ParcelVenueProfilePolicy.clampAvatarComplexity(snap.maxAvatarComplexity, caps)
            val graphicsToRestore = ParcelVenueProfilePolicy.clampGraphicsSnapshot(
                snapshot = baseline.graphicsSnapshot.copy(
                    drawDistanceMeters = clampedDrawDistance,
                    maxAvatarComplexity = clampedComplexity,
                ),
                caps = caps,
            ).snapshot
            host.applyRuntimeGraphicsSnapshotImpl(graphicsToRestore)
            host.setAudio { current ->
                current.copy(
                    musicOn = if (caps.cellularDataSaverActive && !current.musicOn) false else snap.musicOn,
                    musicVolume = snap.musicVolume,
                    mediaOn = if (caps.cellularDataSaverActive && !current.mediaOn) false else snap.mediaOn,
                )
            }
            host.session.voice.setMicrophoneMuted(snap.voiceMuted)
            host.setMiniMapVisible(snap.miniMapVisible)
        }
    }
}
