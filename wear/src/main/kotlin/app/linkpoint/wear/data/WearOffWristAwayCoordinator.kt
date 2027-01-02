package app.linkpoint.wear.data

import android.app.ForegroundServiceStartNotAllowedException
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorManager
import android.os.Build
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Reconciles [WearOffWristAwayService] lifecycle against [WearPresenceStore] opt-in state,
 * phone session connectivity, and hardware off-body sensor availability.
 */
object WearOffWristAwayCoordinator {
    private const val TAG = "LinkpointWearOffWrist"

    enum class ReconcileResult {
        STARTED,
        ALREADY_RUNNING,
        STOPPED,
        DEFERRED_BACKGROUND_START,
    }

    private val _startDeferred = MutableStateFlow(false)
    val startDeferred: StateFlow<Boolean> = _startDeferred.asStateFlow()

    internal var sensorAvailabilityProvider: (Context) -> Boolean = ::hasHardwareOffBodySensor

    internal var serviceStarter: (Context, Intent) -> Unit = { context, intent ->
        ContextCompat.startForegroundService(context, intent)
    }

    internal var serviceStopper: (Context, Intent) -> Unit = { context, intent ->
        val _ = runCatching { context.stopService(intent) }
    }

    internal var runningStateProvider: () -> Boolean = { WearOffWristAwayService.isRunning }

    fun isSensorAvailable(context: Context): Boolean {
        val appContext = context.applicationContext ?: context
        return runCatching { sensorAvailabilityProvider(appContext) }.getOrDefault(false)
    }

    /**
     * Starts [WearOffWristAwayService] if and only if Auto Away is opted in, the phone session is
     * connected, and [Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT] is available; otherwise stops it.
     *
     * Background foreground-service start restrictions are caught and recorded via [startDeferred]
     * so background Data Layer updates never crash `:wear`.
     */
    fun reconcile(context: Context): ReconcileResult {
        val appContext = context.applicationContext ?: context
        val snapshot = WearPresenceStore.read(appContext)
        val enabled = WearPresenceStore.offWristAwayEnabled.value
        val shouldRun = enabled && snapshot.connected && isSensorAvailable(appContext)

        if (!shouldRun) {
            _startDeferred.value = false
            serviceStopper(appContext, WearOffWristAwayService.createStopIntent(appContext))
            return ReconcileResult.STOPPED
        }

        if (runningStateProvider()) {
            _startDeferred.value = false
            return ReconcileResult.ALREADY_RUNNING
        }

        val startIntent = WearOffWristAwayService.createStartIntent(appContext)
        return try {
            serviceStarter(appContext, startIntent)
            _startDeferred.value = false
            ReconcileResult.STARTED
        } catch (error: Exception) {
            if (isForegroundStartRestriction(error)) {
                _startDeferred.value = true
                val _ = runCatching {
                    Log.d(TAG, "Deferred WearOffWristAwayService start due to background restriction: ${error.message}")
                }
                ReconcileResult.DEFERRED_BACKGROUND_START
            } else {
                throw error
            }
        }
    }

    internal fun markStartDeferred() {
        _startDeferred.value = true
    }

    internal fun resetForTesting() {
        _startDeferred.value = false
        sensorAvailabilityProvider = ::hasHardwareOffBodySensor
        serviceStarter = { context, intent ->
            ContextCompat.startForegroundService(context, intent)
        }
        serviceStopper = { context, intent ->
            val _ = runCatching { context.stopService(intent) }
        }
        runningStateProvider = { WearOffWristAwayService.isRunning }
    }

    private fun hasHardwareOffBodySensor(context: Context): Boolean {
        val sensorManager = runCatching {
            context.getSystemService(SensorManager::class.java)
        }.getOrNull() ?: return false
        return runCatching {
            sensorManager.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) != null
        }.getOrDefault(false)
    }

    private fun isForegroundStartRestriction(error: Throwable): Boolean {
        if (error is SecurityException) return true
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            error is ForegroundServiceStartNotAllowedException
        ) {
            return true
        }
        return error is IllegalStateException
    }
}
