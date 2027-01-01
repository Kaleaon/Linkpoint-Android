package app.linkpoint.wear.data

import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.linkpoint.core.tools.PresenceStatus
import app.linkpoint.core.wear.WearCommand
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * Pure, deterministic state machine for opt-in off-wrist Away presence transitions.
 *
 * - Disabled by default; callers enable only when the user opts in and the session is connected.
 * - When the watch reports off-body, schedules a debounced transition to [PresenceStatus.AWAY].
 * - When the watch returns on-body, cancels any pending debounce timer and restores
 *   [PresenceStatus.ONLINE] if Away was triggered by this controller.
 */
internal class WearOffWristAwayController(
    val debounceMs: Long = DEFAULT_DEBOUNCE_MS,
    initialAutoAwayActive: Boolean = false,
    private val scheduleDebounce: (delayMs: Long, task: () -> Unit) -> () -> Unit,
    private val onSendPresenceCommand: (WearCommand.SetPresence) -> Unit,
    private val onAutoAwayActiveChanged: (Boolean) -> Unit = {},
) {
    private val lock = Any()
    private var enabled: Boolean = false
    private var sessionConnected: Boolean = false
    private var currentPresenceStatus: PresenceStatus = PresenceStatus.ONLINE
    private var lastOnBody: Boolean? = null
    private var autoAwayActive: Boolean = initialAutoAwayActive
    private var pendingAwayCancel: (() -> Unit)? = null
    private var generation: Long = 0L

    internal val isAutoAwayActive: Boolean
        get() = synchronized(lock) { autoAwayActive }

    fun updatePolicy(
        enabled: Boolean,
        sessionConnected: Boolean,
        presenceStatus: PresenceStatus,
    ) {
        var cancelToInvoke: (() -> Unit)? = null
        var autoAwayChangedTo: Boolean? = null
        synchronized(lock) {
            this.enabled = enabled
            this.sessionConnected = sessionConnected
            this.currentPresenceStatus = presenceStatus
            if (!enabled || !sessionConnected) {
                generation++
                if (autoAwayActive) {
                    autoAwayActive = false
                    autoAwayChangedTo = false
                }
                lastOnBody = null
                cancelToInvoke = pendingAwayCancel
                pendingAwayCancel = null
            } else if (presenceStatus == PresenceStatus.BUSY && autoAwayActive) {
                autoAwayActive = false
                autoAwayChangedTo = false
            }
        }
        cancelToInvoke?.invoke()
        autoAwayChangedTo?.let(onAutoAwayActiveChanged)
    }

    fun onBodyStateChanged(isOnBody: Boolean) {
        var cancelToInvoke: (() -> Unit)? = null
        var commandToSend: WearCommand.SetPresence? = null
        var scheduleGeneration: Long? = null
        var autoAwayChangedTo: Boolean? = null

        synchronized(lock) {
            if (!enabled || !sessionConnected) return
            if (lastOnBody == isOnBody) return
            lastOnBody = isOnBody

            if (!isOnBody) {
                if (pendingAwayCancel == null && !autoAwayActive) {
                    generation++
                    scheduleGeneration = generation
                }
            } else {
                generation++
                cancelToInvoke = pendingAwayCancel
                pendingAwayCancel = null
                if (autoAwayActive) {
                    autoAwayActive = false
                    autoAwayChangedTo = false
                    commandToSend = WearCommand.SetPresence(PresenceStatus.ONLINE)
                }
            }
        }

        cancelToInvoke?.invoke()
        autoAwayChangedTo?.let(onAutoAwayActiveChanged)

        val targetGen = scheduleGeneration
        if (targetGen != null) {
            val delayMs = debounceMs.coerceAtLeast(0L)
            var firedSynchronously = false
            val handle = scheduleDebounce(delayMs) {
                firedSynchronously = true
                onOffBodyDebounceElapsed(targetGen)
            }
            val shouldCancel = synchronized(lock) {
                if (enabled && sessionConnected && generation == targetGen && !firedSynchronously) {
                    pendingAwayCancel = handle
                    false
                } else {
                    !firedSynchronously
                }
            }
            if (shouldCancel) {
                handle()
            }
        }

        commandToSend?.let(onSendPresenceCommand)
    }

    fun reset() {
        val cancelToInvoke = synchronized(lock) {
            generation++
            enabled = false
            sessionConnected = false
            lastOnBody = null
            autoAwayActive = false
            val prev = pendingAwayCancel
            pendingAwayCancel = null
            prev
        }
        cancelToInvoke?.invoke()
    }

    private fun onOffBodyDebounceElapsed(expectedGeneration: Long) {
        val commandToSend = synchronized(lock) {
            if (!enabled || !sessionConnected || generation != expectedGeneration || lastOnBody != false) {
                return
            }
            pendingAwayCancel = null
            if (currentPresenceStatus == PresenceStatus.AWAY || currentPresenceStatus == PresenceStatus.BUSY) {
                return
            }
            autoAwayActive = true
            WearCommand.SetPresence(PresenceStatus.AWAY)
        }
        onAutoAwayActiveChanged(true)
        onSendPresenceCommand(commandToSend)
    }

    companion object {
        const val DEFAULT_DEBOUNCE_MS: Long = 15_000L
    }
}

