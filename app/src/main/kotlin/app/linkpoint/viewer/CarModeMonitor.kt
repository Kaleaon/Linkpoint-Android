package app.linkpoint.viewer

import android.app.UiModeManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.res.Configuration
import android.util.Log
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Snapshot of Android Auto / car UI mode state observed for automation triggers. */
data class CarModeState(
    val uiModeCarActive: Boolean = false,
    val mediaBrowserSessionActive: Boolean = false,
) {
    val active: Boolean
        get() = uiModeCarActive || mediaBrowserSessionActive
}

/**
 * Observes Android car mode via [UiModeManager.getCurrentModeType] (`UI_MODE_TYPE_CAR`),
 * [UiModeManager.ACTION_ENTER_CAR_MODE] / [UiModeManager.ACTION_EXIT_CAR_MODE] broadcasts, and
 * active Android Auto media browser sessions connected to `ParcelAudioMediaLibraryService`.
 */
class CarModeMonitor internal constructor(
    private val carModeAccess: CarModeAccess?,
) {
    constructor(context: Context?) : this(
        carModeAccess = context?.applicationContext?.let(::SystemCarModeAccess),
    )

    internal interface CarModeAccess {
        fun isUiModeCar(): Boolean
        fun registerReceiver(receiver: BroadcastReceiver, filter: IntentFilter)
        fun unregisterReceiver(receiver: BroadcastReceiver)
    }

    private class SystemCarModeAccess(
        private val appContext: Context,
    ) : CarModeAccess {
        override fun isUiModeCar(): Boolean {
            val uiModeManager = appContext.getSystemService(UiModeManager::class.java)
            return uiModeManager?.currentModeType == Configuration.UI_MODE_TYPE_CAR
        }

        override fun registerReceiver(receiver: BroadcastReceiver, filter: IntentFilter) {
            val _ = ContextCompat.registerReceiver(
                appContext,
                receiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        }

        override fun unregisterReceiver(receiver: BroadcastReceiver) {
            appContext.unregisterReceiver(receiver)
        }
    }

    private val lock = Any()

    @Volatile
    private var _isRegistered: Boolean = false

    private var uiModeCarActive: Boolean = false
    private var mediaBrowserSessionActive: Boolean = false

    private val _state = MutableStateFlow(CarModeState())
    val state: StateFlow<CarModeState> = _state.asStateFlow()

    val isRegistered: Boolean get() = _isRegistered

    internal val receiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.action) {
                UiModeManager.ACTION_ENTER_CAR_MODE -> updateUiModeCar(true)
                UiModeManager.ACTION_EXIT_CAR_MODE -> updateUiModeCar(false)
                else -> refreshNow()
            }
        }
    }

    fun start() {
        synchronized(lock) {
            if (_isRegistered) return
            val access = carModeAccess ?: return
            refreshNowLocked(access)
            val filter = IntentFilter().apply {
                addAction(UiModeManager.ACTION_ENTER_CAR_MODE)
                addAction(UiModeManager.ACTION_EXIT_CAR_MODE)
            }
            runCatching {
                access.registerReceiver(receiver, filter)
                _isRegistered = true
            }.onFailure { t ->
                val _ = runCatching { Log.w(TAG, "Unable to register car mode receiver", t) }
            }
        }
    }

    fun stop() {
        synchronized(lock) {
            if (!_isRegistered) return
            _isRegistered = false
            val access = carModeAccess ?: return
            runCatching {
                access.unregisterReceiver(receiver)
            }.onFailure { t ->
                val _ = runCatching { Log.w(TAG, "Unable to unregister car mode receiver", t) }
            }
        }
    }

    fun refreshNow() {
        val access = carModeAccess ?: return
        synchronized(lock) {
            refreshNowLocked(access)
        }
    }

    /** Updates whether an Android Auto media browser controller is currently connected. */
    fun setMediaBrowserSessionActive(active: Boolean) {
        synchronized(lock) {
            if (mediaBrowserSessionActive == active) return
            mediaBrowserSessionActive = active
            publishLocked()
        }
    }

    internal fun updateUiModeCar(active: Boolean) {
        synchronized(lock) {
            if (uiModeCarActive == active) return
            uiModeCarActive = active
            publishLocked()
        }
    }

    private fun refreshNowLocked(access: CarModeAccess) {
        val isCar = runCatching { access.isUiModeCar() }.getOrElse { t ->
            val _ = runCatching { Log.w(TAG, "Failed to query UiModeManager car mode", t) }
            return
        }
        uiModeCarActive = isCar
        publishLocked()
    }

    private fun publishLocked() {
        _state.value = CarModeState(
            uiModeCarActive = uiModeCarActive,
            mediaBrowserSessionActive = mediaBrowserSessionActive,
        )
    }

    companion object {
        private const val TAG = "CarModeMonitor"

        private val ANDROID_AUTO_PACKAGES: Set<String> = setOf(
            "com.google.android.projection.gearhead",
            "com.google.android.gms.car",
            "com.android.car.media",
        )

        /** Returns `true` when [packageName] identifies an Android Auto / Automotive OS media host. */
        fun isAndroidAutoBrowserPackage(packageName: String?): Boolean {
            val clean = packageName?.trim()?.lowercase().orEmpty()
            if (clean.isEmpty()) return false
            return clean in ANDROID_AUTO_PACKAGES || clean.startsWith("com.google.android.projection.gearhead")
        }
    }
}
