package app.linkpoint.viewer.world

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.hardware.display.DisplayManager
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.view.Display
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Live hardware snapshot of display refresh timing and power/thermal state.
 */
data class DisplayPowerTelemetry(
    val refreshRateHz: Float = AdaptiveVSyncController.DEFAULT_REFRESH_HZ,
    val appVsyncOffsetNanos: Long = 0L,
    val presentationDeadlineNanos: Long = 16_666_666L,
    val powerState: DevicePowerState = DevicePowerState(),
)

/**
 * Observes real Android display refresh rate (`DisplayManager`), charging/battery state
 * (`BatteryManager`), OS Battery Saver (`PowerManager.isPowerSaveMode`), and thermal status
 * (`PowerManager.currentThermalStatus`, API 29+) without requiring any extra permissions.
 */
class DevicePowerDisplayMonitor(
    context: Context,
) {
    private val appContext = context.applicationContext
    private val displayManager = appContext.getSystemService(Context.DISPLAY_SERVICE) as? DisplayManager
    private val powerManager = appContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
    private val batteryManager = appContext.getSystemService(Context.BATTERY_SERVICE) as? BatteryManager
    private val mainHandler = Handler(Looper.getMainLooper())

    private val _telemetry = MutableStateFlow(readCurrentSnapshot(displayOverride = null, appBatterySaver = false))
    val telemetry: StateFlow<DisplayPowerTelemetry> = _telemetry.asStateFlow()

    @Volatile private var started = false

    @Volatile private var appBatterySaverFlag = false

    @Volatile private var pictureInPictureFlag = false

    @Volatile private var trackedDisplayId: Int = Display.DEFAULT_DISPLAY

    private val displayListener = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == trackedDisplayId) {
                refresh(displayOverride = displayManager?.getDisplay(displayId))
            }
        }
    }

    private val powerReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            refresh(displayOverride = null, batteryIntent = if (intent?.action == Intent.ACTION_BATTERY_CHANGED) intent else null)
        }
    }

    private val thermalListener: PowerManager.OnThermalStatusChangedListener? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            PowerManager.OnThermalStatusChangedListener {
                refresh(displayOverride = null)
            }
        } else {
            null
        }

    fun start(display: Display? = null) {
        if (display != null) {
            trackedDisplayId = display.displayId
        }
        if (started) {
            refresh(displayOverride = display)
            return
        }
        started = true
        displayManager?.registerDisplayListener(displayListener, mainHandler)
        val filter = IntentFilter().apply {
            addAction(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED)
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
            addAction(Intent.ACTION_BATTERY_CHANGED)
        }
        val _ = runCatching {
            ContextCompat.registerReceiver(
                appContext,
                powerReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val listener = thermalListener
            if (listener != null) {
                val _ = runCatching {
                    powerManager?.addThermalStatusListener(appContext.mainExecutor, listener)
                }
            }
        }
        refresh(displayOverride = display)
    }

    fun stop() {
        if (!started) return
        started = false
        val _ = runCatching { displayManager?.unregisterDisplayListener(displayListener) }
        val _ = runCatching { appContext.unregisterReceiver(powerReceiver) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val listener = thermalListener
            if (listener != null) {
                val _ = runCatching { powerManager?.removeThermalStatusListener(listener) }
            }
        }
    }

    fun updateAppBatterySaver(enabled: Boolean) {
        appBatterySaverFlag = enabled
        val cur = _telemetry.value
        if (cur.powerState.appBatterySaver != enabled) {
            _telemetry.value = cur.copy(powerState = cur.powerState.copy(appBatterySaver = enabled))
        }
    }

    fun updatePictureInPictureMode(enabled: Boolean) {
        pictureInPictureFlag = enabled
        val cur = _telemetry.value
        if (cur.powerState.inPictureInPicture != enabled) {
            _telemetry.value = cur.copy(powerState = cur.powerState.copy(inPictureInPicture = enabled))
        }
    }

    fun updateDisplay(display: Display?) {
        if (display != null) {
            trackedDisplayId = display.displayId
            refresh(displayOverride = display)
        }
    }

    fun refresh(displayOverride: Display? = null, batteryIntent: Intent? = null) {
        _telemetry.value = readCurrentSnapshot(
            displayOverride = displayOverride,
            appBatterySaver = appBatterySaverFlag,
            batteryIntent = batteryIntent,
        )
    }

    private fun readCurrentSnapshot(
        displayOverride: Display?,
        appBatterySaver: Boolean,
        batteryIntent: Intent? = null,
    ): DisplayPowerTelemetry {
        val display = displayOverride
            ?: displayManager?.getDisplay(trackedDisplayId)
            ?: displayManager?.getDisplay(Display.DEFAULT_DISPLAY)
        val refreshHz = AdaptiveVSyncController.sanitizeRefreshHz(display?.refreshRate ?: AdaptiveVSyncController.DEFAULT_REFRESH_HZ)
        val vsyncOffsetNs = runCatching { display?.appVsyncOffsetNanos ?: 0L }.getOrDefault(0L)
        val deadlineNs = runCatching {
            display?.presentationDeadlineNanos?.takeIf { it > 0L }
                ?: (1_000_000_000.0 / refreshHz).toLong()
        }.getOrDefault((1_000_000_000.0 / refreshHz).toLong())

        val stickyBattery = batteryIntent ?: runCatching {
            appContext.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        }.getOrNull()

        val status = stickyBattery?.getIntExtra(BatteryManager.EXTRA_STATUS, -1) ?: -1
        val plugged = stickyBattery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0
        val isCharging = status == BatteryManager.BATTERY_STATUS_CHARGING ||
            status == BatteryManager.BATTERY_STATUS_FULL ||
            plugged != 0

        val level = stickyBattery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = stickyBattery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        val batteryPct = when {
            level >= 0 && scale > 0 -> ((level * 100f) / scale).toInt().coerceIn(0, 100)

            else -> runCatching {
                batteryManager?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY)
            }.getOrNull()?.takeIf { it in 0..100 } ?: 100
        }

        val osPowerSave = runCatching { powerManager?.isPowerSaveMode == true }.getOrDefault(false)
        val thermalThrottling = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            runCatching {
                (powerManager?.currentThermalStatus ?: PowerManager.THERMAL_STATUS_NONE) >=
                    PowerManager.THERMAL_STATUS_MODERATE
            }.getOrDefault(false)
        } else {
            false
        }

        return DisplayPowerTelemetry(
            refreshRateHz = refreshHz,
            appVsyncOffsetNanos = vsyncOffsetNs,
            presentationDeadlineNanos = deadlineNs,
            powerState = DevicePowerState(
                isCharging = isCharging,
                batteryPercent = batteryPct,
                osPowerSaveMode = osPowerSave,
                thermalThrottling = thermalThrottling,
                appBatterySaver = appBatterySaver,
                inPictureInPicture = pictureInPictureFlag,
            ),
        )
    }
}
