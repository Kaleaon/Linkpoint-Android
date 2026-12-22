package app.linkpoint.viewer

import app.linkpoint.core.DeviceTier
import app.linkpoint.core.cache.BackgroundAssetCacheEngine
import app.linkpoint.core.scene.PredictiveTexturePreloader
import app.linkpoint.viewer.net.CellularDataSaverPolicy
import app.linkpoint.viewer.world.DevicePowerState
import app.linkpoint.viewer.world.DisplayPowerTelemetry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Centralized reactive policy for predictive texture preloading and background avatar prefetching.
 *
 * Combines saved user preference, live [DeviceTier], app/OS battery saver, thermal protection,
 * and active cellular data saver without mutating saved user preferences.
 */
internal object ReactivePreloadingPolicy {

    fun resolveEffectivePredictivePreloading(
        savedEnabled: Boolean,
        deviceTier: DeviceTier,
        batterySaverEnabled: Boolean,
        powerState: DevicePowerState,
        cellularDataSaverActive: Boolean,
    ): Boolean = CellularDataSaverPolicy.effectivePredictivePreloading(
        savedEnabled = savedEnabled,
        saverActive = cellularDataSaverActive,
    ) &&
        deviceTier != DeviceTier.CONSTRAINED &&
        !powerState.isEffectiveBatterySaver(batterySaverEnabled) &&
        !powerState.isThermalProtectionActive

    fun resolveAvatarPrefetchMaxAvatars(deviceTier: DeviceTier): Int = if (deviceTier == DeviceTier.CONSTRAINED) {
        BackgroundAssetCacheEngine.CONSTRAINED_PREFETCH_MAX_AVATARS
    } else {
        BackgroundAssetCacheEngine.DEFAULT_PREFETCH_MAX_AVATARS
    }

    fun effectivePredictivePreloadingFlow(host: ViewerHost): StateFlow<Boolean> = effectivePredictivePreloadingFlow(
        scope = host.scope,
        predictiveTexturePreloading = host.predictiveTexturePreloading,
        deviceTierState = host.deviceTierState,
        batterySaverEnabled = host.batterySaverEnabled,
        displayPowerTelemetry = host.displayPowerMonitor.telemetry,
        cellularDataSaverActive = host.cellularDataSaverActive,
    )

    fun effectivePredictivePreloadingFlow(
        scope: CoroutineScope,
        predictiveTexturePreloading: StateFlow<Boolean>,
        deviceTierState: StateFlow<DeviceTier>,
        batterySaverEnabled: StateFlow<Boolean>,
        displayPowerTelemetry: StateFlow<DisplayPowerTelemetry>,
        cellularDataSaverActive: StateFlow<Boolean>,
    ): StateFlow<Boolean> = combine(
        predictiveTexturePreloading,
        deviceTierState,
        batterySaverEnabled,
        displayPowerTelemetry,
        cellularDataSaverActive,
    ) { savedEnabled, tier, appBatterySaver, telemetry, dataSaverActive ->
        resolveEffectivePredictivePreloading(
            savedEnabled = savedEnabled,
            deviceTier = tier,
            batterySaverEnabled = appBatterySaver,
            powerState = telemetry.powerState,
            cellularDataSaverActive = dataSaverActive,
        )
    }.stateIn(
        scope = scope,
        started = SharingStarted.Eagerly,
        initialValue = resolveEffectivePredictivePreloading(
            savedEnabled = predictiveTexturePreloading.value,
            deviceTier = deviceTierState.value,
            batterySaverEnabled = batterySaverEnabled.value,
            powerState = displayPowerTelemetry.value.powerState,
            cellularDataSaverActive = cellularDataSaverActive.value,
        ),
    )

    fun avatarPrefetchMaxAvatarsFlow(
        scope: CoroutineScope,
        deviceTierState: StateFlow<DeviceTier>,
    ): StateFlow<Int> = deviceTierState
        .map { tier -> resolveAvatarPrefetchMaxAvatars(tier) }
        .stateIn(
            scope = scope,
            started = SharingStarted.Eagerly,
            initialValue = resolveAvatarPrefetchMaxAvatars(deviceTierState.value),
        )

    fun bindPredictivePreloader(
        scope: CoroutineScope,
        effectivePredictivePreloading: StateFlow<Boolean>,
        predictivePreloader: PredictiveTexturePreloader,
    ) {
        val _ = scope.launch {
            effectivePredictivePreloading.collect { enabled ->
                predictivePreloader.enabled = enabled
            }
        }
    }
}
