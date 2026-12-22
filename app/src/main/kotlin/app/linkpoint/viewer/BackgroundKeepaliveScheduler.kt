package app.linkpoint.viewer

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.SystemClock
import app.linkpoint.core.BackgroundPowerProfile
import app.linkpoint.core.model.ConnectionState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

internal const val BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON = "background_keepalive"
internal const val BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS = PowerAndWifiLockManager.MIN_WAKE_LOCK_TIMEOUT_MS

/**
 * Platform abstraction over [AlarmManager] one-shot `ELAPSED_REALTIME_WAKEUP` alarms so
 * [BackgroundKeepaliveScheduler] can be unit-tested deterministically on the JVM.
 */
internal interface BackgroundKeepaliveAlarmBackend {
    fun canScheduleExactAlarms(sdkInt: Int): Boolean
    fun setExactAndAllowWhileIdle(triggerAtElapsedMs: Long)
    fun setAndAllowWhileIdle(triggerAtElapsedMs: Long)
    fun cancel()
}

/**
 * Production [BackgroundKeepaliveAlarmBackend] backed by Android's [AlarmManager] using
 * `ELAPSED_REALTIME_WAKEUP` and a non-exported [BackgroundKeepaliveReceiver] `PendingIntent`.
 */
internal class AndroidBackgroundKeepaliveAlarmBackend(
    context: Context,
) : BackgroundKeepaliveAlarmBackend {
    private val appContext: Context = context.applicationContext ?: context

    private fun buildPendingIntent(flags: Int): PendingIntent? {
        val intent = Intent(appContext, BackgroundKeepaliveReceiver::class.java).apply {
            action = BackgroundKeepaliveReceiver.ACTION_BACKGROUND_KEEPALIVE
        }
        return runCatching {
            PendingIntent.getBroadcast(
                appContext,
                REQUEST_CODE_BACKGROUND_KEEPALIVE,
                intent,
                flags,
            )
        }.getOrNull()
    }

    override fun canScheduleExactAlarms(sdkInt: Int): Boolean {
        if (sdkInt < Build.VERSION_CODES.S || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return true
        }
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return false
        return runCatching { alarmManager.canScheduleExactAlarms() }.getOrDefault(false)
    }

    override fun setExactAndAllowWhileIdle(triggerAtElapsedMs: Long) {
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return
        val pi = buildPendingIntent(PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        alarmManager.setExactAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsedMs, pi)
    }

    override fun setAndAllowWhileIdle(triggerAtElapsedMs: Long) {
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return
        val pi = buildPendingIntent(PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        alarmManager.setAndAllowWhileIdle(AlarmManager.ELAPSED_REALTIME_WAKEUP, triggerAtElapsedMs, pi)
    }

    override fun cancel() {
        val alarmManager = runCatching { appContext.getSystemService(AlarmManager::class.java) }.getOrNull()
            ?: return
        val pi = buildPendingIntent(PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE)
            ?: return
        val _ = runCatching { alarmManager.cancel(pi) }
        val _ = runCatching { pi.cancel() }
    }

    companion object {
        private const val REQUEST_CODE_BACKGROUND_KEEPALIVE = 41_902
    }
}

/**
 * Schedules one-shot `AlarmManager.ELAPSED_REALTIME_WAKEUP` heartbeats while a session is
 * background-paused and online so UDP `AgentUpdate` / `StartPingCheck`, watchdog liveness checks,
 * `EventQueue` retry backoffs, and `AutoReconnectController` backoffs keep running across Android
 * screen-off CPU sleep without holding a continuous `PARTIAL_WAKE_LOCK`.
 */
internal class BackgroundKeepaliveScheduler(
    private val scope: CoroutineScope,
    private val alarmBackend: BackgroundKeepaliveAlarmBackend,
    private val connectionStateProvider: () -> ConnectionState,
    private val isAgentPausedProvider: () -> Boolean,
    private val isOnlineProvider: () -> Boolean,
    private val withWakeLock: suspend (reason: String, timeoutMs: Long, block: suspend () -> Unit) -> Unit,
    private val onHeartbeat: () -> Unit,
    private val wakeAutoReconnect: () -> Unit,
    private val elapsedRealtimeMs: () -> Long = SystemClock::elapsedRealtime,
    private val sdkIntProvider: () -> Int = { Build.VERSION.SDK_INT },
    private val intervalMs: Long = BackgroundPowerProfile.BACKGROUND_IDLE_AGENT_UPDATE_INTERVAL_MS,
) {
    private val lock = Any()
    private var armed = false
    private var stopped = false
    private var activeHeartbeatJob: Job? = null

    val isArmed: Boolean
        get() = synchronized(lock) { armed }

    fun isEligible(
        state: ConnectionState = connectionStateProvider(),
        agentPaused: Boolean = isAgentPausedProvider(),
        online: Boolean = isOnlineProvider(),
    ): Boolean = !stopped &&
        (state == ConnectionState.CONNECTED || state == ConnectionState.RECONNECTING) &&
        agentPaused &&
        online

    /**
     * Synchronizes the pending alarm with the current session, pause, and connectivity state.
     * Arms a one-shot alarm when eligible and not already armed; cancels immediately otherwise.
     */
    fun sync(
        state: ConnectionState = connectionStateProvider(),
        agentPaused: Boolean = isAgentPausedProvider(),
        online: Boolean = isOnlineProvider(),
    ) {
        synchronized(lock) {
            if (isEligible(state, agentPaused, online)) {
                if (!armed && activeHeartbeatJob?.isActive != true) {
                    val _ = scheduleOneShotLocked()
                }
            } else {
                cancelLocked()
            }
        }
    }

    /**
     * Handles an incoming wakeup alarm: coalesces overlapping triggers, runs [onHeartbeat] and
     * [wakeAutoReconnect] under a bounded 5,000ms `"background_keepalive"` wake lock, releases
     * the wake lock immediately, and schedules the next one-shot alarm if still eligible.
     */
    fun onAlarmTriggered(onComplete: () -> Unit = {}) {
        val completeOnce = AtomicBoolean(false)
        val finish = {
            if (completeOnce.compareAndSet(false, true)) {
                onComplete()
            }
        }
        val jobToStart: Job? = synchronized(lock) {
            armed = false
            if (stopped || !isEligible()) {
                cancelLocked()
                null
            } else if (activeHeartbeatJob?.isActive == true) {
                // Coalesce overlapping alarm deliveries so duplicate heartbeats cannot stack.
                null
            } else {
                lateinit var launched: Job
                launched = scope.launch(start = CoroutineStart.LAZY) {
                    try {
                        withWakeLock(
                            BACKGROUND_KEEPALIVE_WAKE_LOCK_REASON,
                            BACKGROUND_KEEPALIVE_WAKE_LOCK_TIMEOUT_MS,
                        ) {
                            onHeartbeat()
                            wakeAutoReconnect()
                        }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                        // Never crash the process on a heartbeat error; withWakeLock releases
                        // the wake lock in its finally block and scheduling reconciles below.
                    } finally {
                        synchronized(lock) {
                            if (activeHeartbeatJob === launched) {
                                activeHeartbeatJob = null
                            }
                            if (isEligible()) {
                                val _ = scheduleOneShotLocked()
                            } else {
                                cancelLocked()
                            }
                        }
                        finish()
                    }
                }
                activeHeartbeatJob = launched
                launched
            }
        }
        if (jobToStart == null) {
            finish()
        } else {
            val _ = jobToStart.start()
        }
    }

    /** Cancels any pending alarm while allowing future eligible transitions to arm again. */
    fun cancel() {
        synchronized(lock) {
            cancelLocked()
        }
    }

    /** Permanently stops scheduling, cancels any in-flight heartbeat job, and cancels pending alarms. */
    fun stop() {
        val jobToCancel: Job?
        synchronized(lock) {
            stopped = true
            jobToCancel = activeHeartbeatJob
            activeHeartbeatJob = null
            cancelLocked()
        }
        jobToCancel?.cancel()
    }

    private fun scheduleOneShotLocked(): Boolean {
        val triggerAtMs = elapsedRealtimeMs() + intervalMs
        val sdkInt = sdkIntProvider()
        val useExact = sdkInt < Build.VERSION_CODES.S || alarmBackend.canScheduleExactAlarms(sdkInt)
        if (useExact) {
            try {
                alarmBackend.setExactAndAllowWhileIdle(triggerAtMs)
                armed = true
                return true
            } catch (_: SecurityException) {
                // Fall back cleanly if exact alarm permission was revoked concurrently.
            }
        }
        alarmBackend.setAndAllowWhileIdle(triggerAtMs)
        armed = true
        return false
    }

    private fun cancelLocked() {
        armed = false
        alarmBackend.cancel()
    }

    companion object {
        /** Cancels any pending keepalive alarm even when [ViewerHost] is unavailable. */
        fun cancelPendingAlarm(context: Context) {
            AndroidBackgroundKeepaliveAlarmBackend(context).cancel()
        }
    }
}

/**
 * Non-exported [BroadcastReceiver] woken by [BackgroundKeepaliveScheduler]'s one-shot
 * `AlarmManager.ELAPSED_REALTIME_WAKEUP` alarms.
 */
class BackgroundKeepaliveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != ACTION_BACKGROUND_KEEPALIVE) return
        val appContext = context.applicationContext ?: context
        val host = (appContext as? LinkpointApp)?.hostOrNull
        if (host == null) {
            BackgroundKeepaliveScheduler.cancelPendingAlarm(appContext)
            return
        }
        val pendingResult = runCatching { goAsync() }.getOrNull()
        val finished = AtomicBoolean(false)
        val finishPendingResult = {
            if (finished.compareAndSet(false, true)) {
                val _ = runCatching { pendingResult?.finish() }
            }
        }
        try {
            host.onBackgroundKeepaliveAlarmTriggered(onComplete = finishPendingResult)
        } catch (_: Throwable) {
            finishPendingResult()
        }
    }

    companion object {
        const val ACTION_BACKGROUND_KEEPALIVE = "app.linkpoint.viewer.action.BACKGROUND_KEEPALIVE"
    }
}
