package app.linkpoint.viewer

import app.linkpoint.core.env.AuroraRenderSettings
import app.linkpoint.core.env.EnvironmentSerializer
import app.linkpoint.core.env.ParsedEnvironmentSettings
import app.linkpoint.core.env.PhototoolsSkyPresets
import app.linkpoint.core.env.PhototoolsWaterPresets
import app.linkpoint.core.env.WeatherPreset
import app.linkpoint.core.env.WeatherSettings
import app.linkpoint.core.model.InventoryItem
import app.linkpoint.core.scene.CameraBookmark
import app.linkpoint.core.scene.CameraMode
import app.linkpoint.core.scene.CameraRig
import app.linkpoint.core.scene.CinematicLookSettings
import app.linkpoint.core.scene.RenderTierPolicy
import app.linkpoint.core.scene.SavedLookPreset
import app.linkpoint.core.scene.Vec3
import app.linkpoint.viewer.world.RenderEngineBackend
import app.linkpoint.viewer.world.shared.SharedFramePacingCoordinator
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import java.util.UUID

/**
 * Cohesive feature controller for Aurora dynamic weather, EEP editor handoff,
 * phototools sky presets, cinematic look presets, and unified visual scene presets,
 * delegated from [ViewerHost].
 */
class ViewerHostAuroraWeatherController(
    private val host: ViewerHost,
) : AuroraWeatherFacade {
    override val auroraSettings: StateFlow<AuroraRenderSettings>
        get() = host.auroraSettings

    override val weatherSettings: StateFlow<WeatherSettings>
        get() = host.weatherSettings

    override val phototoolsSkyState: StateFlow<PhototoolsSkyState>
        get() = host.phototoolsSkyState

    override val cinematicLook: StateFlow<CinematicLookSettings>
        get() = host.cinematicLook

    override val savedLookPresets: StateFlow<List<SavedLookPreset>>
        get() = host.savedLookPresets

    override val unifiedVisualPresets: StateFlow<List<UnifiedVisualPreset>>
        get() = host.unifiedVisualPresets

    override val activeUnifiedPresetId: StateFlow<String?>
        get() = host.activeUnifiedPresetId

    override val lastUnifiedPresetApplyResult: StateFlow<UnifiedPresetApplyResult?>
        get() = host.lastUnifiedPresetApplyResult

    override val pendingEepEditorSettingsItem: StateFlow<InventoryItem?>
        get() = host.pendingEepEditorSettingsItem

    override val pendingOpenEepEditor: StateFlow<Boolean>
        get() = host.pendingOpenEepEditor

    override fun setAuroraSkyEnabled(enabled: Boolean) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.prefs.auroraSkyEnabled = enabled
        host.auroraSettings.update { it.copy(skyAuroraEnabled = enabled).normalized() }
    }

    override fun setAuroraSkyIntensity(intensity: Float) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        val clamped = intensity.coerceIn(0f, 1f)
        host.prefs.auroraSkyIntensity = clamped
        host.auroraSettings.update { it.copy(skyAuroraIntensity = clamped).normalized() }
    }

    override fun setWeatherPreset(preset: WeatherPreset) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.prefs.weatherPresetKey = preset.name
        host.weatherSettings.value = preset.toSettings(
            shelterCullingEnabled = host.weatherSettings.value.shelterCullingEnabled,
        )
    }

    override fun updateWeatherSettings(next: WeatherSettings) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.prefs.weatherPresetKey = next.preset.name
        host.weatherSettings.value = next
    }

    override fun openEepEditorWithSettingsItem(item: InventoryItem) {
        if (!host.session.rlva.canSetEnvironment()) return
        host.pendingEepEditorSettingsItem.value = item
        host.pendingOpenEepEditor.value = true
    }

    override fun consumePendingEepEditorSettingsItem(): InventoryItem? {
        val current = host.pendingEepEditorSettingsItem.value
        if (current != null) {
            host.pendingEepEditorSettingsItem.value = null
        }
        return current
    }

    override fun consumePendingOpenEepEditor(): Boolean {
        val current = host.pendingOpenEepEditor.value
        if (current) {
            host.pendingOpenEepEditor.value = false
        }
        return current
    }

    override fun setPhototoolsSkyPreset(
        preset: String,
        azimuthDeg: Float?,
        elevationDeg: Float?,
        activeAssetId: UUID?,
    ) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        var nextState = PhototoolsSkyState()
        host.phototoolsSkyState.update { current ->
            PhototoolsSkyStateCodec.sanitizeSkyState(
                current.copy(
                    activePreset = preset,
                    sunAzimuthDeg = azimuthDeg ?: current.sunAzimuthDeg,
                    sunElevationDeg = elevationDeg ?: current.sunElevationDeg,
                    activeAssetId = activeAssetId,
                ),
            ).also { nextState = it }
        }
        // Only persist shared built-in sky presets and sun angles to global preferences;
        // inventory EEP asset UUIDs and their display names are session-transient.
        if (nextState.activeAssetId == null) {
            host.prefs.savePhototoolsSkyState(nextState)
        }
    }

    override fun setPhototoolsWaterPreset(preset: String) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        var nextState = PhototoolsSkyState()
        host.phototoolsSkyState.update { current ->
            PhototoolsSkyStateCodec.sanitizeSkyState(
                current.copy(activeWaterPreset = preset),
            ).also { nextState = it }
        }
        if (nextState.activeAssetId == null) {
            host.prefs.savePhototoolsSkyState(nextState)
        }
    }

    override suspend fun applyInventorySettingsLocally(item: InventoryItem): ParsedEnvironmentSettings? {
        val resolved = host.session.inventory.value.resolveItem(item)
        val assetId = resolved.assetId?.takeUnless { it.mostSignificantBits == 0L && it.leastSignificantBits == 0L }
            ?: throw IllegalArgumentException("This Settings item has no valid asset UUID.")
        val parsed = host.session.applySettingsAssetLocally(assetId) ?: return null
        val activeSample = host.session.environment.value.sample(System.currentTimeMillis() / 1000.0)
        val (azDeg, elDeg) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(activeSample.sky.sunRotation)
        setPhototoolsSkyPreset(
            preset = item.name.ifBlank { parsed.name },
            azimuthDeg = azDeg,
            elevationDeg = elDeg,
            activeAssetId = assetId,
        )
        return parsed
    }

    override fun useSharedEnvironment(): Boolean {
        if (!host.session.clearFixedEnvironment()) return false
        setPhototoolsWaterPreset(PhototoolsWaterPresets.REGION)
        setPhototoolsSkyPreset(preset = "Region", activeAssetId = null)
        return true
    }

    override fun updateCinematicLook(next: CinematicLookSettings) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        val sanitized = next.sanitized()
        host.cinematicLook.value = sanitized
        host.prefs.saveCinematicLook(sanitized)
    }

    override fun resetCinematicLook() {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        host.cinematicLook.value = CinematicLookSettings.DEFAULT
        host.prefs.saveCinematicLook(CinematicLookSettings.DEFAULT)
    }

    override fun saveCurrentLookPreset(name: String) {
        val updated = upsertSavedLookPreset(
            existing = host.savedLookPresets.value,
            name = name,
            settings = host.cinematicLook.value,
        ) ?: return
        host.savedLookPresets.value = updated
        host.prefs.saveSavedLookPresets(updated)
    }

    override fun applySavedLookPreset(preset: SavedLookPreset) {
        if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) return
        updateCinematicLook(preset.settings.sanitized())
    }

    override fun deleteSavedLookPreset(id: String) {
        val updated = removeSavedLookPreset(host.savedLookPresets.value, id)
        if (updated == host.savedLookPresets.value) return
        host.savedLookPresets.value = updated
        host.prefs.saveSavedLookPresets(updated)
    }

    override fun saveUnifiedVisualPreset(
        name: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig?,
    ): UnifiedVisualPreset? {
        val cleanName = UnifiedVisualPreset.sanitizeName(name)
        if (cleanName.isEmpty()) return null
        val sky = if (UnifiedPresetDomain.SKY in includeDomains) {
            val skyState = host.phototoolsSkyState.value
            UnifiedSkySnapshot.from(
                skyState = skyState,
                weatherPreset = host.weatherSettings.value.preset,
                activeAssetGridKey = skyState.activeAssetId?.let { host.activeGridCacheKey.value },
            )
        } else {
            null
        }
        val look = if (UnifiedPresetDomain.LOOK in includeDomains) {
            host.cinematicLook.value.sanitized()
        } else {
            null
        }
        val quality = if (UnifiedPresetDomain.QUALITY in includeDomains) {
            UnifiedQualitySnapshot.from(host.currentGraphicsSnapshot())
        } else {
            null
        }
        val camera = if (UnifiedPresetDomain.CAMERA in includeDomains && cameraRig != null) {
            captureCameraBookmarkForUnifiedPreset(cameraRig, cleanName)
        } else {
            null
        }
        val (updated, saved) = upsertUnifiedVisualPreset(
            existing = host.unifiedVisualPresets.value,
            name = cleanName,
            sky = sky,
            look = look,
            quality = quality,
            camera = camera,
        ) ?: return null
        host.unifiedVisualPresets.value = updated
        host.prefs.saveUnifiedVisualPresets(updated)
        host.activeUnifiedPresetId.value = saved.id
        host.lastUnifiedPresetApplyResult.value = null
        return saved
    }

    override fun overwriteUnifiedVisualPreset(
        id: String,
        includeDomains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig?,
    ): UnifiedVisualPreset? {
        val existingPreset = host.unifiedVisualPresets.value.firstOrNull { it.id == id } ?: return null
        val sky = if (UnifiedPresetDomain.SKY in includeDomains) {
            val skyState = host.phototoolsSkyState.value
            UnifiedSkySnapshot.from(
                skyState = skyState,
                weatherPreset = host.weatherSettings.value.preset,
                activeAssetGridKey = skyState.activeAssetId?.let { host.activeGridCacheKey.value },
            )
        } else {
            null
        }
        val look = if (UnifiedPresetDomain.LOOK in includeDomains) {
            host.cinematicLook.value.sanitized()
        } else {
            null
        }
        val quality = if (UnifiedPresetDomain.QUALITY in includeDomains) {
            UnifiedQualitySnapshot.from(host.currentGraphicsSnapshot())
        } else {
            null
        }
        val camera = if (UnifiedPresetDomain.CAMERA in includeDomains && cameraRig != null) {
            captureCameraBookmarkForUnifiedPreset(cameraRig, existingPreset.name, id = existingPreset.id)
        } else {
            null
        }
        val (updated, saved) = overwriteUnifiedVisualPreset(
            existing = host.unifiedVisualPresets.value,
            id = id,
            sky = sky,
            look = look,
            quality = quality,
            camera = camera,
        ) ?: return null
        host.unifiedVisualPresets.value = updated
        host.prefs.saveUnifiedVisualPresets(updated)
        host.activeUnifiedPresetId.value = saved.id
        return saved
    }

    override fun renameUnifiedVisualPreset(
        id: String,
        newName: String,
    ): Boolean {
        val updated = renameUnifiedVisualPreset(host.unifiedVisualPresets.value, id, newName) ?: return false
        host.unifiedVisualPresets.value = updated
        host.prefs.saveUnifiedVisualPresets(updated)
        return true
    }

    override fun deleteUnifiedVisualPreset(id: String) {
        val updated = removeUnifiedVisualPreset(host.unifiedVisualPresets.value, id)
        if (updated == host.unifiedVisualPresets.value) return
        host.unifiedVisualPresets.value = updated
        host.prefs.saveUnifiedVisualPresets(updated)
        if (host.activeUnifiedPresetId.value == id) {
            host.activeUnifiedPresetId.value = null
        }
        if (host.lastUnifiedPresetApplyResult.value?.presetId == id) {
            host.lastUnifiedPresetApplyResult.value = null
        }
    }

    override suspend fun applyUnifiedVisualPreset(
        preset: UnifiedVisualPreset,
        domains: Set<UnifiedPresetDomain>,
        cameraRig: CameraRig?,
        onCameraChanged: () -> Unit,
    ): UnifiedPresetApplyResult {
        val cleanPreset = preset.sanitized()
        val applied = LinkedHashSet<UnifiedPresetDomain>()
        val skipped = LinkedHashMap<UnifiedPresetDomain, UnifiedPresetSkipReason>()
        val clamped = LinkedHashMap<UnifiedPresetDomain, UnifiedPresetClampReason>()

        // 1. Sky & Weather (EEP)
        if (UnifiedPresetDomain.SKY in domains) {
            val skySnapshot = cleanPreset.sky
            if (skySnapshot == null) {
                skipped[UnifiedPresetDomain.SKY] = UnifiedPresetSkipReason.DOMAIN_NOT_IN_PRESET
            } else if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) {
                skipped[UnifiedPresetDomain.SKY] = UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED
            } else {
                val assetId = skySnapshot.activeAssetId
                if (assetId != null) {
                    val expectedGridKey = skySnapshot.activeAssetGridKey?.trim().orEmpty()
                    val currentGridKey = host.activeGridCacheKey.value.trim()
                    if (expectedGridKey.isEmpty() || expectedGridKey != currentGridKey) {
                        skipped[UnifiedPresetDomain.SKY] = UnifiedPresetSkipReason.INVENTORY_ASSET_UNAVAILABLE
                    } else {
                        val parsed = try {
                            host.session.applySettingsAssetLocally(assetId)
                        } catch (ce: CancellationException) {
                            throw ce
                        } catch (_: Throwable) {
                            null
                        }
                        if (parsed == null) {
                            skipped[UnifiedPresetDomain.SKY] = UnifiedPresetSkipReason.INVENTORY_ASSET_UNAVAILABLE
                        } else {
                            val activeSample = host.session.environment.value.sample(System.currentTimeMillis() / 1000.0)
                            val (azDeg, elDeg) = EnvironmentSerializer.quatToAzimuthAltitudeDeg(activeSample.sky.sunRotation)
                            setPhototoolsSkyPreset(
                                preset = skySnapshot.activePreset.ifBlank { parsed.name },
                                azimuthDeg = azDeg,
                                elevationDeg = elDeg,
                                activeAssetId = assetId,
                            )
                            setWeatherPreset(skySnapshot.weatherPreset)
                            applied += UnifiedPresetDomain.SKY
                        }
                    }
                } else {
                    val resolvedSky = PhototoolsSkyPresets.resolveSkyForState(
                        activePreset = skySnapshot.activePreset,
                        sunAzimuthDeg = skySnapshot.sunAzimuthDeg,
                        sunElevationDeg = skySnapshot.sunElevationDeg,
                    )
                    if (resolvedSky == null) {
                        val _ = useSharedEnvironment()
                    } else {
                        val preservedWater = PhototoolsWaterPresets.resolveWaterForPreset(
                            host.phototoolsSkyState.value.activeWaterPreset,
                        ) ?: host.session.environment.value.sample(System.currentTimeMillis() / 1000.0).water
                        host.session.setFixedEnvironment(resolvedSky, preservedWater)
                        setPhototoolsSkyPreset(
                            preset = skySnapshot.activePreset,
                            azimuthDeg = skySnapshot.sunAzimuthDeg,
                            elevationDeg = skySnapshot.sunElevationDeg,
                            activeAssetId = null,
                        )
                    }
                    setWeatherPreset(skySnapshot.weatherPreset)
                    applied += UnifiedPresetDomain.SKY
                }
            }
        }

        // 2. PostFX Look (CinematicLookSettings)
        if (UnifiedPresetDomain.LOOK in domains) {
            val lookSnapshot = cleanPreset.look
            if (lookSnapshot == null) {
                skipped[UnifiedPresetDomain.LOOK] = UnifiedPresetSkipReason.DOMAIN_NOT_IN_PRESET
            } else if (host.rlvaEnabled.value && !host.session.rlva.canSetEnvironment()) {
                skipped[UnifiedPresetDomain.LOOK] = UnifiedPresetSkipReason.RLVA_ENVIRONMENT_LOCKED
            } else {
                val postFxBlockReason = resolvePostFxBlockReason()
                if (postFxBlockReason != null) {
                    skipped[UnifiedPresetDomain.LOOK] = postFxBlockReason
                } else {
                    updateCinematicLook(lookSnapshot)
                    applied += UnifiedPresetDomain.LOOK
                }
            }
        }

        // 3. Photography Render Quality (clamped to active tier/power/thermal policy before persisting)
        if (UnifiedPresetDomain.QUALITY in domains) {
            val qualitySnapshot = cleanPreset.quality
            if (qualitySnapshot == null) {
                skipped[UnifiedPresetDomain.QUALITY] = UnifiedPresetSkipReason.DOMAIN_NOT_IN_PRESET
            } else {
                val telemetry = host.displayPowerMonitor.telemetry.value
                val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
                    batterySaverEnabled = host.batterySaverEnabled.value,
                    telemetry = telemetry,
                )
                val effectiveQuality = resolveEffectiveUnifiedQuality(
                    requested = qualitySnapshot,
                    deviceTier = host.deviceTier,
                    effectiveBatterySaver = effectiveBatterySaver,
                    thermalTier = telemetry.powerState.thermalTier,
                    renderBackendStatus = host.renderBackendStatus.value,
                )
                val q = effectiveQuality.quality
                host.setShadowDetail(q.shadowDetail)
                host.setShadowResolutionScale(q.shadowResolutionScale)
                host.setLodFactor(q.lodFactor)
                host.setAntiAliasingMode(q.antiAliasingMode)
                host.setSsaoQuality(q.ssaoQuality)
                host.setSsrEnabled(q.ssrEnabled)
                host.setGlowOn(q.glowOn)
                host.setDynamicSkyIbl(q.dynamicSkyIbl)
                effectiveQuality.clampReason?.let { reason ->
                    clamped[UnifiedPresetDomain.QUALITY] = reason
                }
                applied += UnifiedPresetDomain.QUALITY
            }
        }

        // 4. Camera Pose (CameraBookmark)
        if (UnifiedPresetDomain.CAMERA in domains) {
            val cameraSnapshot = cleanPreset.camera
            if (cameraSnapshot == null) {
                skipped[UnifiedPresetDomain.CAMERA] = UnifiedPresetSkipReason.DOMAIN_NOT_IN_PRESET
            } else if (cameraRig == null) {
                skipped[UnifiedPresetDomain.CAMERA] = UnifiedPresetSkipReason.CAMERA_RIG_UNAVAILABLE
            } else {
                cameraRig.applyBookmark(cameraSnapshot)
                onCameraChanged()
                applied += UnifiedPresetDomain.CAMERA
            }
        }

        val result = UnifiedPresetApplyResult(
            presetId = cleanPreset.id,
            presetName = cleanPreset.name,
            appliedDomains = applied,
            skippedDomains = skipped,
            clampedDomains = clamped,
        )
        if (applied.isNotEmpty()) {
            host.activeUnifiedPresetId.value = cleanPreset.id
        }
        host.lastUnifiedPresetApplyResult.value = result
        return result
    }

    override fun clearUnifiedPresetNotice() {
        host.lastUnifiedPresetApplyResult.value = null
    }

    private fun resolvePostFxBlockReason(): UnifiedPresetSkipReason? {
        val telemetry = host.displayPowerMonitor.telemetry.value
        val effectiveBatterySaver = SharedFramePacingCoordinator.resolveEffectiveBatterySaver(
            batterySaverEnabled = host.batterySaverEnabled.value,
            telemetry = telemetry,
        )
        if (effectiveBatterySaver) return UnifiedPresetSkipReason.POSTFX_BATTERY_SAVER
        if (telemetry.powerState.isThermalProtectionActive) return UnifiedPresetSkipReason.POSTFX_THERMAL_THROTTLING
        if (telemetry.powerState.isThermalPreThrottle) return UnifiedPresetSkipReason.POSTFX_THERMAL_PRE_THROTTLE
        if (RenderTierPolicy.forTier(host.deviceTier).capOptionalPostFx) {
            return UnifiedPresetSkipReason.POSTFX_CONSTRAINED_TIER
        }
        val status = host.renderBackendStatus.value
        val isFilament = status.activeBackend == RenderEngineBackend.FILAMENT
        if (!isFilament && status.detectedGlesMajor in 1..2) {
            return UnifiedPresetSkipReason.POSTFX_GLES2_UNSUPPORTED
        }
        return null
    }

    private fun captureCameraBookmarkForUnifiedPreset(
        cameraRig: CameraRig,
        name: String,
        id: String = UUID.randomUUID().toString().take(8),
    ): CameraBookmark = CameraBookmark(
        id = id,
        name = name.trim().take(CameraBookmark.MAX_NAME_LENGTH).ifEmpty { "Scene Camera" },
        yaw = cameraRig.yaw,
        pitch = cameraRig.pitch,
        distance = cameraRig.distance,
        fovDegrees = cameraRig.fovDegrees,
        mode = cameraRig.mode,
        focusTarget = if (cameraRig.mode == CameraMode.FOCUS) cameraRig.focusTarget?.fallbackPosition else null,
        freeOffset = if (cameraRig.mode == CameraMode.FREE_PAN) cameraRig.freeOffset else Vec3.ZERO,
        rollDegrees = cameraRig.rollDegrees,
        flycamEyePosition = if (cameraRig.mode == CameraMode.FLYCAM) cameraRig.flycamEyePosition else null,
    )
}

internal fun ViewerHost.clearSessionTransientSkyState() {
    phototoolsSkyState.update { current ->
        if (current.activeAssetId != null) {
            prefs.loadPhototoolsSkyState()
        } else {
            current
        }
    }
}
