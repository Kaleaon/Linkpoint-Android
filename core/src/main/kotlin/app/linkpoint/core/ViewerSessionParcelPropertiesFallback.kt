package app.linkpoint.core

import app.linkpoint.core.model.ConnectionState
import app.linkpoint.core.model.ParcelSelectionBounds
import app.linkpoint.core.parcel.ParcelPropertiesRequestIntent
import app.linkpoint.core.scene.Vec3
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

internal const val DEFAULT_PARCEL_PROPERTIES_FALLBACK_INITIAL_DELAY_MS: Long = 1_500L
internal const val DEFAULT_PARCEL_PROPERTIES_FALLBACK_RETRY_INTERVAL_MS: Long = 2_000L
internal const val DEFAULT_PARCEL_PROPERTIES_FALLBACK_MAX_ATTEMPTS: Int = 3

internal fun parcelPropertiesFallbackCellAround(position: Vec3?): ParcelSelectionBounds {
    val defaultCoord = ParcelSelectionBounds.REGION_SIZE_METERS / 2f
    val x = position?.x?.takeIf { it.isFinite() } ?: defaultCoord
    val y = position?.y?.takeIf { it.isFinite() } ?: defaultCoord
    return ParcelSelectionBounds.fromDragPoints(x, y, x, y)
}

internal fun ViewerSession.cancelRegionEntryParcelPropertiesFallback() {
    parcelPropertiesFallbackJob.getAndSet(null)?.cancel()
}

internal fun ViewerSession.scheduleRegionEntryParcelPropertiesFallback(expectedCapsGen: Long) {
    if (_parcel.value != null) {
        cancelRegionEntryParcelPropertiesFallback()
        return
    }
    val maxAttempts = parcelPropertiesFallbackMaxAttempts
    if (maxAttempts <= 0) {
        cancelRegionEntryParcelPropertiesFallback()
        return
    }
    val initialDelayMs = parcelPropertiesFallbackInitialDelayMs.coerceAtLeast(0L)
    val retryIntervalMs = parcelPropertiesFallbackRetryIntervalMs.coerceAtLeast(0L)
    lateinit var job: Job
    job = scope.launch(start = CoroutineStart.LAZY) {
        for (attempt in 0 until maxAttempts) {
            val delayMs = if (attempt == 0) initialDelayMs else retryIntervalMs
            if (delayMs > 0L) {
                parcelPropertiesFallbackDelay(delayMs)
            }
            if (
                !isActive ||
                capsGeneration.get() != expectedCapsGen ||
                _parcel.value != null ||
                tearingDown ||
                _state.value != ConnectionState.CONNECTED ||
                circuit == null
            ) {
                break
            }
            val cell = parcelPropertiesFallbackCellAround(_agentPosition.value)
            val sent = requestParcelProperties(
                west = cell.west,
                south = cell.south,
                east = cell.east,
                north = cell.north,
                snapSelection = false,
                intent = ParcelPropertiesRequestIntent.CURRENT_PARCEL_REFRESH,
            )
            if (!sent) {
                break
            }
        }
    }
    val _ = job.invokeOnCompletion {
        val _ = parcelPropertiesFallbackJob.compareAndSet(job, null)
    }
    parcelPropertiesFallbackJob.getAndSet(job)?.cancel()
    val _ = job.start()
}
