package app.linkpoint.viewer

import app.linkpoint.core.model.ParcelInfo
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
) {
    val hasActiveLimits: Boolean
        get() = cellularDataSaverActive || batterySaverActive || thermalProtectionActive || thermalPreThrottle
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
        val maxPresetLevel = when {
            caps.thermalProtectionActive -> GraphicsPreset.LOW.level
            caps.batterySaverActive || caps.thermalPreThrottle -> GraphicsPreset.LOW_MID.level
            else -> Int.MAX_VALUE
        }
        val effectivePreset = requestedPreset?.let { preset ->
            if (preset.level > maxPresetLevel) {
                clamped = true
                GraphicsPreset.entries.firstOrNull { it.level == maxPresetLevel } ?: GraphicsPreset.LOW
            } else {
                preset
            }
        }

        val maxDrawDistance = when {
            caps.thermalProtectionActive -> THERMAL_MAX_DRAW_DISTANCE_METERS
            caps.batterySaverActive || caps.thermalPreThrottle -> BATTERY_SAVER_MAX_DRAW_DISTANCE_METERS
            else -> ParcelVenueSnapshot.MAX_DRAW_DISTANCE_METERS
        }
        val effectiveDrawDistance = minOf(clean.drawDistanceMeters, maxDrawDistance)
        if (effectiveDrawDistance < clean.drawDistanceMeters) {
            clamped = true
        }

        val maxComplexityCap = when {
            caps.thermalProtectionActive -> THERMAL_MAX_AVATAR_COMPLEXITY
            caps.batterySaverActive || caps.thermalPreThrottle -> BATTERY_SAVER_MAX_AVATAR_COMPLEXITY
            else -> null
        }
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
            val matchedPreset = WorldRenderOptimization.matchingWorldPreset(
                snapshot = graphics,
                activeBackend = host.renderBackendStatus.value.activeBackend,
            )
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
            )
        }

        internal fun applyResolvedToViewer(
            host: ViewerHost,
            resolved: ParcelVenueResolvedApply,
        ) {
            resolved.effectivePresetSnapshot?.let { presetSnap ->
                host.applyGraphicsSnapshot(
                    presetSnap,
                    scope = GraphicsPresetApplyScope.WORLD_ONLY,
                )
            }
            val effective = resolved.effective
            host.setDrawDistanceMeters(effective.drawDistanceMeters)
            host.setMaxAvatarComplexity(effective.maxAvatarComplexity)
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
            val graphicsToRestore = if (caps.cellularDataSaverActive) {
                baseline.graphicsSnapshot.copy(
                    maxTextureDimension = CellularDataSaverPolicy.effectiveMaxTextureDimension(
                        savedDimension = baseline.graphicsSnapshot.maxTextureDimension,
                        saverActive = true,
                        preset = caps.cellularDataSaverPreset,
                    ),
                    predictiveTexturePreloading = CellularDataSaverPolicy.effectivePredictivePreloading(
                        savedEnabled = baseline.graphicsSnapshot.predictiveTexturePreloading,
                        saverActive = true,
                    ),
                )
            } else {
                baseline.graphicsSnapshot
            }
            host.applyGraphicsSnapshot(
                graphicsToRestore,
                scope = GraphicsPresetApplyScope.WORLD_ONLY,
            )
            val snap = baseline.venueSnapshot
            host.setDrawDistanceMeters(snap.drawDistanceMeters)
            host.setMaxAvatarComplexity(snap.maxAvatarComplexity)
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