/**
 * Wear OS hardware monitor wrapping [Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT] for opt-in automatic
 * Away/Online presence switching. Degrades gracefully on watches without an off-body sensor.
 */
class WearOffWristAwayMonitor(
    context: Context,
    debounceMs: Long = WearOffWristAwayController.DEFAULT_DEBOUNCE_MS,
    initialAutoAwayActive: Boolean = false,
    private val onSendPresenceCommand: (WearCommand.SetPresence) -> Unit,
    private val onAutoAwayActiveChanged: (Boolean) -> Unit = {},
    private val scheduleDebounceOverride: ((delayMs: Long, task: () -> Unit) -> () -> Unit)? = null,
) : SensorEventListener {
    private val appContext = context.applicationContext ?: context
    private val sensorManager: SensorManager? = runCatching {
        appContext.getSystemService(SensorManager::class.java)
    }.getOrNull()
    private val offBodySensor: Sensor? = runCatching {
        sensorManager?.getDefaultSensor(Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT)
    }.getOrNull()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var registered: Boolean = false

    val isSensorAvailable: Boolean
        get() = offBodySensor != null

    internal val isSensorRegistered: Boolean
        get() = registered

    private val controller = WearOffWristAwayController(
        debounceMs = debounceMs,
        initialAutoAwayActive = initialAutoAwayActive,
        scheduleDebounce = scheduleDebounceOverride ?: { delayMs, task ->
            val job: Job = scope.launch {
                if (delayMs > 0L) {
                    delay(delayMs)
                }
                task()
            }
            val cancel: () -> Unit = { job.cancel() }
            cancel
        },
        onSendPresenceCommand = onSendPresenceCommand,
        onAutoAwayActiveChanged = onAutoAwayActiveChanged,
    )

    fun updateState(
        enabled: Boolean,
        sessionConnected: Boolean,
        presenceStatus: PresenceStatus,
    ) {
        controller.updatePolicy(
            enabled = enabled && isSensorAvailable,
            sessionConnected = sessionConnected,
            presenceStatus = presenceStatus,
        )
        if (enabled && sessionConnected && isSensorAvailable) {
            registerSensorIfNeeded()
        } else {
            unregisterSensorIfNeeded()
        }
    }

    fun stop() {
        unregisterSensorIfNeeded()
        controller.reset()
    }

    override fun onSensorChanged(event: SensorEvent?) {
        if (event == null || event.sensor?.type != Sensor.TYPE_LOW_LATENCY_OFFBODY_DETECT) return
        val reading = event.values.firstOrNull() ?: return
        controller.onBodyStateChanged(isOnBody = reading != 0f)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun registerSensorIfNeeded() {
        if (registered) return
        val manager = sensorManager ?: return
        val sensor = offBodySensor ?: return
        val ok = runCatching {
            manager.registerListener(this, sensor, SensorManager.SENSOR_DELAY_NORMAL)
        }.getOrDefault(false)
        registered = ok
    }

    private fun unregisterSensorIfNeeded() {
        if (!registered) return
        registered = false
        val _ = runCatching {
            sensorManager?.unregisterListener(this)
        }
    }
}
