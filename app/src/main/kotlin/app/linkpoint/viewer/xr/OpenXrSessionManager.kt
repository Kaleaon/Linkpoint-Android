package app.linkpoint.viewer.xr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.os.Build
import app.linkpoint.core.scene.Quat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlin.math.asin
import kotlin.math.atan2

/** Snapshot of detected Android OpenXR runtime capabilities and live IMU head-tracking state. */
data class XrRuntimeStatus(
    val openXrDetected: Boolean = false,
    val runtimeName: String = "Cardboard / Stereo IMU",
    val hasRotationSensor: Boolean = false,
    val trackingActive: Boolean = false,
    val headYawDeg: Float = 0f,
    val headPitchDeg: Float = 0f,
)

/**
 * Shared low-latency Android rotation-vector sensor stream (`TYPE_GAME_ROTATION_VECTOR` with
 * fallback to `TYPE_ROTATION_VECTOR`), converting sensor readings into normalized unit [Quat]s.
 *
 * Reused by both [OpenXrSessionManager] (stereo head pose) and [HandheldGyroViewfinderController]
 * (handheld Phototools camera framing).
 */
class RotationVectorSensorStream(context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

    /** True when the device exposes a hardware game-rotation-vector or rotation-vector sensor. */
    val hasRotationSensor: Boolean
        get() = rotationSensor != null

    @Volatile
    private var active = false

    @Volatile
    private var onRawQuaternion: ((Quat) -> Unit)? = null

    val isActive: Boolean
        get() = active

    fun start(
        samplingPeriodUs: Int = SensorManager.SENSOR_DELAY_GAME,
        listener: (Quat) -> Unit,
    ): Boolean {
        val sm = sensorManager ?: return false
        val sensor = rotationSensor ?: return false
        onRawQuaternion = listener
        if (active) return true
        val registered = sm.registerListener(this, sensor, samplingPeriodUs)
        active = registered
        if (!registered) {
            onRawQuaternion = null
        }
        return registered
    }

    fun stop() {
        if (!active) {
            onRawQuaternion = null
            return
        }
        active = false
        onRawQuaternion = null
        sensorManager?.unregisterListener(this)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val qArr = FloatArray(4)
        SensorManager.getQuaternionFromVector(qArr, event.values)
        // Android returns [w, x, y, z] in ENU (Z-up) space — matches Second Life's Z-up world frame.
        val raw = Quat(qArr[1], qArr[2], qArr[3], qArr[0]).normalized()
        onRawQuaternion?.invoke(raw)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit
}

/**
 * Probes installed Android OpenXR runtimes (`org.khronos.openxr.OpenXRRuntimeService`, Android XR,
 * Meta Horizon OS, Pico XR, Steam Link XR) and binds Android's hardware rotation-vector sensor
 * (`TYPE_GAME_ROTATION_VECTOR` / `TYPE_ROTATION_VECTOR`) via [RotationVectorSensorStream] to supply
 * smooth low-latency head pose rotations into [app.linkpoint.core.scene.CameraRig.stereo].
 */
class OpenXrSessionManager(private val context: Context) {
    private val sensorStream = RotationVectorSensorStream(context)

    private val _status = MutableStateFlow(probeRuntime())
    val status: StateFlow<XrRuntimeStatus> = _status

    @Volatile private var baseOrientationInv: Quat? = null

    @Volatile private var lastRawQuat: Quat = Quat.IDENTITY

    @Volatile private var currentDeltaQuat: Quat = Quat.IDENTITY

    @Volatile private var active = false

    @Volatile var onHeadPose: ((Quat) -> Unit)? = null

    private fun probeRuntime(): XrRuntimeStatus {
        val pm = context.packageManager
        val openXrIntent = Intent("org.khronos.openxr.OpenXRRuntimeService")
        val services = runCatching { pm.queryIntentServices(openXrIntent, PackageManager.MATCH_ALL) }.getOrDefault(emptyList())
        val detectedPkg = services.firstOrNull()?.serviceInfo?.packageName
            ?: KNOWN_XR_PACKAGES.firstOrNull { pkg ->
                runCatching {
                    val info: PackageInfo? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                        pm.getPackageInfo(pkg, PackageManager.PackageInfoFlags.of(0))
                    } else {
                        @Suppress("DEPRECATION")
                        pm.getPackageInfo(pkg, 0)
                    }
                    info != null
                }.getOrDefault(false)
            }
        val label = when {
            detectedPkg == null -> if (sensorStream.hasRotationSensor) "Stereo + Hardware IMU" else "Stereo Side-by-Side"
            detectedPkg.contains("oculus", true) || detectedPkg.contains("meta", true) -> "Meta OpenXR Runtime"
            detectedPkg.contains("google", true) || detectedPkg.contains("android.xr", true) -> "Android XR OpenXR Runtime"
            detectedPkg.contains("pico", true) -> "PICO OpenXR Runtime"
            detectedPkg.contains("monado", true) -> "Monado OpenXR Runtime"
            else -> "OpenXR ($detectedPkg)"
        }
        return XrRuntimeStatus(
            openXrDetected = detectedPkg != null,
            runtimeName = label,
            hasRotationSensor = sensorStream.hasRotationSensor,
            trackingActive = false,
        )
    }

    fun startTracking() {
        if (active) return
        if (!sensorStream.hasRotationSensor) return
        baseOrientationInv = null
        currentDeltaQuat = Quat.IDENTITY
        active = sensorStream.start(SensorManager.SENSOR_DELAY_GAME, ::handleRawQuaternion)
        _status.value = _status.value.copy(trackingActive = active)
    }

    fun stopTracking() {
        if (!active) return
        active = false
        sensorStream.stop()
        currentDeltaQuat = Quat.IDENTITY
        onHeadPose?.invoke(Quat.IDENTITY)
        _status.value = _status.value.copy(trackingActive = false, headYawDeg = 0f, headPitchDeg = 0f)
    }

    /** Zero the current head pose so the user's current direction becomes forward. */
    fun recenter() {
        baseOrientationInv = lastRawQuat.inverse()
        currentDeltaQuat = Quat.IDENTITY
        onHeadPose?.invoke(Quat.IDENTITY)
        _status.value = _status.value.copy(headYawDeg = 0f, headPitchDeg = 0f)
    }

    private fun handleRawQuaternion(raw: Quat) {
        if (!active) return
        lastRawQuat = raw
        val invBase = baseOrientationInv ?: raw.inverse().also { baseOrientationInv = it }
        val delta = (invBase * raw).normalized()
        currentDeltaQuat = delta
        onHeadPose?.invoke(delta)

        val yawRad = atan2(2f * (delta.w * delta.z + delta.x * delta.y), 1f - 2f * (delta.y * delta.y + delta.z * delta.z))
        val sinP = (2f * (delta.w * delta.y - delta.z * delta.x)).coerceIn(-1f, 1f)
        val pitchRad = asin(sinP)
        _status.value = _status.value.copy(
            trackingActive = true,
            headYawDeg = Math.toDegrees(yawRad.toDouble()).toFloat(),
            headPitchDeg = Math.toDegrees(pitchRad.toDouble()).toFloat(),
        )
    }

    companion object {
        internal val KNOWN_XR_PACKAGES = listOf(
            "com.google.android.xr.runtime",
            "com.oculus.vrruntimeservice",
            "com.meta.xr.runtime",
            "com.pvr.openxr",
            "org.freedesktop.monado.openxr_runtime",
        )
    }
}
