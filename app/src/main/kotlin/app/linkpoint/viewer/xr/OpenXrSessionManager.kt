package app.linkpoint.viewer.xr

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import app.linkpoint.core.scene.Quat
import kotlin.math.asin
import kotlin.math.atan2
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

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
 * Probes installed Android OpenXR runtimes (`org.khronos.openxr.OpenXRRuntimeService`, Android XR,
 * Meta Horizon OS, Pico XR, Steam Link XR) and binds Android's hardware rotation-vector sensor
 * (`TYPE_GAME_ROTATION_VECTOR` / `TYPE_ROTATION_VECTOR`) to supply smooth low-latency head pose
 * rotations into [app.linkpoint.core.scene.CameraRig.stereo].
 */
class OpenXrSessionManager(private val context: Context) : SensorEventListener {
    private val sensorManager = context.getSystemService(Context.SENSOR_SERVICE) as? SensorManager
    private val rotationSensor: Sensor? =
        sensorManager?.getDefaultSensor(Sensor.TYPE_GAME_ROTATION_VECTOR)
            ?: sensorManager?.getDefaultSensor(Sensor.TYPE_ROTATION_VECTOR)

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
                runCatching { pm.getPackageInfo(pkg, 0); true }.getOrDefault(false)
            }
        val label = when {
            detectedPkg == null -> if (rotationSensor != null) "Stereo + Hardware IMU" else "Stereo Side-by-Side"
            detectedPkg.contains("oculus", true) || detectedPkg.contains("meta", true) -> "Meta OpenXR Runtime"
            detectedPkg.contains("google", true) || detectedPkg.contains("android.xr", true) -> "Android XR OpenXR Runtime"
            detectedPkg.contains("pico", true) -> "PICO OpenXR Runtime"
            detectedPkg.contains("monado", true) -> "Monado OpenXR Runtime"
            else -> "OpenXR ($detectedPkg)"
        }
        return XrRuntimeStatus(
            openXrDetected = detectedPkg != null,
            runtimeName = label,
            hasRotationSensor = rotationSensor != null,
            trackingActive = false,
        )
    }

    fun startTracking() {
        if (active) return
        val sm = sensorManager ?: return
        val sensor = rotationSensor ?: return
        baseOrientationInv = null
        currentDeltaQuat = Quat.IDENTITY
        active = sm.registerListener(this, sensor, SensorManager.SENSOR_DELAY_GAME)
        _status.value = _status.value.copy(trackingActive = active)
    }

    fun stopTracking() {
        if (!active) return
        active = false
        sensorManager?.unregisterListener(this)
        currentDeltaQuat = Quat.IDENTITY
        onHeadPose?.invoke(Quat.IDENTITY)
        _status.value = _status.value.copy(trackingActive = false, headYawDeg = 0f, headPitchDeg = 0f)
    }

    /** Zero the current head pose so the user's current direction becomes forward. */
    fun recenter() {
        baseOrientationInv = conjugate(lastRawQuat)
        currentDeltaQuat = Quat.IDENTITY
        onHeadPose?.invoke(Quat.IDENTITY)
        _status.value = _status.value.copy(headYawDeg = 0f, headPitchDeg = 0f)
    }

    override fun onSensorChanged(event: SensorEvent) {
        if (!active) return
        val qArr = FloatArray(4)
        SensorManager.getQuaternionFromVector(qArr, event.values)
        // Android returns [w, x, y, z] in ENU (Z-up) space — matches Second Life's Z-up world frame.
        val raw = normalize(Quat(qArr[1], qArr[2], qArr[3], qArr[0]))
        lastRawQuat = raw
        val invBase = baseOrientationInv ?: conjugate(raw).also { baseOrientationInv = it }
        val delta = normalize(invBase * raw)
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

    private fun normalize(q: Quat): Quat {
        val len = kotlin.math.sqrt(q.x * q.x + q.y * q.y + q.z * q.z + q.w * q.w)
        return if (len > 1e-6f) Quat(q.x / len, q.y / len, q.z / len, q.w / len) else Quat.IDENTITY
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    companion object {
        private val KNOWN_XR_PACKAGES = listOf(
            "com.google.android.xr.runtime",
            "com.oculus.vrruntimeservice",
            "com.meta.xr.runtime",
            "com.pvr.openxr",
            "org.freedesktop.monado.openxr_runtime",
        )

        private fun conjugate(q: Quat): Quat = Quat(-q.x, -q.y, -q.z, q.w)
    }
}
